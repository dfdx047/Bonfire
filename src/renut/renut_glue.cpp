// Renderizador nativo de Direct3D (reNut/mgr-nx-deko + plume, GPL-3.0) nos dois jogos de Xbox 360. Opcional no build
// (-Pds.renut=true) e escolhido no arranque por souls_renderer. Os nomes sub_826... sao os do Metal Gear Rising:
// src/renut/map_<jogo>.h, incluido antes de tudo, troca-os pelos enderecos do jogo.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>

#include <dirent.h>
#include <dlfcn.h>
#include <semaphore.h>
#include <signal.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <unwind.h>

#include <adrenotools/driver.h>

#include <rex/cvar.h>
#include <rex/hook.h>
#include <rex/logging.h>
#include <rex/main_android.h>
#include <rex/perf/frame_rate.h>
#include <rex/ppc.h>
#include <rex/system/kernel_state.h>
#include <rex/system/xthread.h>
#include <rex/ui/gpu_loss.h>

#include "renut_engine/gpu/banjo_renut_capture.h"
#include "renut_engine/gpu/d3d/d3d_native.h"
#include "renut_engine/gpu/guest/guest_memory.h"
#include "renut_engine/gpu/guest/guest_records.h"
#include "renut_engine/gpu/sa2_renut_yield.h"

#include "cpu/sa2_enhancements.h"
#include "me/sa2_render_mode.h"
#include "sa2_capture.h"
#include "glue/renut_effects.h"

REXCVAR_DECLARE(bool, banjo_gpu_robustness_off);
REXCVAR_DECLARE(std::string, swordman_renut_bc_decode);

REXCVAR_DEFINE_STRING(swordman_renderer, "xenos", "Souls",
                      "Renderizador, escolhido no arranque: xenos = GPU do Xbox emulada; renut = Direct3D do jogo nativo")
    .allowed({"xenos", "renut"})
    .lifecycle(rex::cvar::Lifecycle::kInitOnly);
REXCVAR_DEFINE_INT32(sa2_render_height_handheld, 0, "Souls",
                     "Renut: altura de render; 0 = a resolucao escolhida no app (draw_resolution_scale_y e _percent)")
    .range(0, 4320)
    .lifecycle(rex::cvar::Lifecycle::kHotReload);
REXCVAR_DEFINE_INT32(souls_renut_shot_s, 0, "Souls", "Renut: segundos apos o primeiro quadro para gravar logs/renut_shot.ppm; 0 = nunca");
REXCVAR_DEFINE_INT32(souls_renut_stacks_s, 0, "Souls",
                     "Renut: se o jogo passar tantos segundos sem quadro, grava no log a pilha de cada thread; 0 = nunca");

REXCVAR_DEFINE_STRING(souls_renut_env, "", "Souls",
                      "Renut, laboratorio: variaveis de ambiente antes de abrir o driver (NOME=valor;NOME=valor)")
    .lifecycle(rex::cvar::Lifecycle::kInitOnly);

std::atomic<uint64_t> g_sa2_game_frames{0};
extern "C" void (*rex_vdswap_hook)(void);
namespace rex::ui::vulkan { void RequestGpuPowerControlIfDue(); }

namespace rex {
bool SwordmanBootFastForwardActive() { return false; }
}  // namespace rex

namespace sa2::enh {
bool CpuMaster() { return true; }
bool NonCpuMaster() { return true; }
}  // namespace sa2::enh
namespace sa2::render {
bool Docked() { return false; }
int32_t RenderHeightOf(bool) {
  if (const int32_t height = REXCVAR_GET(sa2_render_height_handheld); height > 0) return height;
  static const int32_t from_app = [] {
    const int scale = std::max(1, std::atoi(rex::cvar::GetFlagByName("draw_resolution_scale_y").c_str()));
    const int percent = std::atoi(rex::cvar::GetFlagByName("draw_resolution_percent").c_str());
    return std::clamp(720 * scale * (percent > 0 ? percent : 100) / 100, 180, 4320);
  }();
  return from_app;
}
void OnPresented(uint64_t) {}
}  // namespace sa2::render
namespace sa2::capture {
bool RenutLockstepOn() { return false; }
void RenutLockstepFrame(uint64_t, const rex::ui::RawImage*) {}
}  // namespace sa2::capture
// GPU perdida: o mesmo aviso do modo emulado (rex/ui/gpu_loss.h); o processo nao tem como continuar.
// Adreno: o kernel recupera a GPU de um travamento sem avisar o Vulkan, e o envio seguinte derruba o Turnip
// (kgsl_queue_submit le uma submissao nula ao tratar a recusa). Um vigia le o contador de falhas do kgsl e segura os
// envios antes disso. Ideia e arquivo lido: gpu_reset.cpp do Zandatsu (GPL-3.0).
namespace swordman::gpu_markers {
void DumpRingOnHang();  // glue/renut_gpu_markers.cpp; so escreve com swordman_renut_gpu_markers
}
namespace swordman::gpu_reset {
std::atomic<bool> g_lost{false};
void Trigger(const char* why) {
  g_lost.store(true);
  rex::ui::ReportGpuLoss(std::string("renut: ") + why);
  _exit(1);
}
long FaultCount() {
  long value = -1;
  if (FILE* f = std::fopen("/sys/class/kgsl/kgsl-3d0/snapshot/faultcount", "r")) {
    if (std::fscanf(f, "%ld", &value) != 1) value = -1;
    std::fclose(f);
  }
  return value;
}
void StartWatch() {
  const long before = FaultCount();
  if (before < 0) return;  // outra GPU, ou o kernel nao mostra o contador
  std::thread([before] {
    while (FaultCount() <= before) std::this_thread::sleep_for(std::chrono::milliseconds(50));
    g_lost.store(true);
    swordman::gpu_markers::DumpRingOnHang();
    Trigger("o kernel recuperou a GPU de um travamento");
  }).detach();
}
}  // namespace swordman::gpu_reset
extern "C" void zandatsu_gpu_gate() {
  while (swordman::gpu_reset::g_lost.load(std::memory_order_relaxed)) pause();
}
extern "C" void zandatsu_gpu_lost(const char* call) { swordman::gpu_reset::Trigger(call); }

// Os interruptores de sombra e brilho do Metal Gear nao valem aqui.
namespace swordman::renut_effects {
bool ShadowsOff() { return false; }
bool BloomOff() { return false; }
void NoteResolve(bool, uint32_t, uint32_t, uint32_t, uint32_t) {}
bool IsShadowDepth(uint32_t) { return false; }
bool IsShadowAtlas(uint32_t) { return false; }
bool IsBloomShader(uint64_t) { return false; }
}  // namespace swordman::renut_effects

namespace {

void ShotOnSwap() {
  static std::atomic<bool> started{false};
  const int32_t seconds = REXCVAR_GET(souls_renut_shot_s);
  if (seconds <= 0 || started.exchange(true)) return;
  std::thread([seconds] {
    for (int shot = 0;; ++shot) {
      std::this_thread::sleep_for(std::chrono::seconds(seconds));
      rex::ui::RawImage image;
      if (!renut::gpu::CaptureFrame(image, 2000)) {
        REXLOG_WARN("Renut: captura falhou (nenhum quadro em 2 s)");
        continue;
      }
      const auto path = rex::GetAndroidAppDirectory() / "logs" / ("renut_shot" + std::to_string(shot % 8) + ".ppm");
      std::ofstream out(path, std::ios::binary);
      out << "P6\n" << image.width << " " << image.height << "\n255\n";
      for (uint32_t y = 0; y < image.height; ++y)
        for (uint32_t x = 0; x < image.width; ++x)
          out.write(reinterpret_cast<const char*>(image.data.data() + y * image.stride + x * 4), 3);
      REXLOG_INFO("Renut: captura {}x{} em {}", image.width, image.height, path.string());
    }
  }).detach();
}

std::atomic<uint64_t> g_swaps{0};

struct ThreadStack {
  uintptr_t pcs[40];
  int count = 0;
  sem_t done;
};
ThreadStack g_stack;

void StackSignal(int) {
  g_stack.count = 0;
  _Unwind_Backtrace(
      [](_Unwind_Context* context, void*) {
        if (g_stack.count >= 40) return _URC_END_OF_STACK;
        g_stack.pcs[g_stack.count++] = _Unwind_GetIP(context);
        return _URC_NO_REASON;
      },
      nullptr);
  sem_post(&g_stack.done);
}

// Onde o jogo esta parado, quando nao chega a apresentar nada.
void WatchForNoFrames() {
  const int32_t seconds = REXCVAR_GET(souls_renut_stacks_s);
  if (seconds <= 0) return;
  std::thread([seconds] {
    for (uint64_t seen = 0;;) {
      std::this_thread::sleep_for(std::chrono::seconds(seconds));
      const uint64_t now = g_swaps.load();
      if (now == seen) break;
      seen = now;
    }
    sem_init(&g_stack.done, 0, 0);
    struct sigaction action = {}, before = {};
    action.sa_handler = StackSignal;
    action.sa_flags = SA_RESTART | SA_ONSTACK;
    sigaction(SIGPROF, &action, &before);
    REXLOG_WARN("Renut: {} s sem quadro (total {}); pilhas:", seconds, g_swaps.load());
    if (DIR* dir = opendir("/proc/self/task")) {
      while (const dirent* entry = readdir(dir)) {
        const pid_t tid = pid_t(std::atoi(entry->d_name));
        if (!tid || tid == gettid()) continue;
        std::string name;
        std::getline(std::ifstream("/proc/self/task/" + std::string(entry->d_name) + "/comm"), name);
        if (syscall(SYS_tgkill, getpid(), tid, SIGPROF) != 0) continue;
        timespec until;
        clock_gettime(CLOCK_REALTIME, &until);
        until.tv_sec += 1;
        if (sem_timedwait(&g_stack.done, &until) != 0) {
          REXLOG_WARN("  thread {} {}: sem resposta", tid, name);
          continue;
        }
        std::string line;
        for (int i = 1; i < g_stack.count; ++i) {
          Dl_info info = {};
          const bool found = dladdr(reinterpret_cast<void*>(g_stack.pcs[i]), &info) && info.dli_fname;
          const char* file = found ? std::strrchr(info.dli_fname, '/') : nullptr;
          line += fmt::format(" {}+0x{:X}", file ? file + 1 : "?",
                              g_stack.pcs[i] - (found ? uintptr_t(info.dli_fbase) : 0));
        }
        REXLOG_WARN("  thread {} {}:{}", tid, name, line);
      }
      closedir(dir);
    }
    sigaction(SIGPROF, &before, nullptr);
  }).detach();
}

// VBlank do Direct3D: sem a GPU emulada nao ha interrupcao, e e ela que conta os VBlanks no device, chama o callback de
// VBlank do jogo e sinaliza o evento de quem espera por ele. A fila de flips fica vazia (o Swap esta em hook), logo o
// tratador nao toca nos registradores da GPU. Vem do Dragon Burst (renut_glue.cpp, GPL-3.0).
rex::system::object_ref<rex::system::XHostThread> g_vblank_thread;

int VBlankThreadMain() {
  using clock = std::chrono::steady_clock;
  constexpr auto interval = std::chrono::nanoseconds(1000000000 / 60);
  auto* dispatcher = rex::system::kernel_state()->function_dispatcher();
  auto* thread = rex::system::XThread::GetCurrentThread();
  thread->SetActiveCpu(2);  // como o GraphicsSystem
  uint64_t count = 0;
  for (auto next = clock::now() + interval;; next += interval) {
    std::this_thread::sleep_until(next);
    // Processo suspenso: retoma a partir de agora, sem rajada.
    if (clock::now() - next > 4 * interval) next = clock::now();
    const uint32_t device = renut::gpu::native::GlobalDevice();
    if (!device) continue;
    uint64_t args[] = {device};
    dispatcher->ExecuteInterrupt(thread->thread_state(), SOULS_VBLANK_HANDLER, args, 1);
    if (++count == 1 || count == 600) REXLOG_INFO("Renut: {} VBlanks do Direct3D (device {:08X})", count, device);
  }
}

void StartVBlank() {
  g_vblank_thread = rex::system::object_ref<rex::system::XHostThread>(
      new rex::system::XHostThread(rex::system::kernel_state(), 128 * 1024, 0, [] { return VBlankThreadMain(); }));
  g_vblank_thread->set_name("Renut VBlank");
  g_vblank_thread->Create();
}

}  // namespace

extern "C" void SoulsGuestDeviceReady() {  // d3d/hooks/device.cpp, com o device do jogo pronto
  static std::once_flag once;
  std::call_once(once, StartVBlank);
}

REX_EXTERN(__imp__sub_826B3510);
REX_HOOK_RAW(sub_826B3510) {  // D3DDevice_Swap
  if (!banjo::renut_gpu::Active()) {
    __imp__sub_826B3510(ctx, base);
    return;
  }
  if (rex_vdswap_hook) rex_vdswap_hook();
  // Relogio da GPU Adreno, como no renderizador emulado (adrenotools_turbo; devolvido na pausa e ao fechar).
  rex::ui::vulkan::RequestGpuPowerControlIfDue();
  ShotOnSwap();
  g_swaps.fetch_add(1);
  rex::perf::RecordGuestSwap();
  renut_native_sub_826B3510(ctx, base);
}
REX_EXTERN(__imp__sub_826BCD40);
REX_HOOK_RAW(sub_826BCD40) {  // D3DDevice_DrawIndexedVertices
  // Sem macro: ela juntaria renut_native_ ao nome ja trocado.
  if (banjo::renut_gpu::Active()) return renut_native_sub_826BCD40(ctx, base);
  __imp__sub_826BCD40(ctx, base);
}
REX_EXTERN(__imp__sub_826BC928);
REX_HOOK_RAW(sub_826BC928) {  // D3DDevice_DrawVertices
  // Sem macro: ela juntaria renut_native_ ao nome ja trocado.
  if (banjo::renut_gpu::Active()) return renut_native_sub_826BC928(ctx, base);
  __imp__sub_826BC928(ctx, base);
}

// D3DDevice_BeginIndexedVertices: os menus e o HUD dos dois jogos. Os dois ultimos argumentos sao r10 e a pilha.
namespace renut::gpu {
uint32_t SoulsBeginIndexedVertices(uint32_t device, uint32_t primitive, uint32_t base_vertex, uint32_t num_vertices,
                                   uint32_t index_count, uint32_t index_format, uint32_t stride, uint32_t indices_out,
                                   uint32_t vertices_out);  // d3d/hooks/draw.cpp
}
#if defined(SOULS_RENUT_DS1)
#define SOULS_BEGIN_INDEXED sub_8268B450
#define SOULS_BEGIN_INDEXED_ORIGINAL __imp__sub_8268B450
#else
#define SOULS_BEGIN_INDEXED sub_829F2A10
#define SOULS_BEGIN_INDEXED_ORIGINAL __imp__sub_829F2A10
#endif
REX_EXTERN(SOULS_BEGIN_INDEXED_ORIGINAL);
REX_HOOK_RAW(SOULS_BEGIN_INDEXED) {
  if (!banjo::renut_gpu::Active()) {
    SOULS_BEGIN_INDEXED_ORIGINAL(ctx, base);
    return;
  }
  const uint32_t vertices_out = *renut::gpu::GuestPtr<const rex::be<uint32_t>>(ctx.r1.u32 + 84);
  ctx.r3.u64 = renut::gpu::SoulsBeginIndexedVertices(ctx.r3.u32, ctx.r4.u32, ctx.r5.u32, ctx.r6.u32, ctx.r7.u32,
                                                     ctx.r8.u32, ctx.r9.u32, ctx.r10.u32, vertices_out);
}

#if defined(SOULS_RENUT_DS1)
// O DS1 desenha a cena em faixas da EDRAM (predicated tiling). Aqui o alvo tem o tamanho da imagem: as faixas viram uma
// so, que cobre todas, e o Direct3D do jogo faz o resto (limpa, desenha e resolve uma vez).
namespace renut::gpu {
void SoulsQueueTilingExtent(uint32_t width, uint32_t height);  // d3d/hooks/draw.cpp
}
namespace {
uint32_t g_tile_count = 0;

// Um D3DRECT na pilha do convidado, abaixo do quadro de quem chama, com a uniao dos retangulos dados.
struct UnionRect {
  uint32_t va = 0, width = 0, height = 0;
  uint64_t saved_r1;
  PPCContext& ctx;
  UnionRect(PPCContext& c, uint32_t rects_va, uint32_t count) : saved_r1(c.r1.u64), ctx(c) {
    const auto* in = renut::gpu::GuestPtr<const rex::be<uint32_t>>(rects_va);
    if (!in || !count) return;
    uint32_t x1 = ~0u, y1 = ~0u;
    for (uint32_t i = 0; i < count; ++i, in += 4) {
      x1 = std::min(x1, uint32_t(in[0]));
      y1 = std::min(y1, uint32_t(in[1]));
      width = std::max(width, uint32_t(in[2]));
      height = std::max(height, uint32_t(in[3]));
    }
    // Os argumentos 9 em diante ficam no quadro de quem chama: copiados para o quadro novo.
    constexpr uint32_t kFrame = 256, kCopied = 176;
    const uint32_t old_sp = c.r1.u32, sp = old_sp - kFrame;
    auto* to = renut::gpu::GuestPtr<uint8_t>(sp);
    std::memcpy(to, renut::gpu::GuestPtr<uint8_t>(old_sp), kCopied);
    *reinterpret_cast<rex::be<uint32_t>*>(to) = old_sp;
    va = sp + kCopied;
    auto* out = reinterpret_cast<rex::be<uint32_t>*>(to + kCopied);
    out[0] = x1, out[1] = y1, out[2] = width, out[3] = height;
    c.r1.u64 = sp;
  }
  ~UnionRect() { ctx.r1.u64 = saved_r1; }
};
}  // namespace

REX_EXTERN(__imp__sub_8269CB00);
REX_HOOK_RAW(sub_8269CB00) {  // D3DDevice_BeginTiling(device, flags, count, rects, color, z, stencil)
  if (!banjo::renut_gpu::Active()) {
    __imp__sub_8269CB00(ctx, base);
    return;
  }
  g_tile_count = ctx.r5.u32;
  UnionRect all(ctx, ctx.r6.u32, g_tile_count);
  if (all.va) {
    renut::gpu::SoulsQueueTilingExtent(all.width, all.height);
    ctx.r5.u64 = 1;
    ctx.r6.u64 = all.va;
  }
  __imp__sub_8269CB00(ctx, base);
}

REX_EXTERN(__imp__sub_8269CF38);
REX_HOOK_RAW(sub_8269CF38) {  // D3DDevice_EndTiling(device, flags, rects, texture, color, z, stencil, parameters)
  if (!banjo::renut_gpu::Active()) {
    __imp__sub_8269CF38(ctx, base);
    return;
  }
  {
    UnionRect all(ctx, ctx.r5.u32, ctx.r5.u32 ? g_tile_count : 0);
    if (all.va) ctx.r5.u64 = all.va;
    __imp__sub_8269CF38(ctx, base);
  }
  renut::gpu::SoulsQueueTilingExtent(0, 0);
}

// As faixas viram listas de comandos que a GPU percorreria uma vez por faixa. Sem ela as listas sao escritas numa area de
// descarte, e o envio delas (o fim do BeginTiling e do EndTiling) so repoe o estado: o original encadeia os blocos por
// ponteiros que aqui ficam nulos, e o jogo caia no primeiro quadro do mundo.
REX_EXTERN(__imp__sub_8268E9B0);
REX_HOOK_RAW(sub_8268E9B0) {  // bloco novo de uma lista: {primeiro, atual, tamanho, escrita, fim, device}
  if (!banjo::renut_gpu::Active()) {
    __imp__sub_8268E9B0(ctx, base);
    return;
  }
  constexpr uint32_t kSize = 0x4000;
  static const uint32_t sink = renut::gpu::records::AllocPhysicalBlock(kSize);
  auto* list = renut::gpu::GuestPtr<rex::be<uint32_t>>(ctx.r3.u32);
  list[0] = sink, list[1] = sink, list[3] = sink + 4, list[4] = sink + kSize - 64;
  ctx.r3.u64 = sink + 4;
}
REX_EXTERN(__imp__sub_8269C018);
REX_HOOK_RAW(sub_8269C018) {  // envio das listas (device, faixas, opcoes)
  if (!banjo::renut_gpu::Active()) {
    __imp__sub_8269C018(ctx, base);
    return;
  }
  auto* device = renut::gpu::GuestPtr<uint8_t>(ctx.r3.u32);
  const auto word = [device](uint32_t offset) -> rex::be<uint32_t>& {
    return *reinterpret_cast<rex::be<uint32_t>*>(device + offset);
  };
  word(13584) = 0, word(13588) = 0;
  for (uint32_t list = 13600; list <= 13744; list += 24) word(list + 16) = 0;  // o fim: a proxima escrita pede um bloco
  device[11069] &= uint8_t(~0x20);
  ctx.r3.u64 = 0;
}
#endif

// ---- Driver Vulkan e funcoes exigidas (de ProjectSwordMan/src/renut_glue.cpp) ----
static void* OpenVulkanDriver();

// Uma so abertura por processo (a verificacao de funcoes e o plume usam o mesmo driver).
extern "C" void* plume_android_vulkan_library() {
  static void* const handle = OpenVulkanDriver();
  return handle;
}

static void* OpenVulkanDriver() {
  swordman::gpu_reset::StartWatch();
  // Laboratorio: variaveis de ambiente do driver e do plume, NOME=valor separadas por ponto e virgula.
  std::istringstream lab(REXCVAR_GET(souls_renut_env));
  for (std::string item; std::getline(lab, item, ';');) {
    const size_t equals = item.find('=');
    if (equals == std::string::npos) continue;
    setenv(item.substr(0, equals).c_str(), item.c_str() + equals + 1, 1);
    REXLOG_INFO("Renut: ambiente {}", item);
  }
  const char* driver_dir = std::getenv("REX_VULKAN_DRIVER_DIR");
  const char* driver_name = std::getenv("REX_VULKAN_DRIVER_NAME");
  const char* hook_dir = std::getenv("REX_NATIVE_LIB_DIR");
  if (!driver_dir || !*driver_dir || !driver_name || !*driver_name || !hook_dir || !*hook_dir) {
    REXLOG_INFO("Renut: driver Vulkan do sistema");
    return nullptr;
  }
  std::string dir(driver_dir), hooks(hook_dir);
  if (dir.back() != '/') dir += '/';
  if (hooks.back() != '/') hooks += '/';
  void* handle = adrenotools_open_libvulkan(RTLD_NOW, ADRENOTOOLS_DRIVER_CUSTOM, nullptr, hooks.c_str(), dir.c_str(),
                                            driver_name, nullptr, nullptr);
  if (handle) {
    REXLOG_INFO("Renut: driver Vulkan alternativo {}{}", dir, driver_name);
  } else {
    const char* error = dlerror();
    REXLOG_ERROR("Renut: o driver alternativo {}{} falhou a carregar ({}); a usar o do sistema", dir, driver_name,
                 error ? error : "sem detalhe");
  }
  return handle;
}

#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>

namespace renut::gpu {
void SetMaxVertexInputLocations(uint32_t count);  // render/vertex_format.cpp
}
namespace plume {
void SetAndroidClearFold(bool enabled);  // renut/0027
}
REXCVAR_DEFINE_BOOL(swordman_renut_clear_fold, true, "SwordMan",
                    "Renut: um clear do alvo inteiro antes do primeiro draw do passe abre o passe com loadOp CLEAR (a GPU "
                    "por blocos nao le o alvo da memoria); false = clear dentro do passe, como antes")
    .lifecycle(rex::cvar::Lifecycle::kInitOnly);

bool SwordManRenutDeviceSupported(std::string* why) {
  plume::SetAndroidClearFold(REXCVAR_GET(swordman_renut_clear_fold));
  void* library = plume_android_vulkan_library();
  if (!library) library = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
  auto get_instance_proc = library ? reinterpret_cast<PFN_vkGetInstanceProcAddr>(
                                         dlsym(library, "vkGetInstanceProcAddr"))
                                   : nullptr;
  if (!get_instance_proc) {
    REXLOG_ERROR("Renut: sem driver Vulkan");
    if (why) *why = "vulkan";
    return false;
  }
  auto create_instance =
      reinterpret_cast<PFN_vkCreateInstance>(get_instance_proc(nullptr, "vkCreateInstance"));
  VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
  app.apiVersion = VK_API_VERSION_1_2;
  VkInstanceCreateInfo info{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
  info.pApplicationInfo = &app;
  VkInstance instance = VK_NULL_HANDLE;
  if (!create_instance || create_instance(&info, nullptr, &instance) != VK_SUCCESS) {
    REXLOG_ERROR("Renut: vkCreateInstance (Vulkan 1.2) falhou");
    if (why) *why = "vulkan-1.2";
    return false;
  }
#define SM_VK(name) auto name = reinterpret_cast<PFN_##name>(get_instance_proc(instance, #name))
  SM_VK(vkDestroyInstance);
  SM_VK(vkEnumeratePhysicalDevices);
  SM_VK(vkGetPhysicalDeviceFeatures2);
  SM_VK(vkGetPhysicalDeviceProperties2);
  SM_VK(vkGetPhysicalDeviceFormatProperties);
#undef SM_VK
  uint32_t count = 1;
  VkPhysicalDevice device = VK_NULL_HANDLE;
  vkEnumeratePhysicalDevices(instance, &count, &device);
  std::string missing;
  if (!device) {
    missing = " dispositivo";
  } else {
    VkPhysicalDeviceVulkan12Features f12{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES};
    VkPhysicalDeviceFeatures2 f{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, &f12};
    vkGetPhysicalDeviceFeatures2(device, &f);
    VkPhysicalDeviceVulkan12Properties p12{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_PROPERTIES};
    VkPhysicalDeviceProperties2 p{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &p12};
    vkGetPhysicalDeviceProperties2(device, &p);
    VkFormatProperties d32s8{};
    vkGetPhysicalDeviceFormatProperties(device, VK_FORMAT_D32_SFLOAT_S8_UINT, &d32s8);
    const auto need = [&](bool ok, const char* what) {
      if (!ok) missing += std::string(" ") + what;
    };
    // Mali Bifrost e Valhall v9: sem robustez de pipeline a GPU sai da memoria e o driver a perde (Dragon Burst).
    if (p.properties.vendorID == 0x13B5) {
      const char* g = std::strstr(p.properties.deviceName, "Mali-G");
      if (g && std::atoi(g + 6) < 100 && REXCVAR_GET(banjo_gpu_robustness_off)) {
        REXCVAR_SET(banjo_gpu_robustness_off, false);
        REXLOG_INFO("Renut: {}: robustez de pipeline ligada", p.properties.deviceName);
      }
    }
    renut::gpu::SetMaxVertexInputLocations(p.properties.limits.maxVertexInputAttributes);
    need(f12.bufferDeviceAddress, "bufferDeviceAddress");
    // So o bc_decode_cs usa inteiros de 64 bits, e ele so entra sem texturas BC (Mali). O driver Qualcomm nao os tem.
    need(f.features.shaderInt64 || f.features.textureCompressionBC, "shaderInt64");
    need(f12.descriptorIndexing && f12.runtimeDescriptorArray && f12.descriptorBindingPartiallyBound &&
             f12.descriptorBindingVariableDescriptorCount && f12.descriptorBindingSampledImageUpdateAfterBind,
         "descriptorIndexing");
    need(p12.maxDescriptorSetUpdateAfterBindSampledImages >= 8192, "8192-texturas");
    // Sem texturas BC (Mali) o Renut descomprime-as no upload (renut/0020, swordman_renut_bc_decode): ja nao falta.
    // RADV nas Xclipse (Samsung/AMD): BC4/BC5/BC7 emulados pelo driver (convertidos para EAC/BC3, e uma copia de volta
    // devolve o convertido): auto -> descompressao por compute, exata.
    const bool radv_xclipse = p12.driverID == VK_DRIVER_ID_MESA_RADV &&
                              std::strstr(p.properties.deviceName, "Xclipse") != nullptr;
    if (radv_xclipse && REXCVAR_GET(swordman_renut_bc_decode) == "auto") {
      REXCVAR_SET(swordman_renut_bc_decode, std::string("compute"));
      REXLOG_INFO("Renut: RADV na Xclipse, texturas BC descomprimidas por compute (swordman_renut_bc_decode)");
    }
    if (!f.features.textureCompressionBC) {
      REXLOG_INFO("Renut: o driver nao tem texturas BC; descomprimidas no upload (swordman_renut_bc_decode = {})",
                  REXCVAR_GET(swordman_renut_bc_decode));
    }
    // Mali (IDVS): sem vertexPipelineStoresAndAtomics, porque o vertex shader pode correr mais de uma vez por vertice. O
    // memexport dos vertex shaders do jogo so faz escritas simples (o mesmo valor no mesmo sitio), sem atomicos: repetir
    // nao muda o resultado. Aviso em vez de recusa (o Renut fora do Adreno e experimental, escolha do jogador).
    if (!f.features.vertexPipelineStoresAndAtomics) {
      REXLOG_WARN("Renut: o driver nao tem vertexPipelineStoresAndAtomics (memexport nos vertex shaders sem garantia)");
    }
    need(d32s8.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT, "D32S8");
    // Driver Qualcomm no Adreno 710/720 (Galaxy A36, driver 0800.58, issue #9): SIGBUS com a pilha corrompida
    // (pc = lr = 0x200000001) logo depois da swapchain, em todos os arranques do Renut; o Turnip (ARMSX2) roda. O 750
    // (issue #11) e o 830 (Odin 3) rodam com o driver Qualcomm. O launcher le o motivo e sugere o Turnip.
    if (p12.driverID == VK_DRIVER_ID_QUALCOMM_PROPRIETARY) {
      const char* adreno = std::strstr(p.properties.deviceName, "Adreno");
      const int model = adreno ? std::atoi(adreno + std::strcspn(adreno, "0123456789")) : 0;
      if (model >= 700 && model < 730) {
        REXLOG_ERROR("Renut: driver Qualcomm {} no {} fecha ao abrir o Renut (issue #9); a usar o Xenia",
                     p12.driverInfo, p.properties.deviceName);
        need(false, "crash-qualcomm-a7xx");
      }
    }
    // O layout dos draws usa 8 descriptor sets. Com 5 a 7 o Renut compacta, com 4 junta tambem os samplers a tabela de
    // texturas (backend/video.cpp). O Turnip diz 4 mas liga os 8.
    if (p12.driverID != VK_DRIVER_ID_MESA_TURNIP) {
      need(p.properties.limits.maxBoundDescriptorSets >= 4, "4-descriptor-sets");
    }
    REXLOG_INFO("Renut: limites maxBoundDescriptorSets {} maxPerStageDescriptorUpdateAfterBindSampledImages {} "
                "maxDescriptorSetUpdateAfterBindSampledImages {} maxPerStageUpdateAfterBindResources {} "
                "maxDescriptorSetUpdateAfterBindUniformBuffersDynamic {} maxPushConstantsSize {}",
                p.properties.limits.maxBoundDescriptorSets, p12.maxPerStageDescriptorUpdateAfterBindSampledImages,
                p12.maxDescriptorSetUpdateAfterBindSampledImages, p12.maxPerStageUpdateAfterBindResources,
                p12.maxDescriptorSetUpdateAfterBindUniformBuffersDynamic, p.properties.limits.maxPushConstantsSize);
    REXLOG_INFO("Renut: {} (Vulkan {}.{}), geometryShader {}", p.properties.deviceName,
                VK_API_VERSION_MAJOR(p.properties.apiVersion), VK_API_VERSION_MINOR(p.properties.apiVersion),
                f.features.geometryShader ? "sim" : "nao (retangulos e point sprites ficam errados)");
  }
  vkDestroyInstance(instance, nullptr);
  if (!missing.empty()) {
    REXLOG_ERROR("Renut: o driver nao tem{}; a usar o Xenia", missing);
    if (why) *why = missing.substr(1);
    return false;
  }
  WatchForNoFrames();
  return true;
}
