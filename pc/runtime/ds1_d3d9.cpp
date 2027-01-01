// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#include "ds1_runtime.hpp"
#include "ds1_texture_util.hpp"

#include <d3d9.h>

#ifdef __ANDROID__
#include <android/log.h>
#include <adrenotools/driver.h>
#include <vulkan/vulkan_core.h>
#define D3DLOGI(fmt, ...) do { if (!::ds1::g_ds1_debug) break; __android_log_print(ANDROID_LOG_INFO,  "DS1PC", fmt, ##__VA_ARGS__); std::fprintf(stderr, "[DS1-D3D9] " fmt "\n", ##__VA_ARGS__); } while(0)
#define D3DLOGE(fmt, ...) do { __android_log_print(ANDROID_LOG_ERROR, "DS1PC", fmt, ##__VA_ARGS__); std::fprintf(stderr, "[DS1-D3D9-ERR] " fmt "\n", ##__VA_ARGS__); } while(0)
#else
#define D3DLOGI(fmt, ...) DS1_DLOG("[DS1-D3D9] " fmt "\n", ##__VA_ARGS__)
#define D3DLOGE(fmt, ...) std::fprintf(stderr, "[DS1-D3D9-ERR] " fmt "\n", ##__VA_ARGS__)
#endif

#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <string>
#include <unistd.h>
#include <mutex>
#include <thread>
#include <unordered_map>
#include <vector>

namespace ds1 {

namespace {

using Direct3DCreate9Fn = IDirect3D9* (*)(UINT sdk_version);
using DxvkAndroidSetWindowFn = void (*)(void* window);
using DxvkAndroidGetWindowHandleFn = HWND (*)();
using DxvkAndroidSetRenderSizeFn = void (*)(uint32_t w, uint32_t h);
using DxvkAndroidSetGipaFn = void (*)(void* gipa);

void* g_dxvk_dl = nullptr;
void* g_custom_vk_dl = nullptr;
Direct3DCreate9Fn g_dxvk_create9 = nullptr;
DxvkAndroidSetWindowFn g_dxvk_set_window = nullptr;
DxvkAndroidGetWindowHandleFn g_dxvk_get_hwnd = nullptr;
DxvkAndroidSetRenderSizeFn g_dxvk_set_render_size = nullptr;

void* g_native_window = nullptr;

// Tela apagada e troca de app (P8). O Android destroi a janela assim que surfaceDestroyed volta: set_native_window(nullptr)
// so retorna com a thread de apresentacao parada e o ultimo present ja entregue ao driver. Ela fica parada ate a janela
// nova chegar, e o jogo com ela.
std::mutex g_win_mtx;
std::condition_variable g_win_cv;
bool g_presenting = false; // dentro de um Present, ou esvaziando a fila do DXVK
bool g_parked = false;     // parada, com a fila do DXVK vazia

enum class ObjKind : uint32_t {
    None = 0, D3D9 = 1, Device = 2, Texture = 3, CubeTex = 4, Surface = 5,
    VB = 6, IB = 7, VDecl = 8, VS = 9, PS = 10, Query = 11, StateBlock = 12, VolTex = 13
};

struct GuestComObj {
    ObjKind kind = ObjKind::None;
    IUnknown* host = nullptr;
    uint32_t width = 0;
    uint32_t height = 0;
    uint32_t format = 0;
    bool dxt_emulated = false; // true quando GPU Mali sem BCn: host texture e A8R8G8B8, guest escreve DXT1/3/5
    uint32_t size_bytes = 0;
    uint32_t shadow_va = 0;
    uint32_t shadow_cap = 0;
    void* host_locked_ptr = nullptr;
    uint32_t lock_offset = 0;
    uint32_t lock_size = 0;
    uint32_t lock_flags = 0;
    tex::LockRegion lock_region;
    int32_t ref_count = 1;
};

std::mutex g_d3d_mtx;
std::unordered_map<uint32_t, GuestComObj> g_objs;
std::unordered_map<IUnknown*, uint32_t> g_host_to_guest;
uint32_t g_vt_d3d9 = 0;
uint32_t g_vt_dev  = 0;
uint32_t g_vt_res  = 0;

std::atomic<uint64_t> g_present_count{0};
std::atomic<uint32_t> g_draw_calls{0};
std::atomic<uint32_t> g_clears{0};
std::atomic<uint32_t> g_tex_created{0};
std::atomic<uint32_t> g_vs_created{0};
std::atomic<uint32_t> g_ps_created{0};
auto g_fps_t0 = std::chrono::steady_clock::now();
uint64_t g_fps_frames = 0;
bool g_gpu_has_bcn = true;

using tex::is_dxt;

inline float as_float(uint32_t u) {
    float f = 0.0f;
    std::memcpy(&f, &u, 4);
    return f;
}

#ifdef __ANDROID__
static void* open_custom_vulkan_driver() {
    const char* driver_dir = std::getenv("REX_VULKAN_DRIVER_DIR");
    const char* driver_name = std::getenv("REX_VULKAN_DRIVER_NAME");
    const char* hook_dir = std::getenv("REX_NATIVE_LIB_DIR");
    if (!driver_dir || !*driver_dir || !driver_name || !*driver_name || !hook_dir || !*hook_dir) {
        return nullptr;
    }
    std::string ddir(driver_dir);
    if (ddir.back() != '/') ddir += '/';
    std::string hdir(hook_dir);
    if (hdir.back() != '/') hdir += '/';
    g_custom_vk_dl = adrenotools_open_libvulkan(
        RTLD_NOW, ADRENOTOOLS_DRIVER_CUSTOM, nullptr,
        hdir.c_str(), ddir.c_str(), driver_name, nullptr, nullptr);
    if (!g_custom_vk_dl) {
        const char* err = dlerror();
        D3DLOGE("Falha ao carregar driver Vulkan customizado %s%s (%s) -> fallback sistema",
                ddir.c_str(), driver_name, err ? err : "erro");
        if (const char* app_dir = std::getenv("REX_APP_DIR"); app_dir && *app_dir) {
            std::string fail_path = std::string(app_dir) + "/driver/.failed";
            if (FILE* f = std::fopen(fail_path.c_str(), "w")) {
                std::fprintf(f, "Falha ao carregar %s (%s)", driver_name, err ? err : "erro no loader");
                std::fclose(f);
            }
        }
        return nullptr;
    }
    void* gipa = dlsym(g_custom_vk_dl, "vkGetInstanceProcAddr");
    D3DLOGI("Vulkan custom driver carregado via adrenotools: %s%s (gipa=%p)", ddir.c_str(), driver_name, gipa);
    return gipa;
}

// Escolha do DXVK (DS1_PC_DXVK=auto|1|2, padrao auto). O APK leva o dxvk-native 1.9.2b
// (libdxvk_android.so, Vulkan 1.1) e o DXVK 2.7.1 (libdxvk2_android.so, Vulkan 1.3 + VK_KHR_maintenance5).
// No auto, o 2.7.1 so e usado se o driver (o alternativo, se houver) tiver Vulkan 1.3 e maintenance5 e a GPU
// nao for um Adreno 6xx de entrada: no Mi A3 (Adreno 610 + Turnip) o 2.7.1 dava 10,3 FPS contra 12,8 do
// 1.9.2b; no RP5 (Adreno 650 + Turnip) dava +6%; no RG Cube (Mali-G57, sem maintenance5) dava crash.
static bool vulkan_supports_dxvk2(void* custom_gipa, std::string& why) {
    void* sys = nullptr;
    auto gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(custom_gipa);
    if (!gipa) {
        sys = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
        if (sys) gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(sys, "vkGetInstanceProcAddr"));
    }
    if (!gipa) { why = "sem vkGetInstanceProcAddr"; return false; }
    bool ok = false;
    uint32_t inst_ver = VK_API_VERSION_1_0;
    if (auto enum_ver = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(gipa(nullptr, "vkEnumerateInstanceVersion"))) {
        enum_ver(&inst_ver);
    }
    auto create = reinterpret_cast<PFN_vkCreateInstance>(gipa(nullptr, "vkCreateInstance"));
    VkInstance inst = VK_NULL_HANDLE;
    if (inst_ver < VK_API_VERSION_1_3) {
        why = "instancia Vulkan < 1.3";
    } else if (!create) {
        why = "sem vkCreateInstance";
    } else {
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
        app.pApplicationName = "ds1pc-dxvk-probe";
        app.apiVersion = VK_API_VERSION_1_3;
        VkInstanceCreateInfo ci{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
        ci.pApplicationInfo = &app;
        if (create(&ci, nullptr, &inst) != VK_SUCCESS) { inst = VK_NULL_HANDLE; why = "vkCreateInstance falhou"; }
    }
    if (inst) {
        auto destroy = reinterpret_cast<PFN_vkDestroyInstance>(gipa(inst, "vkDestroyInstance"));
        auto enum_pd = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(gipa(inst, "vkEnumeratePhysicalDevices"));
        auto get_props = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(gipa(inst, "vkGetPhysicalDeviceProperties"));
        auto enum_ext = reinterpret_cast<PFN_vkEnumerateDeviceExtensionProperties>(
            gipa(inst, "vkEnumerateDeviceExtensionProperties"));
        uint32_t n = 1;
        VkPhysicalDevice pd = VK_NULL_HANDLE;
        if (enum_pd && get_props && enum_ext && enum_pd(inst, &n, &pd) >= 0 && n && pd) {
            VkPhysicalDeviceProperties props{};
            get_props(pd, &props);
            uint32_t ne = 0;
            enum_ext(pd, nullptr, &ne, nullptr);
            std::vector<VkExtensionProperties> exts(ne);
            if (ne) enum_ext(pd, nullptr, &ne, exts.data());
            bool m5 = false;
            for (const auto& e : exts) m5 |= std::strcmp(e.extensionName, "VK_KHR_maintenance5") == 0;
            int adreno = 0;
            if (const char* a = std::strstr(props.deviceName, "Adreno (TM) ")) adreno = std::atoi(a + 12);
            char buf[256];
            std::snprintf(buf, sizeof(buf), "%s, Vulkan %u.%u, maintenance5=%d", props.deviceName,
                          VK_API_VERSION_MAJOR(props.apiVersion), VK_API_VERSION_MINOR(props.apiVersion), m5 ? 1 : 0);
            why = buf;
            if (props.apiVersion < VK_API_VERSION_1_3) why += " (precisa 1.3)";
            else if (!m5) why += " (sem maintenance5)";
            else if (adreno >= 600 && adreno < 630) why += " (Adreno 6xx de entrada: 1.9.2b e mais rapido)";
            else ok = true;
        } else {
            why = "nenhuma GPU Vulkan";
        }
        if (destroy) destroy(inst, nullptr);
    }
    if (sys) dlclose(sys);
    return ok;
}
#endif

void ensure_dxvk_loaded() {
    if (g_dxvk_dl) return;
#ifdef __ANDROID__
    void* custom_gipa = open_custom_vulkan_driver();
    std::string dxvk2_path;
    if (const char* d = std::getenv("REX_NATIVE_LIB_DIR"); d && *d) {
        dxvk2_path = std::string(d) + "/libdxvk2_android.so";
        if (access(dxvk2_path.c_str(), R_OK) != 0) dxvk2_path.clear();
    }
    const char* want = std::getenv("DS1_PC_DXVK");
    const std::string mode = (want && *want) ? want : "auto";
    bool use2 = false;
    if (!dxvk2_path.empty() && mode != "1") {
        std::string why;
        const bool fits = vulkan_supports_dxvk2(custom_gipa, why);
        use2 = (mode == "2") || fits;
        D3DLOGI("DXVK: modo %s, %s -> %s", mode.c_str(), why.c_str(), use2 ? "2.7.1" : "1.9.2b");
    }
    const char* candidates[] = { use2 ? dxvk2_path.c_str() : "libdxvk_android.so", "libdxvk_android.so", nullptr };
#else
    // Build host (Linux): DS1_DXVK_D3D9_LIB aponta para uma libdxvk_d3d9.so nativa; senao usa o loader padrao.
    const char* env_lib = std::getenv("DS1_DXVK_D3D9_LIB");
    const char* candidates[] = {
        (env_lib && *env_lib) ? env_lib : "libdxvk_d3d9.so",
        "libdxvk_d3d9.so",
        nullptr
    };
#endif
    for (int i = 0; candidates[i]; ++i) {
        g_dxvk_dl = dlopen(candidates[i], RTLD_NOW | RTLD_LOCAL);
        if (g_dxvk_dl) {
#ifdef __ANDROID__
            if (custom_gipa) {
                auto set_gipa = reinterpret_cast<DxvkAndroidSetGipaFn>(dlsym(g_dxvk_dl, "dxvkAndroidSetInstanceProcAddr"));
                if (set_gipa) {
                    set_gipa(custom_gipa);
                    D3DLOGI("Vulkan custom driver injetado no DXVK (gipa=%p)", custom_gipa);
                } else {
                    D3DLOGE("dxvkAndroidSetInstanceProcAddr nao encontrado em libdxvk_android.so!");
                }
            }
#endif
            g_dxvk_create9 = reinterpret_cast<Direct3DCreate9Fn>(dlsym(g_dxvk_dl, "Direct3DCreate9"));
            g_dxvk_set_window = reinterpret_cast<DxvkAndroidSetWindowFn>(dlsym(g_dxvk_dl, "dxvkAndroidSetWindow"));
            g_dxvk_get_hwnd = reinterpret_cast<DxvkAndroidGetWindowHandleFn>(dlsym(g_dxvk_dl, "dxvkAndroidGetWindowHandle"));
            g_dxvk_set_render_size = reinterpret_cast<DxvkAndroidSetRenderSizeFn>(dlsym(g_dxvk_dl, "dxvkAndroidSetRenderSize"));
            D3DLOGI("DXVK carregado: %s (Direct3DCreate9=%p)", candidates[i], reinterpret_cast<void*>(g_dxvk_create9));
            {
                std::lock_guard<std::mutex> lk(g_win_mtx);
                if (g_dxvk_set_window && g_native_window) g_dxvk_set_window(g_native_window);
            }
            if (g_dxvk_set_render_size) {
                g_dxvk_set_render_size(static_cast<uint32_t>(graphics_config().width),
                                       static_cast<uint32_t>(graphics_config().height));
            }
            break;
        }
    }
    if (!g_dxvk_create9) {
        D3DLOGE("DXVK nao encontrado; operando em modo diagnostico");
    }
}

uint32_t create_guest_obj(uint8_t* base, uint32_t vt_va, GuestComObj info) {
    uint32_t obj_va = alloc_com_object(base, vt_va, 16);
    if (obj_va) {
        wr32(base, obj_va + 4u, 0x44334439u); // "D3D9" fast-path magic
        wr64(base, obj_va + 8u, static_cast<uint64_t>(reinterpret_cast<uintptr_t>(info.host)));
    }
    uint32_t stale_shadow = 0;
    {
        std::lock_guard<std::mutex> lk(g_d3d_mtx);
        if (info.host) {
            // O alocador do host devolve o mesmo endereco para outro objeto (P6). O wrapper antigo ainda registrado e de um
            // objeto que ja morreu por dentro do DXVK (a superficie morre com a textura, sem Release do jogo).
            auto h = g_host_to_guest.find(info.host);
            if (h != g_host_to_guest.end() && h->second != obj_va) {
                if (auto old = g_objs.find(h->second); old != g_objs.end()) {
                    stale_shadow = old->second.host_locked_ptr ? 0 : old->second.shadow_va;
                    wr32(base, old->first + 4u, 0);
                    wr64(base, old->first + 8u, 0);
                    g_objs.erase(old);
                }
            }
            g_host_to_guest[info.host] = obj_va;
        }
        g_objs[obj_va] = info;
    }
    if (stale_shadow) dfd::rt::KernelState::instance().process_heap().free(stale_shadow);
    return obj_va;
}

// Release que zerou a contagem: o wrapper do guest morre. Sem isto, os getters chamados a cada quadro
// (GetSurfaceLevel, GetBackBuffer, GetRenderTarget, GetDepthStencilSurface) criavam um wrapper novo por
// chamada que nunca saia de g_objs nem do heap do guest (~3 KB de heap nativo por quadro).
static void destroy_guest_obj(uint32_t obj_va) {
    uint32_t shadow = 0;
    {
        std::lock_guard<std::mutex> lk(g_d3d_mtx);
        auto it = g_objs.find(obj_va);
        if (it == g_objs.end()) return;
        if (it->second.host) {
            auto h = g_host_to_guest.find(it->second.host);
            if (h != g_host_to_guest.end() && h->second == obj_va) g_host_to_guest.erase(h);
        }
        shadow = it->second.host_locked_ptr ? 0 : it->second.shadow_va; // travado: nao solta o shadow
        g_objs.erase(it);
    }
    auto& heap = dfd::rt::KernelState::instance().process_heap();
    if (shadow) heap.free(shadow);
    heap.free(obj_va);
}

size_t guest_obj_count() {
    std::lock_guard<std::mutex> lk(g_d3d_mtx);
    return g_objs.size();
}

// Getters (GetSurfaceLevel, GetCubeMapSurface, GetBackBuffer, GetRenderTarget, GetDepthStencilSurface): um
// wrapper por objeto do host, como no wrap_host_obj. A contagem e a do host (AddRef/Release repassam), entao
// reaproveitar o wrapper e o mesmo que o Windows faz ao devolver o mesmo ponteiro de interface.
// O tamanho e o formato vem sempre da superficie de agora: o endereco pode ser de outra, criada no lugar da antiga, e o
// LockRect calcularia o bloco com o tamanho errado (P6).
static uint32_t getter_guest_obj(uint8_t* base, GuestComObj info) {
    if (info.host) {
        D3DSURFACE_DESC desc{};
        if (SUCCEEDED(static_cast<IDirect3DSurface9*>(info.host)->GetDesc(&desc))) {
            info.width = desc.Width;
            info.height = desc.Height;
            if (!info.dxt_emulated) info.format = desc.Format;
        }
        std::lock_guard<std::mutex> lk(g_d3d_mtx);
        auto h = g_host_to_guest.find(info.host);
        auto o = h != g_host_to_guest.end() ? g_objs.find(h->second) : g_objs.end();
        if (o != g_objs.end()) {
            GuestComObj& e = o->second;
            if (e.kind != info.kind || e.width != info.width || e.height != info.height || e.format != info.format ||
                e.dxt_emulated != info.dxt_emulated) {
                static std::atomic<uint32_t> s_refreshed{0};
                if (const uint32_t n = ++s_refreshed; n <= 4) {
                    std::fprintf(stderr, "[DS1-D3D9] superficie trocada no mesmo endereco (%u): %ux%u fmt %u -> %ux%u fmt %u\n",
                                 n, e.width, e.height, e.format, info.width, info.height, info.format);
                }
                if (!e.host_locked_ptr) {
                    e.kind = info.kind;
                    e.width = info.width;
                    e.height = info.height;
                    e.format = info.format;
                    e.dxt_emulated = info.dxt_emulated;
                }
            }
            wr32(base, h->second + 4u, 0x44334439u);
            wr64(base, h->second + 8u, static_cast<uint64_t>(reinterpret_cast<uintptr_t>(info.host)));
            return h->second;
        }
    }
    return create_guest_obj(base, g_vt_res, info);
}

uint32_t wrap_host_obj(uint8_t* base, IUnknown* host, ObjKind kind) {
    if (!host) return 0;
    {
        std::lock_guard<std::mutex> lk(g_d3d_mtx);
        auto it = g_host_to_guest.find(host);
        if (it != g_host_to_guest.end()) {
            auto o = g_objs.find(it->second);
            // Textura e cubemap chegam pelo mesmo GetTexture; qualquer outra troca de tipo e endereco reaproveitado (P6).
            const bool tex = kind == ObjKind::Texture && o != g_objs.end() &&
                             (o->second.kind == ObjKind::CubeTex || o->second.kind == ObjKind::VolTex);
            if (o != g_objs.end() && (o->second.kind == kind || tex)) return it->second;
        }
    }
    GuestComObj info{};
    info.kind = kind;
    info.host = host;
    return create_guest_obj(base, g_vt_res, info);
}

GuestComObj* find_guest_obj(uint32_t obj_va) {
    if (!obj_va) return nullptr;
    std::lock_guard<std::mutex> lk(g_d3d_mtx);
    auto it = g_objs.find(obj_va);
    return (it != g_objs.end()) ? &it->second : nullptr;
}

template <typename T>
inline T* host_ptr(uint8_t* base, uint32_t guest_va) {
    if (!guest_va) return nullptr;
    if (base && rd32(base, guest_va + 4u) == 0x44334439u) {
        uint64_t ptr = 0;
        std::memcpy(&ptr, base + guest_va + 8u, sizeof(ptr));
        return reinterpret_cast<T*>(static_cast<uintptr_t>(ptr));
    }
    GuestComObj* o = find_guest_obj(guest_va);
    return (o && o->host) ? static_cast<T*>(o->host) : nullptr;
}

uint32_t ensure_shadow(GuestComObj* obj, uint32_t needed) {
    if (!obj->shadow_va || obj->shadow_cap < needed) {
        auto& heap = dfd::rt::KernelState::instance().process_heap();
        if (obj->shadow_va) heap.free(obj->shadow_va);
        obj->shadow_va = heap.alloc(needed + 64u, false);
        obj->shadow_cap = needed;
    }
    return obj->shadow_va;
}

// LockRect/UnlockRect de textura, face de cubemap e superficie. O guest escreve num shadow que guarda so a regiao
// travada; no Unlock ela volta linha a linha para o ponteiro do host, que ja aponta para o canto do retangulo (P4).
// Os presents do DXVK saem em outra thread. A consulta de evento entra na mesma fila depois deles: quando ela responde, o
// vkQueuePresentKHR do ultimo quadro ja voltou.
static void drain_presents(IDirect3DDevice9* dev) {
    IDirect3DQuery9* q = nullptr;
    if (!dev || FAILED(dev->CreateQuery(D3DQUERYTYPE_EVENT, &q)) || !q) return;
    q->Issue(D3DISSUE_END);
    const auto limit = std::chrono::steady_clock::now() + std::chrono::milliseconds(800);
    while (q->GetData(nullptr, 0, D3DGETDATA_FLUSH) == S_FALSE && std::chrono::steady_clock::now() < limit) {
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    q->Release();
}

// Entra num trecho que usa a janela (Present, Reset, CreateDevice). Sem janela, espera aqui a proxima.
// dev = nullptr quando ainda nao ha device para esvaziar.
static void begin_window_use(IDirect3DDevice9* dev) {
    std::unique_lock<std::mutex> lk(g_win_mtx);
    if (!g_native_window && g_dxvk_set_window) {
        g_presenting = true;
        lk.unlock();
        drain_presents(dev);
        lk.lock();
        g_presenting = false;
        g_parked = true;
        g_win_cv.notify_all();
        D3DLOGI("sem janela: apresentacao parada");
        g_win_cv.wait(lk, [] { return g_native_window != nullptr; });
        g_parked = false;
        D3DLOGI("janela nova: apresentacao retomada");
    }
    g_presenting = true;
}

static void end_window_use() {
    {
        std::lock_guard<std::mutex> lk(g_win_mtx);
        g_presenting = false;
    }
    g_win_cv.notify_all();
}

static bool read_guest_rect(uint8_t* base, uint32_t rc_va, RECT& rc) {
    if (!rc_va) return false;
    rc.left = static_cast<LONG>(rd32(base, rc_va + 0));
    rc.top = static_cast<LONG>(rd32(base, rc_va + 4));
    rc.right = static_cast<LONG>(rd32(base, rc_va + 8));
    rc.bottom = static_cast<LONG>(rd32(base, rc_va + 12));
    static std::atomic<bool> s_seen{false};
    if (!s_seen.exchange(true)) {
        std::fprintf(stderr, "[DS1-D3D9] o jogo usa LockRect com retangulo: (%ld,%ld)-(%ld,%ld)\n",
                     static_cast<long>(rc.left), static_cast<long>(rc.top),
                     static_cast<long>(rc.right), static_cast<long>(rc.bottom));
    }
    return true;
}

static void finish_lock_rect(uint8_t* base, GuestComObj* obj, uint32_t lr_va, uint32_t level_w, uint32_t level_h,
                             const RECT* rc, const D3DLOCKED_RECT& hlr, HRESULT hr, uint32_t flags) {
    const int32_t rect[4] = {rc ? static_cast<int32_t>(rc->left) : 0, rc ? static_cast<int32_t>(rc->top) : 0,
                             rc ? static_cast<int32_t>(rc->right) : 0, rc ? static_cast<int32_t>(rc->bottom) : 0};
    obj->lock_region = tex::make_region(obj->format, level_w, level_h, rc ? rect : nullptr,
                                        (obj->host && hlr.Pitch > 0) ? static_cast<uint32_t>(hlr.Pitch) : 0u,
                                        obj->dxt_emulated);
    const uint32_t sha = ensure_shadow(obj, obj->lock_region.shadow_size());
    obj->host_locked_ptr = SUCCEEDED(hr) ? hlr.pBits : nullptr;
    obj->lock_flags = flags;
    if (obj->host_locked_ptr && (flags & D3DLOCK_READONLY)) {
        obj->lock_region.to_shadow(base + sha, static_cast<const uint8_t*>(hlr.pBits));
    }
    if (lr_va) {
        wr32(base, lr_va + 0, obj->lock_region.pitch);
        wr32(base, lr_va + 4, SUCCEEDED(hr) ? sha : 0);
    }
}

static void flush_lock_rect(uint8_t* base, GuestComObj* obj) {
    if (obj->host_locked_ptr && !(obj->lock_flags & D3DLOCK_READONLY)) {
        obj->lock_region.to_host(static_cast<uint8_t*>(obj->host_locked_ptr), base + obj->shadow_va);
    }
    obj->host_locked_ptr = nullptr;
}

// ============================================================================
// Guest D3DPRESENT_PARAMETERS (32-bit x86 layout, 56 bytes) -> Host 64-bit
// ============================================================================
D3DPRESENT_PARAMETERS convert_pp(uint8_t* base, uint32_t pp_va) {
    D3DPRESENT_PARAMETERS pp{};
    pp.BackBufferWidth = static_cast<UINT>(graphics_config().width);
    pp.BackBufferHeight = static_cast<UINT>(graphics_config().height);
    pp.BackBufferFormat = D3DFMT_X8R8G8B8;
    pp.BackBufferCount = 1;
    pp.MultiSampleType = D3DMULTISAMPLE_NONE;
    pp.MultiSampleQuality = 0;
    pp.SwapEffect = D3DSWAPEFFECT_DISCARD;
    pp.Windowed = TRUE; // Sempre Windowed=TRUE no DXVK Android!
    pp.EnableAutoDepthStencil = TRUE;
    pp.AutoDepthStencilFormat = D3DFMT_D24S8;
    pp.Flags = 0;
    pp.FullScreen_RefreshRateInHz = 0;
    pp.PresentationInterval = graphics_config().vsync ? D3DPRESENT_INTERVAL_ONE : D3DPRESENT_INTERVAL_IMMEDIATE;

    if (pp_va) {
        uint32_t w = rd32(base, pp_va + 0);
        uint32_t h = rd32(base, pp_va + 4);
        if (w >= 320 && h >= 240) {
            pp.BackBufferWidth = w;
            pp.BackBufferHeight = h;
        }
        uint32_t fmt = rd32(base, pp_va + 8);
        if (fmt != 0) pp.BackBufferFormat = static_cast<D3DFORMAT>(fmt);
        uint32_t cnt = rd32(base, pp_va + 12);
        if (cnt >= 1 && cnt <= 3) pp.BackBufferCount = cnt;
        pp.EnableAutoDepthStencil = rd32(base, pp_va + 36) ? TRUE : FALSE;
        uint32_t dsfmt = rd32(base, pp_va + 40);
        DS1_DLOG("[DS1-PP] guest PresentationInterval=0x%X SwapEffect=%u Windowed=%u RefreshHz=%u\n",
                     rd32(base, pp_va + 52), rd32(base, pp_va + 24), rd32(base, pp_va + 32), rd32(base, pp_va + 48));
        if (dsfmt != 0) pp.AutoDepthStencilFormat = static_cast<D3DFORMAT>(dsfmt);
        // Grava de volta o tamanho efetivo para o jogo ficar sincronizado
        wr32(base, pp_va + 0, pp.BackBufferWidth);
        wr32(base, pp_va + 4, pp.BackBufferHeight);
    }
    if (g_dxvk_get_hwnd) {
        pp.hDeviceWindow = g_dxvk_get_hwnd();
    }
    return pp;
}

// ============================================================================
// IDirect3DResource9 / VB / IB / Texture / CubeTex / Surface / Shader / Query
// ============================================================================
static std::atomic<uint32_t> g_guest_device{0};

// Argumentos (com o this) de cada metodo das interfaces de recurso, na ordem da vtable do d3d9.h.
static uint32_t res_arg_count(ObjKind kind, uint32_t slot) {
    static constexpr uint8_t kResource[11] = {3, 1, 1, 2, 5, 4, 2, 2, 1, 1, 1};
    static constexpr uint8_t kTexture[11] = {2, 1, 1, 2, 1, 1, 3, 3, 5, 2, 2};   // 11..21, volume igual
    static constexpr uint8_t kCube[11] = {2, 1, 1, 2, 1, 1, 3, 4, 6, 3, 3};
    static constexpr uint8_t kSurface[6] = {3, 2, 4, 1, 2, 2};                   // 11..16
    static constexpr uint8_t kBuffer[3] = {5, 1, 2};
    static constexpr uint8_t kQuery[8] = {3, 1, 1, 2, 1, 1, 2, 4};
    static constexpr uint8_t kDeclOrShader[5] = {3, 1, 1, 2, 3};
    static constexpr uint8_t kStateBlock[6] = {3, 1, 1, 2, 1, 1};
    switch (kind) {
        case ObjKind::Query: return slot < 8 ? kQuery[slot] : 1;
        case ObjKind::VDecl: case ObjKind::VS: case ObjKind::PS: return slot < 5 ? kDeclOrShader[slot] : 1;
        case ObjKind::StateBlock: return slot < 6 ? kStateBlock[slot] : 1;
        default: break;
    }
    if (slot < 11) return kResource[slot];
    const uint32_t i = slot - 11;
    switch (kind) {
        case ObjKind::Texture: case ObjKind::VolTex: return i < 11 ? kTexture[i] : 1;
        case ObjKind::CubeTex: return i < 11 ? kCube[i] : 1;
        case ObjKind::Surface: return i < 6 ? kSurface[i] : 1;
        case ObjKind::VB: case ObjKind::IB: return i < 3 ? kBuffer[i] : 1;
        default: return 1;
    }
}

void d3d9_res_dispatch(X86Context& ctx, uint8_t* base, uint32_t slot) {
    uint32_t self = arg(ctx, base, 0);
    GuestComObj* obj = find_guest_obj(self);

    if (slot == 0) {
        if (uint32_t out = arg(ctx, base, 2)) wr32(base, out, self);
        ret_stdcall(ctx, 3, D3D_OK);
        return;
    }
    if (slot == 1) {
        uint32_t rc = (obj && obj->host) ? obj->host->AddRef() : (obj ? static_cast<uint32_t>(++obj->ref_count) : 1);
        ret_stdcall(ctx, 1, rc);
        return;
    }
    if (slot == 2) {
        uint32_t rc = (obj && obj->host) ? obj->host->Release() : (obj ? static_cast<uint32_t>(--obj->ref_count) : 0);
        if (rc == 0 && self) {
            wr32(base, self + 4u, 0);
            wr64(base, self + 8u, 0);
            destroy_guest_obj(self);
        }
        ret_stdcall(ctx, 1, rc);
        return;
    }
    if (!obj) { ret_stdcall(ctx, 1, D3D_OK); return; }

    // VertexBuffer (6) / IndexBuffer (7): 11=Lock(5), 12=Unlock(1), 13=GetDesc(2)
    if (obj->kind == ObjKind::VB || obj->kind == ObjKind::IB) {
        if (slot == 11) {
            uint32_t off   = arg(ctx, base, 1);
            uint32_t sz    = arg(ctx, base, 2);
            uint32_t out   = arg(ctx, base, 3);
            uint32_t flags = arg(ctx, base, 4);
            uint32_t len   = sz ? sz : (obj->size_bytes > off ? obj->size_bytes - off : 4096u);
            uint32_t sha   = ensure_shadow(obj, obj->size_bytes ? obj->size_bytes : (off + len));
            HRESULT hr = D3D_OK;
            void* hptr = nullptr;
            if (obj->host) {
                if (obj->kind == ObjKind::VB) {
                    hr = static_cast<IDirect3DVertexBuffer9*>(obj->host)->Lock(off, sz, &hptr, flags);
                } else {
                    hr = static_cast<IDirect3DIndexBuffer9*>(obj->host)->Lock(off, sz, &hptr, flags);
                }
                obj->host_locked_ptr = hptr;
                obj->lock_offset = off;
                obj->lock_size = len;
                obj->lock_flags = flags;
                if (SUCCEEDED(hr) && hptr && (flags & D3DLOCK_READONLY)) {
                    std::memcpy(base + sha + off, hptr, len);
                }
            }
            if (out) wr32(base, out, SUCCEEDED(hr) ? (sha + off) : 0);
            ret_stdcall(ctx, 5, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 12) {
            HRESULT hr = D3D_OK;
            if (obj->host) {
                if (obj->host_locked_ptr && !(obj->lock_flags & D3DLOCK_READONLY) && obj->lock_size > 0) {
                    std::memcpy(obj->host_locked_ptr, base + obj->shadow_va + obj->lock_offset, obj->lock_size);
                }
                obj->host_locked_ptr = nullptr;
                hr = (obj->kind == ObjKind::VB)
                    ? static_cast<IDirect3DVertexBuffer9*>(obj->host)->Unlock()
                    : static_cast<IDirect3DIndexBuffer9*>(obj->host)->Unlock();
            }
            ret_stdcall(ctx, 1, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 13) {
            if (uint32_t p = arg(ctx, base, 1)) {
                std::memset(base + p, 0, 32);
                wr32(base, p + 16, obj->size_bytes);
            }
            ret_stdcall(ctx, 2, D3D_OK);
            return;
        }
    }

    // Texture2D (3): 13=GetLevelCount(1), 17=GetLevelDesc(3), 18=GetSurfaceLevel(3), 19=LockRect(5), 20=UnlockRect(2)
    if (obj->kind == ObjKind::Texture) {
        auto* tex = static_cast<IDirect3DTexture9*>(obj->host);
        if (slot == 13) {
            ret_stdcall(ctx, 1, tex ? tex->GetLevelCount() : 1);
            return;
        }
        if (slot == 17) {
            uint32_t lvl = arg(ctx, base, 1);
            uint32_t p = arg(ctx, base, 2);
            D3DSURFACE_DESC desc{};
            HRESULT hr = tex ? tex->GetLevelDesc(lvl, &desc) : D3D_OK;
            if (p) {
                std::memset(base + p, 0, 32);
                wr32(base, p + 0, (tex && !obj->dxt_emulated) ? desc.Format : (obj->format ? obj->format : 21));
                wr32(base, p + 4, D3DRTYPE_SURFACE);
                wr32(base, p + 8, desc.Usage);
                wr32(base, p + 12, desc.Pool);
                wr32(base, p + 16, desc.MultiSampleType);
                wr32(base, p + 20, desc.MultiSampleQuality);
                wr32(base, p + 24, tex ? desc.Width : std::max(1u, obj->width >> lvl));
                wr32(base, p + 28, tex ? desc.Height : std::max(1u, obj->height >> lvl));
            }
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 18) {
            uint32_t lvl = arg(ctx, base, 1);
            uint32_t out = arg(ctx, base, 2);
            IDirect3DSurface9* hsurf = nullptr;
            HRESULT hr = tex ? tex->GetSurfaceLevel(lvl, &hsurf) : D3D_OK;
            GuestComObj s{};
            s.kind = ObjKind::Surface;
            s.host = hsurf;
            s.width = std::max(1u, obj->width >> lvl);
            s.height = std::max(1u, obj->height >> lvl);
            s.format = obj->format;
            s.dxt_emulated = obj->dxt_emulated;
            if (out) wr32(base, out, SUCCEEDED(hr) ? getter_guest_obj(base, s) : 0);
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 19) { // LockRect(this, Level, pLockedRect, pRect, Flags)
            uint32_t lvl   = arg(ctx, base, 1);
            uint32_t lr_va = arg(ctx, base, 2);
            uint32_t rc_va = arg(ctx, base, 3);
            uint32_t flags = arg(ctx, base, 4);
            RECT rc{};
            const RECT* prc = read_guest_rect(base, rc_va, rc) ? &rc : nullptr;
            D3DLOCKED_RECT hlr{};
            HRESULT hr = tex ? tex->LockRect(lvl, &hlr, prc, flags) : D3D_OK;
            finish_lock_rect(base, obj, lr_va, obj->width >> lvl, obj->height >> lvl, prc, hlr, hr, flags);
            ret_stdcall(ctx, 5, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 20) { // UnlockRect(this, Level)
            uint32_t lvl = arg(ctx, base, 1);
            HRESULT hr = D3D_OK;
            if (tex) {
                flush_lock_rect(base, obj);
                hr = tex->UnlockRect(lvl);
            }
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
    }

    // CubeTexture (4): 13=GetLevelCount(1), 17=GetLevelDesc(3), 18=GetCubeMapSurface(4), 19=LockRect(6), 20=UnlockRect(3)
    if (obj->kind == ObjKind::CubeTex) {
        auto* ctex = static_cast<IDirect3DCubeTexture9*>(obj->host);
        if (slot == 13) {
            ret_stdcall(ctx, 1, ctex ? ctex->GetLevelCount() : 1);
            return;
        }
        if (slot == 17) {
            uint32_t lvl = arg(ctx, base, 1);
            uint32_t p = arg(ctx, base, 2);
            D3DSURFACE_DESC desc{};
            HRESULT hr = ctex ? ctex->GetLevelDesc(lvl, &desc) : D3D_OK;
            if (p) {
                std::memset(base + p, 0, 32);
                wr32(base, p + 0, (ctex && !obj->dxt_emulated) ? desc.Format : (obj->format ? obj->format : 21));
                wr32(base, p + 4, D3DRTYPE_SURFACE);
                wr32(base, p + 8, desc.Usage);
                wr32(base, p + 12, desc.Pool);
                wr32(base, p + 24, ctex ? desc.Width : std::max(1u, obj->width >> lvl));
                wr32(base, p + 28, ctex ? desc.Height : std::max(1u, obj->height >> lvl));
            }
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 18) {
            uint32_t face = arg(ctx, base, 1);
            uint32_t lvl  = arg(ctx, base, 2);
            uint32_t out  = arg(ctx, base, 3);
            IDirect3DSurface9* hsurf = nullptr;
            HRESULT hr = ctex ? ctex->GetCubeMapSurface(static_cast<D3DCUBEMAP_FACES>(face), lvl, &hsurf) : D3D_OK;
            GuestComObj s{};
            s.kind = ObjKind::Surface; s.host = hsurf;
            s.width = std::max(1u, obj->width >> lvl);
            s.height = std::max(1u, obj->height >> lvl);
            s.format = obj->format;
            s.dxt_emulated = obj->dxt_emulated;
            if (out) wr32(base, out, SUCCEEDED(hr) ? getter_guest_obj(base, s) : 0);
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 19) { // LockRect(this, Face, Level, pLockedRect, pRect, Flags)
            uint32_t face  = arg(ctx, base, 1);
            uint32_t lvl   = arg(ctx, base, 2);
            uint32_t lr_va = arg(ctx, base, 3);
            uint32_t flags = arg(ctx, base, 5);
            RECT rc{};
            const RECT* prc = read_guest_rect(base, arg(ctx, base, 4), rc) ? &rc : nullptr;
            D3DLOCKED_RECT hlr{};
            HRESULT hr = ctex ? ctex->LockRect(static_cast<D3DCUBEMAP_FACES>(face), lvl, &hlr, prc, flags) : D3D_OK;
            finish_lock_rect(base, obj, lr_va, obj->width >> lvl, obj->height >> lvl, prc, hlr, hr, flags);
            ret_stdcall(ctx, 6, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 20) { // UnlockRect(this, Face, Level)
            uint32_t face = arg(ctx, base, 1);
            uint32_t lvl  = arg(ctx, base, 2);
            HRESULT hr = D3D_OK;
            if (ctex) {
                flush_lock_rect(base, obj);
                hr = ctex->UnlockRect(static_cast<D3DCUBEMAP_FACES>(face), lvl);
            }
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
    }

    // Surface (5): 12=GetDesc(2), 13=LockRect(4), 14=UnlockRect(1)
    if (obj->kind == ObjKind::Surface) {
        auto* surf = static_cast<IDirect3DSurface9*>(obj->host);
        if (slot == 12) {
            uint32_t p = arg(ctx, base, 1);
            D3DSURFACE_DESC desc{};
            HRESULT hr = surf ? surf->GetDesc(&desc) : D3D_OK;
            if (p) {
                std::memset(base + p, 0, 32);
                wr32(base, p + 0, (surf && !obj->dxt_emulated) ? desc.Format : (obj->format ? obj->format : 21));
                wr32(base, p + 24, surf ? desc.Width : (obj->width ? obj->width : graphics_config().width));
                wr32(base, p + 28, surf ? desc.Height : (obj->height ? obj->height : graphics_config().height));
            }
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 13) {
            uint32_t lr_va = arg(ctx, base, 1);
            uint32_t flags = arg(ctx, base, 3);
            RECT rc{};
            const RECT* prc = read_guest_rect(base, arg(ctx, base, 2), rc) ? &rc : nullptr;
            D3DLOCKED_RECT hlr{};
            HRESULT hr = surf ? surf->LockRect(&hlr, prc, flags) : D3D_OK;
            finish_lock_rect(base, obj, lr_va, obj->width ? obj->width : 256, obj->height ? obj->height : 256, prc, hlr,
                             hr, flags);
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 14) {
            HRESULT hr = D3D_OK;
            if (surf) {
                flush_lock_rect(base, obj);
                hr = surf->UnlockRect();
            }
            ret_stdcall(ctx, 1, static_cast<uint32_t>(hr));
            return;
        }
    }

    // Query (11): 6=Issue(2), 7=GetData(4)
    if (obj->kind == ObjKind::Query) {
        auto* q = static_cast<IDirect3DQuery9*>(obj->host);
        if (slot == 6) {
            HRESULT hr = q ? q->Issue(arg(ctx, base, 1)) : D3D_OK;
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        if (slot == 7) {
            uint32_t p = arg(ctx, base, 1);
            uint32_t sz = arg(ctx, base, 2);
            HRESULT hr = q ? q->GetData(p ? (base + p) : nullptr, sz, arg(ctx, base, 3)) : D3D_OK;
            if (!q && p && sz) std::memset(base + p, 0, sz);
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        }
    }

    // StateBlock (12): 4=Capture(1), 5=Apply(1)
    if (obj->kind == ObjKind::StateBlock && (slot == 4 || slot == 5)) {
        auto* sb = static_cast<IDirect3DStateBlock9*>(obj->host);
        HRESULT hr = sb ? (slot == 4 ? sb->Capture() : sb->Apply()) : D3D_OK;
        ret_stdcall(ctx, 1, static_cast<uint32_t>(hr));
        return;
    }
    if (slot == 3) { // GetDevice(this, ppDevice), igual em todos
        const uint32_t dev_va = g_guest_device.load();
        if (auto* dev = host_ptr<IDirect3DDevice9>(base, dev_va)) dev->AddRef();
        if (uint32_t out = arg(ctx, base, 1)) wr32(base, out, dev_va);
        ret_stdcall(ctx, 2, dev_va ? D3D_OK : static_cast<uint32_t>(D3DERR_INVALIDCALL));
        return;
    }
    const bool is_tex = obj->kind == ObjKind::Texture || obj->kind == ObjKind::CubeTex;
    if (is_tex && obj->host) {
        auto* bt = static_cast<IDirect3DBaseTexture9*>(obj->host);
        switch (slot) {
            case 11: ret_stdcall(ctx, 2, bt->SetLOD(arg(ctx, base, 1))); return;
            case 12: ret_stdcall(ctx, 1, bt->GetLOD()); return;
            case 14: ret_stdcall(ctx, 2, static_cast<uint32_t>(
                         bt->SetAutoGenFilterType(static_cast<D3DTEXTUREFILTERTYPE>(arg(ctx, base, 1))))); return;
            case 15: ret_stdcall(ctx, 1, static_cast<uint32_t>(bt->GetAutoGenFilterType())); return;
            case 16: bt->GenerateMipSubLevels(); ret_stdcall(ctx, 1, 0); return;
            case 21: { // AddDirtyRect: a textura inteira conta como mudada
                const bool cube = obj->kind == ObjKind::CubeTex;
                HRESULT hr = cube ? static_cast<IDirect3DCubeTexture9*>(bt)->AddDirtyRect(
                                        static_cast<D3DCUBEMAP_FACES>(arg(ctx, base, 1)), nullptr)
                                  : static_cast<IDirect3DTexture9*>(bt)->AddDirtyRect(nullptr);
                ret_stdcall(ctx, cube ? 3 : 2, static_cast<uint32_t>(hr));
                return;
            }
            default: break;
        }
    }
    if (slot == 10 && obj->kind != ObjKind::Query) { // GetType(this)
        uint32_t t = D3DRTYPE_SURFACE;
        if (obj->kind == ObjKind::Texture) t = D3DRTYPE_TEXTURE;
        else if (obj->kind == ObjKind::CubeTex) t = D3DRTYPE_CUBETEXTURE;
        else if (obj->kind == ObjKind::VB) t = D3DRTYPE_VERTEXBUFFER;
        else if (obj->kind == ObjKind::IB) t = D3DRTYPE_INDEXBUFFER;
        ret_stdcall(ctx, 1, t);
        return;
    }

    // Sem tratamento: avisa uma vez e desempilha o numero certo de argumentos. Um stdcall que desempilha so o `this`
    // desalinha a pilha do jogo.
    const uint32_t nargs = res_arg_count(obj->kind, slot);
    static std::atomic<uint64_t> s_seen[16]{};
    const uint64_t bit = 1ull << (slot & 63u);
    if (!(s_seen[static_cast<uint32_t>(obj->kind) & 15u].fetch_or(bit) & bit)) {
        std::fprintf(stderr, "[DS1-D3D9] metodo nao tratado: recurso tipo %u, slot %u, %u argumentos\n",
                     static_cast<uint32_t>(obj->kind), slot, nargs);
    }
    ret_stdcall(ctx, nargs, D3D_OK);
}

// ============================================================================
// IDirect3DDevice9 (119 metodos stdcall -> DXVK 2.7.1 Native real!)
// ============================================================================
static const uint8_t kDevArgCount[120] = {
    3,1,1,1,1,1,2,2,3,2,
    4,4,2,3,3,1,2,5,5,3,
    2,4,3,9,10,8,7,7,9,9,
    5,3,3,3,6,4,7,3,3,2,
    2,1,1,7,3,3,3,2,2,2,
    2,3,3,3,3,3,3,3,3,3,
    1,2,2,2,3,3,4,4,4,4,
    2,3,3,2,2,2,2,2,1,2,
    1,4,7,5,9,7,3,2,2,2,
    2,3,2,2,4,4,4,4,4,4,
    5,5,3,3,2,2,3,2,2,4,
    4,4,4,4,4,4,4,2,3,1,
};

void d3d9_dev_dispatch(X86Context& ctx, uint8_t* base, uint32_t slot) {
    uint32_t nargs = (slot < 120) ? kDevArgCount[slot] : 1;
    uint32_t self = arg(ctx, base, 0);
    auto* dev = host_ptr<IDirect3DDevice9>(base, self);
    HRESULT hr = D3D_OK;

    switch (slot) {
        case 1: ret_stdcall(ctx, 1, dev ? dev->AddRef() : 2); return;
        case 2: {
            uint32_t rc = dev ? dev->Release() : 1;
            if (rc == 0 && self) { wr32(base, self + 4u, 0); wr64(base, self + 8u, 0); }
            ret_stdcall(ctx, 1, rc);
            return;
        }
        case 3: ret_stdcall(ctx, 1, dev ? static_cast<uint32_t>(dev->TestCooperativeLevel()) : D3D_OK); return;
        case 4: ret_stdcall(ctx, 1, dev ? dev->GetAvailableTextureMem() : (512u << 20)); return;
        case 7: { // GetDeviceCaps(this, pCaps)
            uint32_t p = arg(ctx, base, 1);
            D3DCAPS9 caps{};
            if (dev) hr = dev->GetDeviceCaps(&caps);
            if (p) {
                if (dev && SUCCEEDED(hr)) {
                    std::memcpy(base + p, &caps, sizeof(D3DCAPS9));
                } else {
                    std::memset(base + p, 0, sizeof(D3DCAPS9));
                    wr32(base, p + 0, 1);
                    wr32(base, p + 68, 4096);
                    wr32(base, p + 72, 4096);
                    wr32(base, p + 128, 16);
                    wr32(base, p + 200, 0xFFFE0300u);
                    wr32(base, p + 204, 256);
                    wr32(base, p + 208, 0xFFFF0300u);
                    wr32(base, p + 252, 4);
                }
            }
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        case 16: { // Reset
            begin_window_use(dev);
            D3DPRESENT_PARAMETERS pp = convert_pp(base, arg(ctx, base, 1));
            D3DLOGI("Device::Reset(%ux%u)", pp.BackBufferWidth, pp.BackBufferHeight);
            if (dev) hr = dev->Reset(&pp);
            end_window_use();
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        case 17: { // Present
            static double s_present_ms = 0.0, s_work_ms = 0.0;
            static auto s_last_frame_end = std::chrono::steady_clock::now();
            static auto s_next_deadline = std::chrono::steady_clock::now();
            auto p_t0 = std::chrono::steady_clock::now();
            s_work_ms += std::chrono::duration<double, std::milli>(p_t0 - s_last_frame_end).count();
            begin_window_use(dev);
            // A janela muda a cada volta do segundo plano. Sem passar a atual, o DXVK insiste na que o CreateDevice viu.
            if (dev) hr = dev->Present(nullptr, nullptr, g_dxvk_get_hwnd ? g_dxvk_get_hwnd() : nullptr, nullptr);
            end_window_use();
            auto p_t1 = std::chrono::steady_clock::now();
            s_present_ms += std::chrono::duration<double, std::milli>(p_t1 - p_t0).count();

            const auto& gcfg = graphics_config();
            if (gcfg.unlock_fps && gcfg.fps_cap > 0) {
                auto period = std::chrono::duration_cast<std::chrono::steady_clock::duration>(
                    std::chrono::duration<double>(1.0 / static_cast<double>(gcfg.fps_cap)));
                auto now_p = std::chrono::steady_clock::now();
                if (s_next_deadline > now_p && (s_next_deadline - now_p) <= period * 2) {
                    std::this_thread::sleep_until(s_next_deadline);
                }
                auto after_p = std::chrono::steady_clock::now();
                s_next_deadline = (after_p - s_next_deadline > period * 2)
                                      ? (after_p + period)
                                      : (s_next_deadline + period);
            }
            s_last_frame_end = std::chrono::steady_clock::now();

            uint64_t f = ++g_present_count;
            ++g_fps_frames;
            auto now = s_last_frame_end;
            double dt = std::chrono::duration<double>(now - g_fps_t0).count();
            if (f == 1 || dt >= 1.0) {
                double fps = dt > 0.001 ? (g_fps_frames / dt) : 0.0;
                uint32_t dc = g_draw_calls.exchange(0);
                uint32_t cl = g_clears.exchange(0);
                // Uma linha por segundo, sempre ligada (benchmark e pc/tools/rgcube_iter.sh dependem dela).
                const double inv = g_fps_frames ? 1.0 / g_fps_frames : 0.0;
                std::fprintf(stderr,
                             "[DS1-PERF] frame=%llu fps=%.1f present=%.2fms cpu(work)=%.2fms draws=%u clears=%u "
                             "tex=%u vs=%u ps=%u objs=%zu hr=0x%08X\n",
                             static_cast<unsigned long long>(f), fps, s_present_ms * inv, s_work_ms * inv, dc, cl,
                             g_tex_created.load(), g_vs_created.load(), g_ps_created.load(), guest_obj_count(),
                             static_cast<uint32_t>(hr));
                s_present_ms = 0.0; s_work_ms = 0.0;
                g_fps_t0 = now;
                g_fps_frames = 0;
            }
            ret_stdcall(ctx, 5, static_cast<uint32_t>(hr));
            return;
        }
        case 18: { // GetBackBuffer(this, swapchain, idx, type, ppSurf)
            uint32_t out = arg(ctx, base, 4);
            IDirect3DSurface9* hsurf = nullptr;
            if (dev) hr = dev->GetBackBuffer(arg(ctx, base, 1), arg(ctx, base, 2), static_cast<D3DBACKBUFFER_TYPE>(arg(ctx, base, 3)), &hsurf);
            GuestComObj s{}; s.kind = ObjKind::Surface; s.host = hsurf;
            s.width = graphics_config().width; s.height = graphics_config().height; s.format = D3DFMT_X8R8G8B8;
            if (out) wr32(base, out, SUCCEEDED(hr) ? getter_guest_obj(base, s) : 0);
            ret_stdcall(ctx, 5, static_cast<uint32_t>(hr));
            return;
        }
        case 23: { // CreateTexture
            uint32_t w = arg(ctx, base, 1), h = arg(ctx, base, 2), lv = arg(ctx, base, 3);
            uint32_t usage = arg(ctx, base, 4), fmt = arg(ctx, base, 5), pool = arg(ctx, base, 6);
            uint32_t out = arg(ctx, base, 7);
            bool emu_dxt = (!g_gpu_has_bcn && is_dxt(fmt));
            D3DFORMAT host_fmt = emu_dxt ? D3DFMT_A8R8G8B8 : static_cast<D3DFORMAT>(fmt);
            IDirect3DTexture9* htex = nullptr;
            if (dev) hr = dev->CreateTexture(w, h, lv, usage, host_fmt, static_cast<D3DPOOL>(pool), &htex, nullptr);
            if (usage & (D3DUSAGE_RENDERTARGET | D3DUSAGE_DEPTHSTENCIL)) {
                DS1_DLOG("[DS1-RT-TEX] CreateTexture(%ux%u lv=%u fmt=0x%X usage=0x%X pool=%u) -> hr=0x%08X\n",
                             w, h, lv, fmt, usage, pool, static_cast<uint32_t>(hr));
            }
            if (FAILED(hr) && dev) {
                D3DLOGE("CreateTexture(%ux%u lv=%u fmt=0x%X usage=0x%X pool=%u) FAILED hr=0x%08X -> fallback A8R8G8B8", w, h, lv, fmt, usage, pool, static_cast<uint32_t>(hr));
                emu_dxt = is_dxt(fmt);
                D3DPOOL fb_pool = (usage & (D3DUSAGE_RENDERTARGET | D3DUSAGE_DYNAMIC | D3DUSAGE_DEPTHSTENCIL)) ? D3DPOOL_DEFAULT : D3DPOOL_MANAGED;
                hr = dev->CreateTexture(w, h, lv, usage, D3DFMT_A8R8G8B8, fb_pool, &htex, nullptr);
                if (FAILED(hr)) {
                    hr = dev->CreateTexture(w, h, lv, 0, D3DFMT_A8R8G8B8, D3DPOOL_MANAGED, &htex, nullptr);
                }
            }
            if (SUCCEEDED(hr)) g_tex_created.fetch_add(1);
            GuestComObj t{}; t.kind = ObjKind::Texture; t.host = htex; t.width = w; t.height = h; t.format = fmt; t.dxt_emulated = emu_dxt;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, t) : 0);
            ret_stdcall(ctx, 9, static_cast<uint32_t>(hr));
            return;
        }
        case 25: { // CreateCubeTexture
            uint32_t edge = arg(ctx, base, 1), lv = arg(ctx, base, 2), usage = arg(ctx, base, 3);
            uint32_t fmt = arg(ctx, base, 4), pool = arg(ctx, base, 5), out = arg(ctx, base, 6);
            IDirect3DCubeTexture9* htex = nullptr;
            bool emu_dxt = (!g_gpu_has_bcn && is_dxt(fmt));
            D3DFORMAT host_fmt = emu_dxt ? D3DFMT_A8R8G8B8 : static_cast<D3DFORMAT>(fmt);
            if (dev) hr = dev->CreateCubeTexture(edge, lv, usage, host_fmt, static_cast<D3DPOOL>(pool), &htex, nullptr);
            if (FAILED(hr) && dev) {
                D3DLOGE("CreateCubeTexture(%u fmt=0x%X usage=0x%X pool=%u) FAILED hr=0x%08X -> fallback A8R8G8B8", edge, fmt, usage, pool, static_cast<uint32_t>(hr));
                emu_dxt = is_dxt(fmt);
                hr = dev->CreateCubeTexture(edge, lv, usage, D3DFMT_A8R8G8B8, static_cast<D3DPOOL>(pool), &htex, nullptr);
            }
            GuestComObj t{}; t.kind = ObjKind::CubeTex; t.host = htex; t.width = edge; t.height = edge; t.format = fmt; t.dxt_emulated = emu_dxt;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, t) : 0);
            ret_stdcall(ctx, 8, static_cast<uint32_t>(hr));
            return;
        }
        case 26: { // CreateVertexBuffer
            uint32_t len = arg(ctx, base, 1), usage = arg(ctx, base, 2), fvf = arg(ctx, base, 3), pool = arg(ctx, base, 4), out = arg(ctx, base, 5);
            IDirect3DVertexBuffer9* hvb = nullptr;
            if (dev) hr = dev->CreateVertexBuffer(len, usage, fvf, static_cast<D3DPOOL>(pool), &hvb, nullptr);
            GuestComObj vb{}; vb.kind = ObjKind::VB; vb.host = hvb; vb.size_bytes = len;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, vb) : 0);
            ret_stdcall(ctx, 7, static_cast<uint32_t>(hr));
            return;
        }
        case 27: { // CreateIndexBuffer
            uint32_t len = arg(ctx, base, 1), usage = arg(ctx, base, 2), fmt = arg(ctx, base, 3), pool = arg(ctx, base, 4), out = arg(ctx, base, 5);
            IDirect3DIndexBuffer9* hib = nullptr;
            if (dev) hr = dev->CreateIndexBuffer(len, usage, static_cast<D3DFORMAT>(fmt), static_cast<D3DPOOL>(pool), &hib, nullptr);
            GuestComObj ib{}; ib.kind = ObjKind::IB; ib.host = hib; ib.size_bytes = len; ib.format = fmt;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, ib) : 0);
            ret_stdcall(ctx, 7, static_cast<uint32_t>(hr));
            return;
        }
        case 28: { // CreateRenderTarget (forca D3DMULTISAMPLE_NONE na Mali para evitar erro Samples=2)
            uint32_t w = arg(ctx, base, 1), h = arg(ctx, base, 2), fmt = arg(ctx, base, 3);
            uint32_t lockable = arg(ctx, base, 6), out = arg(ctx, base, 7);
            IDirect3DSurface9* hsurf = nullptr;
            if (dev) hr = dev->CreateRenderTarget(w, h, static_cast<D3DFORMAT>(fmt), D3DMULTISAMPLE_NONE, 0, lockable != 0, &hsurf, nullptr);
            if (FAILED(hr)) D3DLOGE("CreateRenderTarget(%ux%u fmt=0x%X) FAILED hr=0x%08X", w, h, fmt, static_cast<uint32_t>(hr));
            GuestComObj s{}; s.kind = ObjKind::Surface; s.host = hsurf; s.width = w; s.height = h; s.format = fmt;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, s) : 0);
            ret_stdcall(ctx, 9, static_cast<uint32_t>(hr));
            return;
        }
        case 29: { // CreateDepthStencilSurface (forca D3DMULTISAMPLE_NONE na Mali e >= BackBuffer size para DXVK nao dropar 3D)
            uint32_t w = arg(ctx, base, 1), h = arg(ctx, base, 2), fmt = arg(ctx, base, 3);
            uint32_t disc = arg(ctx, base, 6), out = arg(ctx, base, 7);
            uint32_t hw = std::max(w, static_cast<uint32_t>(graphics_config().width));
            uint32_t hh = std::max(h, static_cast<uint32_t>(graphics_config().height));
            IDirect3DSurface9* hsurf = nullptr;
            if (dev) hr = dev->CreateDepthStencilSurface(hw, hh, static_cast<D3DFORMAT>(fmt), D3DMULTISAMPLE_NONE, 0, disc != 0, &hsurf, nullptr);
            if (FAILED(hr)) D3DLOGE("CreateDepthStencilSurface(%ux%u->%ux%u fmt=0x%X) FAILED hr=0x%08X", w, h, hw, hh, fmt, static_cast<uint32_t>(hr));
            GuestComObj s{}; s.kind = ObjKind::Surface; s.host = hsurf; s.width = hw; s.height = hh; s.format = fmt;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, s) : 0);
            ret_stdcall(ctx, 9, static_cast<uint32_t>(hr));
            return;
        }
        case 21: { // SetGammaRamp(this, swapchain, flags, ramp): o ajuste de brilho do jogo (P7)
            D3DGAMMARAMP ramp{};
            const uint32_t src = arg(ctx, base, 3);
            if (dev && src) {
                std::memcpy(&ramp, base + src, sizeof(ramp));
                static std::atomic<uint32_t> s_ramps{0};
                if (++s_ramps <= 4) {
                    std::fprintf(stderr, "[DS1-D3D9] SetGammaRamp: r[64]=%u r[128]=%u r[192]=%u r[255]=%u\n", ramp.red[64],
                                 ramp.red[128], ramp.red[192], ramp.red[255]);
                }
                dev->SetGammaRamp(arg(ctx, base, 1), arg(ctx, base, 2), &ramp);
            }
            ret_stdcall(ctx, 4, 0);
            return;
        }
        case 24: // CreateVolumeTexture: sem suporte; falhar e melhor que devolver sucesso sem textura
            D3DLOGE("CreateVolumeTexture nao tem suporte");
            if (uint32_t out = arg(ctx, base, 8)) wr32(base, out, 0);
            ret_stdcall(ctx, 10, static_cast<uint32_t>(D3DERR_NOTAVAILABLE));
            return;
        case 30: { // UpdateSurface(this, src, srcRect, dst, dstPoint)
            const uint32_t rc = arg(ctx, base, 2), pt = arg(ctx, base, 4);
            if (dev) hr = dev->UpdateSurface(
                host_ptr<IDirect3DSurface9>(base, arg(ctx, base, 1)), rc ? reinterpret_cast<const RECT*>(base + rc) : nullptr,
                host_ptr<IDirect3DSurface9>(base, arg(ctx, base, 3)), pt ? reinterpret_cast<const POINT*>(base + pt) : nullptr);
            ret_stdcall(ctx, 5, static_cast<uint32_t>(hr));
            return;
        }
        case 31: // UpdateTexture(this, src, dst)
            if (dev) hr = dev->UpdateTexture(host_ptr<IDirect3DBaseTexture9>(base, arg(ctx, base, 1)),
                                             host_ptr<IDirect3DBaseTexture9>(base, arg(ctx, base, 2)));
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        case 32: // GetRenderTargetData(this, rt, dst)
            if (dev) hr = dev->GetRenderTargetData(host_ptr<IDirect3DSurface9>(base, arg(ctx, base, 1)),
                                                   host_ptr<IDirect3DSurface9>(base, arg(ctx, base, 2)));
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        case 59: case 61: { // CreateStateBlock(this, type, ppSB) / EndStateBlock(this, ppSB)
            const uint32_t out = arg(ctx, base, slot == 59 ? 2 : 1);
            IDirect3DStateBlock9* sb = nullptr;
            if (dev) hr = slot == 59 ? dev->CreateStateBlock(static_cast<D3DSTATEBLOCKTYPE>(arg(ctx, base, 1)), &sb)
                                     : dev->EndStateBlock(&sb);
            GuestComObj b{}; b.kind = ObjKind::StateBlock; b.host = sb;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, b) : 0);
            ret_stdcall(ctx, slot == 59 ? 3 : 2, static_cast<uint32_t>(hr));
            return;
        }
        case 60: // BeginStateBlock
            if (dev) hr = dev->BeginStateBlock();
            ret_stdcall(ctx, 1, static_cast<uint32_t>(hr));
            return;
        case 34: { // StretchRect
            auto* ssrc = host_ptr<IDirect3DSurface9>(base, arg(ctx, base, 1));
            auto* sdst = host_ptr<IDirect3DSurface9>(base, arg(ctx, base, 3));
            if (dev) hr = dev->StretchRect(
                ssrc,
                arg(ctx, base, 2) ? reinterpret_cast<const RECT*>(base + arg(ctx, base, 2)) : nullptr,
                sdst,
                arg(ctx, base, 4) ? reinterpret_cast<const RECT*>(base + arg(ctx, base, 4)) : nullptr,
                static_cast<D3DTEXTUREFILTERTYPE>(arg(ctx, base, 5)));
            ret_stdcall(ctx, 6, static_cast<uint32_t>(hr));
            return;
        }
        case 35: { // ColorFill
            if (dev) hr = dev->ColorFill(
                host_ptr<IDirect3DSurface9>(base, arg(ctx, base, 1)),
                arg(ctx, base, 2) ? reinterpret_cast<const RECT*>(base + arg(ctx, base, 2)) : nullptr,
                arg(ctx, base, 3));
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        }
        case 36: { // CreateOffscreenPlainSurface
            uint32_t w = arg(ctx, base, 1), h = arg(ctx, base, 2), fmt = arg(ctx, base, 3), pool = arg(ctx, base, 4), out = arg(ctx, base, 5);
            IDirect3DSurface9* hsurf = nullptr;
            if (dev) hr = dev->CreateOffscreenPlainSurface(w, h, static_cast<D3DFORMAT>(fmt), static_cast<D3DPOOL>(pool), &hsurf, nullptr);
            GuestComObj s{}; s.kind = ObjKind::Surface; s.host = hsurf; s.width = w; s.height = h; s.format = fmt;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, s) : 0);
            ret_stdcall(ctx, 7, static_cast<uint32_t>(hr));
            return;
        }
        case 37: // SetRenderTarget
            if (dev) hr = dev->SetRenderTarget(arg(ctx, base, 1), host_ptr<IDirect3DSurface9>(base, arg(ctx, base, 2)));
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        case 38: { // GetRenderTarget
            uint32_t out = arg(ctx, base, 2);
            IDirect3DSurface9* hsurf = nullptr;
            if (dev) hr = dev->GetRenderTarget(arg(ctx, base, 1), &hsurf);
            GuestComObj s{}; s.kind = ObjKind::Surface; s.host = hsurf;
            s.width = graphics_config().width; s.height = graphics_config().height;
            if (out) wr32(base, out, SUCCEEDED(hr) ? getter_guest_obj(base, s) : 0);
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
        case 39: // SetDepthStencilSurface
            if (dev) hr = dev->SetDepthStencilSurface(host_ptr<IDirect3DSurface9>(base, arg(ctx, base, 1)));
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 40: { // GetDepthStencilSurface
            uint32_t out = arg(ctx, base, 1);
            IDirect3DSurface9* hsurf = nullptr;
            if (dev) hr = dev->GetDepthStencilSurface(&hsurf);
            GuestComObj s{}; s.kind = ObjKind::Surface; s.host = hsurf;
            s.width = graphics_config().width; s.height = graphics_config().height;
            if (out) wr32(base, out, SUCCEEDED(hr) ? getter_guest_obj(base, s) : 0);
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        case 41: if (dev) hr = dev->BeginScene(); ret_stdcall(ctx, 1, static_cast<uint32_t>(hr)); return;
        case 42: if (dev) hr = dev->EndScene();   ret_stdcall(ctx, 1, static_cast<uint32_t>(hr)); return;
        case 43: { // Clear
            g_clears.fetch_add(1);
            uint32_t clr_col = arg(ctx, base, 4);
            if (dev) hr = dev->Clear(
                arg(ctx, base, 1),
                arg(ctx, base, 2) ? reinterpret_cast<const D3DRECT*>(base + arg(ctx, base, 2)) : nullptr,
                arg(ctx, base, 3), clr_col, as_float(arg(ctx, base, 5)), arg(ctx, base, 6));
            ret_stdcall(ctx, 7, static_cast<uint32_t>(hr));
            return;
        }
        case 47: // SetViewport
            if (dev && arg(ctx, base, 1)) {
                auto* vp = reinterpret_cast<const D3DVIEWPORT9*>(base + arg(ctx, base, 1));
                hr = dev->SetViewport(vp);
            }
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 48: // GetViewport
            if (dev && arg(ctx, base, 1)) hr = dev->GetViewport(reinterpret_cast<D3DVIEWPORT9*>(base + arg(ctx, base, 1)));
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 55: // SetClipPlane
            if (dev && arg(ctx, base, 2)) hr = dev->SetClipPlane(arg(ctx, base, 1), reinterpret_cast<const float*>(base + arg(ctx, base, 2)));
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        case 57: // SetRenderState
            if (dev) hr = dev->SetRenderState(static_cast<D3DRENDERSTATETYPE>(arg(ctx, base, 1)), arg(ctx, base, 2));
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        case 58: // GetRenderState
            if (dev && arg(ctx, base, 2)) {
                DWORD v = 0;
                hr = dev->GetRenderState(static_cast<D3DRENDERSTATETYPE>(arg(ctx, base, 1)), &v);
                wr32(base, arg(ctx, base, 2), v);
            }
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        case 64: { // GetTexture
            uint32_t out = arg(ctx, base, 2);
            IDirect3DBaseTexture9* htex = nullptr;
            if (dev) hr = dev->GetTexture(arg(ctx, base, 1), &htex);
            if (out) wr32(base, out, (SUCCEEDED(hr) && htex) ? wrap_host_obj(base, htex, ObjKind::Texture) : 0);
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
        case 65: // SetTexture
            if (dev) hr = dev->SetTexture(arg(ctx, base, 1), host_ptr<IDirect3DBaseTexture9>(base, arg(ctx, base, 2)));
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        case 66: { // GetTextureStageState
            uint32_t out = arg(ctx, base, 3);
            DWORD v = 0;
            if (dev) hr = dev->GetTextureStageState(arg(ctx, base, 1), static_cast<D3DTEXTURESTAGESTATETYPE>(arg(ctx, base, 2)), &v);
            if (out) wr32(base, out, v);
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        }
        case 67: // SetTextureStageState
            if (dev) hr = dev->SetTextureStageState(arg(ctx, base, 1), static_cast<D3DTEXTURESTAGESTATETYPE>(arg(ctx, base, 2)), arg(ctx, base, 3));
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        case 68: { // GetSamplerState
            uint32_t out = arg(ctx, base, 3);
            DWORD v = 0;
            if (dev) hr = dev->GetSamplerState(arg(ctx, base, 1), static_cast<D3DSAMPLERSTATETYPE>(arg(ctx, base, 2)), &v);
            if (out) wr32(base, out, v);
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        }
        case 69: // SetSamplerState
            if (dev) hr = dev->SetSamplerState(arg(ctx, base, 1), static_cast<D3DSAMPLERSTATETYPE>(arg(ctx, base, 2)), arg(ctx, base, 3));
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        case 75: // SetScissorRect
            if (dev && arg(ctx, base, 1)) hr = dev->SetScissorRect(reinterpret_cast<const RECT*>(base + arg(ctx, base, 1)));
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 76: // GetScissorRect
            if (dev && arg(ctx, base, 1)) hr = dev->GetScissorRect(reinterpret_cast<RECT*>(base + arg(ctx, base, 1)));
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 81: // DrawPrimitive
            g_draw_calls.fetch_add(1);
            if (dev) hr = dev->DrawPrimitive(static_cast<D3DPRIMITIVETYPE>(arg(ctx, base, 1)), arg(ctx, base, 2), arg(ctx, base, 3));
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        case 82: // DrawIndexedPrimitive
            g_draw_calls.fetch_add(1);
            if (dev) hr = dev->DrawIndexedPrimitive(
                static_cast<D3DPRIMITIVETYPE>(arg(ctx, base, 1)),
                static_cast<INT>(arg(ctx, base, 2)),
                arg(ctx, base, 3), arg(ctx, base, 4), arg(ctx, base, 5), arg(ctx, base, 6));
            ret_stdcall(ctx, 7, static_cast<uint32_t>(hr));
            return;
        case 83: // DrawPrimitiveUP
            g_draw_calls.fetch_add(1);
            if (dev) hr = dev->DrawPrimitiveUP(
                static_cast<D3DPRIMITIVETYPE>(arg(ctx, base, 1)), arg(ctx, base, 2),
                base + arg(ctx, base, 3), arg(ctx, base, 4));
            ret_stdcall(ctx, 5, static_cast<uint32_t>(hr));
            return;
        case 84: // DrawIndexedPrimitiveUP
            g_draw_calls.fetch_add(1);
            if (dev) hr = dev->DrawIndexedPrimitiveUP(
                static_cast<D3DPRIMITIVETYPE>(arg(ctx, base, 1)),
                arg(ctx, base, 2), arg(ctx, base, 3), arg(ctx, base, 4),
                base + arg(ctx, base, 5), static_cast<D3DFORMAT>(arg(ctx, base, 6)),
                base + arg(ctx, base, 7), arg(ctx, base, 8));
            ret_stdcall(ctx, 9, static_cast<uint32_t>(hr));
            return;
        case 86: { // CreateVertexDeclaration
            uint32_t elems = arg(ctx, base, 1), out = arg(ctx, base, 2);
            IDirect3DVertexDeclaration9* hd = nullptr;
            if (dev && elems) hr = dev->CreateVertexDeclaration(reinterpret_cast<const D3DVERTEXELEMENT9*>(base + elems), &hd);
            GuestComObj d{}; d.kind = ObjKind::VDecl; d.host = hd;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, d) : 0);
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
        case 87: // SetVertexDeclaration
            if (dev) hr = dev->SetVertexDeclaration(host_ptr<IDirect3DVertexDeclaration9>(base, arg(ctx, base, 1)));
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 88: { // GetVertexDeclaration
            uint32_t out = arg(ctx, base, 1);
            IDirect3DVertexDeclaration9* hd = nullptr;
            if (dev) hr = dev->GetVertexDeclaration(&hd);
            if (out) wr32(base, out, (SUCCEEDED(hr) && hd) ? wrap_host_obj(base, hd, ObjKind::VDecl) : 0);
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        case 89: // SetFVF
            if (dev) hr = dev->SetFVF(arg(ctx, base, 1));
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 90: { // GetFVF
            uint32_t out = arg(ctx, base, 1);
            DWORD fvf = 0;
            if (dev) hr = dev->GetFVF(&fvf);
            if (out) wr32(base, out, fvf);
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        case 91: { // CreateVertexShader
            uint32_t fn_va = arg(ctx, base, 1), out = arg(ctx, base, 2);
            IDirect3DVertexShader9* hvs = nullptr;
            if (dev && fn_va) hr = dev->CreateVertexShader(reinterpret_cast<const DWORD*>(base + fn_va), &hvs);
            if (SUCCEEDED(hr)) g_vs_created.fetch_add(1);
            if (FAILED(hr)) D3DLOGE("CreateVertexShader(0x%08X) FAILED hr=0x%08X", fn_va, static_cast<uint32_t>(hr));
            GuestComObj vs{}; vs.kind = ObjKind::VS; vs.host = hvs;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, vs) : 0);
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
        case 92: // SetVertexShader
            if (dev) hr = dev->SetVertexShader(host_ptr<IDirect3DVertexShader9>(base, arg(ctx, base, 1)));
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 93: { // GetVertexShader
            uint32_t out = arg(ctx, base, 1);
            IDirect3DVertexShader9* hvs = nullptr;
            if (dev) hr = dev->GetVertexShader(&hvs);
            if (out) wr32(base, out, (SUCCEEDED(hr) && hvs) ? wrap_host_obj(base, hvs, ObjKind::VS) : 0);
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        case 94: // SetVertexShaderConstantF
            if (dev && arg(ctx, base, 2)) {
                const float* fp = reinterpret_cast<const float*>(base + arg(ctx, base, 2));
                uint32_t reg = arg(ctx, base, 1), cnt = arg(ctx, base, 3);
                hr = dev->SetVertexShaderConstantF(reg, fp, cnt);
            }
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        case 96: // SetVertexShaderConstantI
            if (dev && arg(ctx, base, 2)) hr = dev->SetVertexShaderConstantI(arg(ctx, base, 1), reinterpret_cast<const int*>(base + arg(ctx, base, 2)), arg(ctx, base, 3));
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        case 98: // SetVertexShaderConstantB
            if (dev && arg(ctx, base, 2)) hr = dev->SetVertexShaderConstantB(arg(ctx, base, 1), reinterpret_cast<const BOOL*>(base + arg(ctx, base, 2)), arg(ctx, base, 3));
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        case 100: // SetStreamSource
            if (dev) hr = dev->SetStreamSource(arg(ctx, base, 1), host_ptr<IDirect3DVertexBuffer9>(base, arg(ctx, base, 2)), arg(ctx, base, 3), arg(ctx, base, 4));
            ret_stdcall(ctx, 5, static_cast<uint32_t>(hr));
            return;
        case 101: { // GetStreamSource
            uint32_t out_vb = arg(ctx, base, 2), out_off = arg(ctx, base, 3), out_str = arg(ctx, base, 4);
            IDirect3DVertexBuffer9* hvb = nullptr;
            UINT off = 0, str = 0;
            if (dev) hr = dev->GetStreamSource(arg(ctx, base, 1), &hvb, &off, &str);
            if (out_vb) wr32(base, out_vb, (SUCCEEDED(hr) && hvb) ? wrap_host_obj(base, hvb, ObjKind::VB) : 0);
            if (out_off) wr32(base, out_off, off);
            if (out_str) wr32(base, out_str, str);
            ret_stdcall(ctx, 5, static_cast<uint32_t>(hr));
            return;
        }
        case 102: // SetStreamSourceFreq
            if (dev) hr = dev->SetStreamSourceFreq(arg(ctx, base, 1), arg(ctx, base, 2));
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        case 104: // SetIndices
            if (dev) hr = dev->SetIndices(host_ptr<IDirect3DIndexBuffer9>(base, arg(ctx, base, 1)));
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 105: { // GetIndices
            uint32_t out = arg(ctx, base, 1);
            IDirect3DIndexBuffer9* hib = nullptr;
            if (dev) hr = dev->GetIndices(&hib);
            if (out) wr32(base, out, (SUCCEEDED(hr) && hib) ? wrap_host_obj(base, hib, ObjKind::IB) : 0);
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        case 106: { // CreatePixelShader
            uint32_t fn_va = arg(ctx, base, 1), out = arg(ctx, base, 2);
            IDirect3DPixelShader9* hps = nullptr;
            if (dev && fn_va) hr = dev->CreatePixelShader(reinterpret_cast<const DWORD*>(base + fn_va), &hps);
            if (SUCCEEDED(hr)) g_ps_created.fetch_add(1);
            if (FAILED(hr)) D3DLOGE("CreatePixelShader(0x%08X) FAILED hr=0x%08X", fn_va, static_cast<uint32_t>(hr));
            GuestComObj ps{}; ps.kind = ObjKind::PS; ps.host = hps;
            if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, ps) : 0);
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
        case 107: // SetPixelShader
            if (dev) hr = dev->SetPixelShader(host_ptr<IDirect3DPixelShader9>(base, arg(ctx, base, 1)));
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        case 108: { // GetPixelShader
            uint32_t out = arg(ctx, base, 1);
            IDirect3DPixelShader9* hps = nullptr;
            if (dev) hr = dev->GetPixelShader(&hps);
            if (out) wr32(base, out, (SUCCEEDED(hr) && hps) ? wrap_host_obj(base, hps, ObjKind::PS) : 0);
            ret_stdcall(ctx, 2, static_cast<uint32_t>(hr));
            return;
        }
        case 109: // SetPixelShaderConstantF
            if (dev && arg(ctx, base, 2)) {
                const float* fp = reinterpret_cast<const float*>(base + arg(ctx, base, 2));
                uint32_t reg = arg(ctx, base, 1), cnt = arg(ctx, base, 3);
                hr = dev->SetPixelShaderConstantF(reg, fp, cnt);
            }
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        case 111: // SetPixelShaderConstantI
            if (dev && arg(ctx, base, 2)) hr = dev->SetPixelShaderConstantI(arg(ctx, base, 1), reinterpret_cast<const int*>(base + arg(ctx, base, 2)), arg(ctx, base, 3));
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        case 113: // SetPixelShaderConstantB
            if (dev && arg(ctx, base, 2)) hr = dev->SetPixelShaderConstantB(arg(ctx, base, 1), reinterpret_cast<const BOOL*>(base + arg(ctx, base, 2)), arg(ctx, base, 3));
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        case 118: { // CreateQuery
            uint32_t out = arg(ctx, base, 2);
            IDirect3DQuery9* hq = nullptr;
            if (dev) hr = dev->CreateQuery(static_cast<D3DQUERYTYPE>(arg(ctx, base, 1)), out ? &hq : nullptr);
            if (out) {
                GuestComObj q{}; q.kind = ObjKind::Query; q.host = hq;
                wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, q) : 0);
            }
            ret_stdcall(ctx, 3, static_cast<uint32_t>(hr));
            return;
        }
        default: {
            static std::atomic<uint64_t> s_seen[2]{};
            const uint64_t bit = 1ULL << (slot & 63u);
            if (!(s_seen[(slot >> 6) & 1u].fetch_or(bit) & bit)) {
                std::fprintf(stderr, "[DS1-D3D9] metodo nao tratado: device, slot %u, %u argumentos\n", slot, nargs);
            }
            ret_stdcall(ctx, nargs, D3D_OK);
            return;
        }
    }
}

// ============================================================================
// IDirect3D9 (17 metodos stdcall -> DXVK 2.7.1 Native real!)
// ============================================================================
void d3d9_iface_dispatch(X86Context& ctx, uint8_t* base, uint32_t slot) {
    uint32_t self = arg(ctx, base, 0);
    auto* d3d = host_ptr<IDirect3D9>(base, self);
    HRESULT hr = D3D_OK;

    switch (slot) {
        case 0:
            if (uint32_t out = arg(ctx, base, 2)) wr32(base, out, self);
            ret_stdcall(ctx, 3, D3D_OK);
            return;
        case 1: ret_stdcall(ctx, 1, d3d ? d3d->AddRef() : 2); return;
        case 2: {
            uint32_t rc = d3d ? d3d->Release() : 1;
            if (rc == 0 && self) { wr32(base, self + 4u, 0); wr64(base, self + 8u, 0); }
            ret_stdcall(ctx, 1, rc);
            return;
        }
        case 4: ret_stdcall(ctx, 1, d3d ? d3d->GetAdapterCount() : 1); return;
        case 5: { // GetAdapterIdentifier
            uint32_t p = arg(ctx, base, 3);
            D3DADAPTER_IDENTIFIER9 ident{};
            if (d3d) hr = d3d->GetAdapterIdentifier(arg(ctx, base, 1), arg(ctx, base, 2), &ident);
            if (p) {
                std::memset(base + p, 0, 1084);
                write_cstr(base, p + 0, 512, (d3d && SUCCEEDED(hr)) ? ident.Driver : "dxvk_d3d9");
                write_cstr(base, p + 512, 512, (d3d && SUCCEEDED(hr)) ? ident.Description : "DXVK 2.7.1 Vulkan");
                wr32(base, p + 1060, (d3d && SUCCEEDED(hr)) ? ident.VendorId : 0x10DE);
                wr32(base, p + 1064, (d3d && SUCCEEDED(hr)) ? ident.DeviceId : 0x1B80);
            }
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        }
        case 6: ret_stdcall(ctx, 3, 7); return; // 7 modos (360p, 450p, 600p, 540p, 576p, 720p, 1080p)
        case 7: { // EnumAdapterModes
            uint32_t idx = arg(ctx, base, 3);
            uint32_t p = arg(ctx, base, 4);
            static const int kW[7] = { 640, 800, 800, 960, 1024, 1280, 1920 };
            static const int kH[7] = { 360, 450, 600, 540,  576,  720, 1080 };
            if (p && idx < 7) {
                wr32(base, p + 0, kW[idx]);
                wr32(base, p + 4, kH[idx]);
                wr32(base, p + 8, 60);
                wr32(base, p + 12, D3DFMT_X8R8G8B8);
                ret_stdcall(ctx, 5, D3D_OK);
                return;
            }
            ret_stdcall(ctx, 5, static_cast<uint32_t>(D3DERR_INVALIDCALL));
            return;
        }
        case 8: { // GetAdapterDisplayMode (sempre >= 1080p para nunca filtrar resolucoes menores)
            uint32_t p = arg(ctx, base, 2);
            if (p) {
                wr32(base, p + 0, static_cast<uint32_t>(std::max(1920, graphics_config().width)));
                wr32(base, p + 4, static_cast<uint32_t>(std::max(1080, graphics_config().height)));
                wr32(base, p + 8, 60);
                wr32(base, p + 12, D3DFMT_X8R8G8B8);
            }
            ret_stdcall(ctx, 3, D3D_OK);
            return;
        }
        case 9: // CheckDeviceType (forca Windowed=TRUE)
            if (d3d) hr = d3d->CheckDeviceType(arg(ctx, base, 1), static_cast<D3DDEVTYPE>(arg(ctx, base, 2)),
                                               static_cast<D3DFORMAT>(arg(ctx, base, 3)), static_cast<D3DFORMAT>(arg(ctx, base, 4)), TRUE);
            ret_stdcall(ctx, 6, static_cast<uint32_t>(hr));
            return;
        case 10: { // CheckDeviceFormat (emula DXT1/3/5 em GPUs Mali sem BCn)
            uint32_t fmt = arg(ctx, base, 6);
            if (!g_gpu_has_bcn && is_dxt(fmt)) {
                ret_stdcall(ctx, 7, D3D_OK);
                return;
            }
            if (d3d) hr = d3d->CheckDeviceFormat(arg(ctx, base, 1), static_cast<D3DDEVTYPE>(arg(ctx, base, 2)),
                                                 static_cast<D3DFORMAT>(arg(ctx, base, 3)), arg(ctx, base, 4),
                                                 static_cast<D3DRESOURCETYPE>(arg(ctx, base, 5)), static_cast<D3DFORMAT>(fmt));
            ret_stdcall(ctx, 7, static_cast<uint32_t>(hr));
            return;
        }
        case 11: { // CheckDeviceMultiSampleType (desabilita MSAA > 0 para evitar falha na Mali)
            uint32_t ms = arg(ctx, base, 5);
            ret_stdcall(ctx, 7, ms == 0 ? D3D_OK : static_cast<uint32_t>(D3DERR_NOTAVAILABLE));
            return;
        }
        case 12: // CheckDepthStencilMatch
            if (d3d) hr = d3d->CheckDepthStencilMatch(arg(ctx, base, 1), static_cast<D3DDEVTYPE>(arg(ctx, base, 2)),
                                                      static_cast<D3DFORMAT>(arg(ctx, base, 3)), static_cast<D3DFORMAT>(arg(ctx, base, 4)),
                                                      static_cast<D3DFORMAT>(arg(ctx, base, 5)));
            ret_stdcall(ctx, 5, static_cast<uint32_t>(hr));
            return;
        case 13: // CheckDeviceFormatConversion
            ret_stdcall(ctx, 5, D3D_OK);
            return;
        case 14: { // GetDeviceCaps
            uint32_t p = arg(ctx, base, 3);
            D3DCAPS9 caps{};
            if (d3d) hr = d3d->GetDeviceCaps(arg(ctx, base, 1), static_cast<D3DDEVTYPE>(arg(ctx, base, 2)), &caps);
            if (p) {
                if (d3d && SUCCEEDED(hr)) {
                    std::memcpy(base + p, &caps, sizeof(D3DCAPS9));
                } else {
                    std::memset(base + p, 0, sizeof(D3DCAPS9));
                    wr32(base, p + 0, 1);
                    wr32(base, p + 68, 4096);
                    wr32(base, p + 72, 4096);
                    wr32(base, p + 128, 16);
                    wr32(base, p + 200, 0xFFFE0300u);
                    wr32(base, p + 204, 256);
                    wr32(base, p + 208, 0xFFFF0300u);
                    wr32(base, p + 252, 4);
                }
            }
            ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
            return;
        }
        case 15: ret_stdcall(ctx, 2, 1); return;
        case 16: { // CreateDevice
            begin_window_use(nullptr);
            D3DPRESENT_PARAMETERS pp = convert_pp(base, arg(ctx, base, 5));
            uint32_t out = arg(ctx, base, 6);
            IDirect3DDevice9* hdev = nullptr;
            if (d3d) {
                hr = d3d->CreateDevice(arg(ctx, base, 1), static_cast<D3DDEVTYPE>(arg(ctx, base, 2)),
                                       pp.hDeviceWindow, arg(ctx, base, 4), &pp, &hdev);
                D3DLOGI("DXVK CreateDevice(%ux%u) -> hr=0x%08X dev=%p",
                        pp.BackBufferWidth, pp.BackBufferHeight, static_cast<uint32_t>(hr), static_cast<void*>(hdev));
            } else {
                D3DLOGI("Diag CreateDevice(%ux%u) -> OK", pp.BackBufferWidth, pp.BackBufferHeight);
            }
            end_window_use();
            GuestComObj dev{};
            dev.kind = ObjKind::Device;
            dev.host = hdev;
            const uint32_t dev_va = SUCCEEDED(hr) ? create_guest_obj(base, g_vt_dev, dev) : 0;
            g_guest_device.store(dev_va);
            if (out) wr32(base, out, dev_va);
            ret_stdcall(ctx, 7, static_cast<uint32_t>(hr));
            return;
        }
        default:
            ret_stdcall(ctx, 1, D3D_OK);
            return;
    }
}

void ensure_d3d9_vtables(uint8_t* base) {
    if (g_vt_d3d9) return;
    g_vt_d3d9 = alloc_com_vtable(base, 20, d3d9_iface_dispatch, 0);
    g_vt_dev  = alloc_com_vtable(base, 120, d3d9_dev_dispatch, 0);
    g_vt_res  = alloc_com_vtable(base, 32, d3d9_res_dispatch, 0);
}

void api_Direct3DCreate9(X86Context& ctx, uint8_t* base) {
    ensure_dxvk_loaded();
    ensure_d3d9_vtables(base);
    IDirect3D9* hd3d = g_dxvk_create9 ? g_dxvk_create9(arg(ctx, base, 0)) : nullptr;
    if (hd3d) {
        HRESULT bc_hr = hd3d->CheckDeviceFormat(0, D3DDEVTYPE_HAL, D3DFMT_X8R8G8B8, 0, D3DRTYPE_TEXTURE, static_cast<D3DFORMAT>(0x31545844u));
        g_gpu_has_bcn = SUCCEEDED(bc_hr);
        // Diagnostico: DS1_PC_FORCE_DXT_EMU=1 ignora o BCn do driver e usa a conversao DXT->RGBA8.
        if (const char* f = std::getenv("DS1_PC_FORCE_DXT_EMU"); f && f[0] == '1') g_gpu_has_bcn = false;
        D3DLOGI("GPU BCn hardware support: %s", g_gpu_has_bcn ? "SIM" : "NAO (usando decodificacao DXT->RGBA8 para Mali)");
    }
    GuestComObj d3d{};
    d3d.kind = ObjKind::D3D9;
    d3d.host = hd3d;
    uint32_t obj = create_guest_obj(base, g_vt_d3d9, d3d);
    D3DLOGI("Direct3DCreate9(sdk=0x%X) -> guest=0x%08X host=%p", arg(ctx, base, 0), obj, static_cast<void*>(hd3d));
    ret_stdcall(ctx, 1, obj);
}

// D3DX9_43 (6 imports com parser DDS para texturas em memoria!)
HRESULT create_dds_texture_from_mem(IDirect3DDevice9* dev, const uint8_t* src, uint32_t src_sz,
                                    IDirect3DTexture9** out_tex, GuestComObj& out) {
    out.kind = ObjKind::Texture;
    out.width = 256; out.height = 256; out.format = D3DFMT_A8R8G8B8;
    if (!dev) return D3D_OK;
    tex::DdsInfo dds;
    if (!tex::parse_dds(src, src_sz, dds)) {
        out.width = out.height = 64;
        return dev->CreateTexture(64, 64, 1, 0, D3DFMT_A8R8G8B8, D3DPOOL_MANAGED, out_tex, nullptr);
    }
    out.width = dds.w; out.height = dds.h; out.format = dds.fmt;
    out.dxt_emulated = !g_gpu_has_bcn && is_dxt(dds.fmt);
    // Sempre D3DPOOL_MANAGED, para permitir LockRect no upload (DXVK aceita em qualquer sampler).
    HRESULT hr = dev->CreateTexture(dds.w, dds.h, dds.mips, 0,
                                    out.dxt_emulated ? D3DFMT_A8R8G8B8 : static_cast<D3DFORMAT>(dds.fmt),
                                    D3DPOOL_MANAGED, out_tex, nullptr);
    if (FAILED(hr) || !*out_tex) {
        D3DLOGE("DDS %ux%u mips=%u fmt=0x%X: CreateTexture FAILED hr=0x%08X -> A8R8G8B8", dds.w, dds.h, dds.mips,
                dds.fmt, static_cast<uint32_t>(hr));
        hr = dev->CreateTexture(dds.w, dds.h, 1, 0, D3DFMT_A8R8G8B8, D3DPOOL_MANAGED, out_tex, nullptr);
        if (FAILED(hr) || !*out_tex) return hr;
        out.dxt_emulated = is_dxt(dds.fmt);
        dds.mips = 1;
        if (!out.dxt_emulated && dds.fmt != D3DFMT_A8R8G8B8) return D3D_OK; // sem conversao para este formato
    }
    size_t off = 128;
    uint32_t mw = dds.w, mh = dds.h;
    for (uint32_t lv = 0; lv < dds.mips; ++lv) {
        uint32_t rows = 0;
        const size_t need = static_cast<size_t>(dds.src_row(mw, mh, rows)) * rows;
        if (off + need > src_sz) break;
        D3DLOCKED_RECT lr{};
        if (SUCCEEDED((*out_tex)->LockRect(lv, &lr, nullptr, 0)) && lr.pBits) {
            tex::upload_level(dds, src + off, static_cast<uint8_t*>(lr.pBits), static_cast<size_t>(lr.Pitch), mw, mh,
                              out.dxt_emulated);
            (*out_tex)->UnlockRect(lv);
        }
        off += need;
        mw = std::max(1u, mw >> 1);
        mh = std::max(1u, mh >> 1);
    }
    return D3D_OK;
}

void d3dx_CreateTexture(X86Context& ctx, uint8_t* base) {
    ensure_d3d9_vtables(base);
    auto* dev = host_ptr<IDirect3DDevice9>(base, arg(ctx, base, 0));
    uint32_t w = arg(ctx, base, 1), h = arg(ctx, base, 2), lv = arg(ctx, base, 3);
    uint32_t usage = arg(ctx, base, 4), fmt = arg(ctx, base, 5), pool = arg(ctx, base, 6), out = arg(ctx, base, 7);
    if (w == 0) w = 1;
    if (h == 0) h = 1;
    bool emu_dxt = (!g_gpu_has_bcn && is_dxt(fmt));
    D3DFORMAT host_fmt = emu_dxt ? D3DFMT_A8R8G8B8 : static_cast<D3DFORMAT>(fmt);
    IDirect3DTexture9* htex = nullptr;
    HRESULT hr = dev ? dev->CreateTexture(w, h, lv, usage, host_fmt, static_cast<D3DPOOL>(pool), &htex, nullptr) : D3D_OK;
    if (FAILED(hr) && dev) {
        D3DLOGE("D3DXCreateTexture(%ux%u lv=%u fmt=0x%X usage=0x%X pool=%u) FAILED hr=0x%08X -> fallback A8R8G8B8",
                w, h, lv, fmt, usage, pool, static_cast<uint32_t>(hr));
        emu_dxt = is_dxt(fmt);
        D3DPOOL fb_pool = (usage & (D3DUSAGE_RENDERTARGET | D3DUSAGE_DYNAMIC | D3DUSAGE_DEPTHSTENCIL)) ? D3DPOOL_DEFAULT : D3DPOOL_MANAGED;
        hr = dev->CreateTexture(w, h, lv, usage, D3DFMT_A8R8G8B8, fb_pool, &htex, nullptr);
        if (FAILED(hr)) {
            hr = dev->CreateTexture(w, h, lv, 0, D3DFMT_A8R8G8B8, D3DPOOL_MANAGED, &htex, nullptr);
        }
    }
    if (SUCCEEDED(hr)) g_tex_created.fetch_add(1);
    GuestComObj t{}; t.kind = ObjKind::Texture; t.host = htex; t.width = w; t.height = h; t.format = fmt; t.dxt_emulated = emu_dxt;
    if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, t) : 0);
    ret_stdcall(ctx, 8, static_cast<uint32_t>(hr));
}
void d3dx_CreateCubeTexture(X86Context& ctx, uint8_t* base) {
    ensure_d3d9_vtables(base);
    auto* dev = host_ptr<IDirect3DDevice9>(base, arg(ctx, base, 0));
    uint32_t edge = arg(ctx, base, 1), lv = arg(ctx, base, 2), usage = arg(ctx, base, 3);
    uint32_t fmt = arg(ctx, base, 4), pool = arg(ctx, base, 5), out = arg(ctx, base, 6);
    if (edge == 0) edge = 1;
    bool emu_dxt = (!g_gpu_has_bcn && is_dxt(fmt));
    D3DFORMAT host_fmt = emu_dxt ? D3DFMT_A8R8G8B8 : static_cast<D3DFORMAT>(fmt);
    IDirect3DCubeTexture9* htex = nullptr;
    HRESULT hr = dev ? dev->CreateCubeTexture(edge, lv, usage, host_fmt, static_cast<D3DPOOL>(pool), &htex, nullptr) : D3D_OK;
    if (FAILED(hr) && dev) {
        D3DLOGE("D3DXCreateCubeTexture(%u lv=%u fmt=0x%X usage=0x%X pool=%u) FAILED hr=0x%08X -> fallback A8R8G8B8",
                edge, lv, fmt, usage, pool, static_cast<uint32_t>(hr));
        emu_dxt = is_dxt(fmt);
        hr = dev->CreateCubeTexture(edge, lv, usage, D3DFMT_A8R8G8B8, D3DPOOL_MANAGED, &htex, nullptr);
    }
    GuestComObj t{}; t.kind = ObjKind::CubeTex; t.host = htex; t.width = edge; t.height = edge; t.format = fmt; t.dxt_emulated = emu_dxt;
    if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, t) : 0);
    ret_stdcall(ctx, 7, static_cast<uint32_t>(hr));
}
void d3dx_CreateTextureFromFileInMemory(X86Context& ctx, uint8_t* base) {
    ensure_d3d9_vtables(base);
    auto* dev = host_ptr<IDirect3DDevice9>(base, arg(ctx, base, 0));
    uint32_t src_va = arg(ctx, base, 1), src_sz = arg(ctx, base, 2), out = arg(ctx, base, 3);
    IDirect3DTexture9* htex = nullptr;
    GuestComObj t{};
    HRESULT hr = create_dds_texture_from_mem(dev, src_va ? (base + src_va) : nullptr, src_sz, &htex, t);
    t.host = htex;
    if (SUCCEEDED(hr)) g_tex_created.fetch_add(1);
    if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, t) : 0);
    ret_stdcall(ctx, 4, static_cast<uint32_t>(hr));
}
void d3dx_CreateTextureFromFileInMemoryEx(X86Context& ctx, uint8_t* base) {
    ensure_d3d9_vtables(base);
    auto* dev = host_ptr<IDirect3DDevice9>(base, arg(ctx, base, 0));
    uint32_t src_va = arg(ctx, base, 1), src_sz = arg(ctx, base, 2);
    uint32_t src_info_va = arg(ctx, base, 12), out = arg(ctx, base, 14);
    IDirect3DTexture9* htex = nullptr;
    GuestComObj t{};
    HRESULT hr = create_dds_texture_from_mem(dev, src_va ? (base + src_va) : nullptr, src_sz, &htex, t);
    t.host = htex;
    if (SUCCEEDED(hr)) g_tex_created.fetch_add(1);
    if (src_info_va && SUCCEEDED(hr)) {
        wr32(base, src_info_va + 0, t.width);
        wr32(base, src_info_va + 4, t.height);
        wr32(base, src_info_va + 8, 1);
        wr32(base, src_info_va + 12, 1);
        wr32(base, src_info_va + 16, t.format);
        wr32(base, src_info_va + 20, 3); // D3DRTYPE_TEXTURE
        wr32(base, src_info_va + 24, 4); // D3DXIFF_DDS
    }
    if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, t) : 0);
    ret_stdcall(ctx, 15, static_cast<uint32_t>(hr));
}
void d3dx_CreateCubeTextureFromFileInMemoryEx(X86Context& ctx, uint8_t* base) {
    ensure_d3d9_vtables(base);
    auto* dev = host_ptr<IDirect3DDevice9>(base, arg(ctx, base, 0));
    uint32_t src_va = arg(ctx, base, 1), src_sz = arg(ctx, base, 2);
    uint32_t src_info_va = arg(ctx, base, 11), out = arg(ctx, base, 13);
    const uint8_t* src = src_va ? (base + src_va) : nullptr;
    uint32_t edge = 64, mips = 1, out_fmt = D3DFMT_A8R8G8B8;
    bool emu_dxt = false;
    IDirect3DCubeTexture9* htex = nullptr;
    HRESULT hr = D3D_OK;
    tex::DdsInfo dds;

    if (dev && tex::parse_dds(src, src_sz, dds)) {
        edge = dds.w;
        mips = dds.mips;
        out_fmt = dds.fmt;
        emu_dxt = !g_gpu_has_bcn && is_dxt(out_fmt);
        hr = dev->CreateCubeTexture(edge, mips, 0, emu_dxt ? D3DFMT_A8R8G8B8 : static_cast<D3DFORMAT>(out_fmt),
                                    D3DPOOL_MANAGED, &htex, nullptr);
        bool can_upload = true;
        if (FAILED(hr) || !htex) {
            emu_dxt = is_dxt(out_fmt);
            can_upload = emu_dxt || out_fmt == D3DFMT_A8R8G8B8;
            hr = dev->CreateCubeTexture(edge, mips, 0, D3DFMT_A8R8G8B8, D3DPOOL_MANAGED, &htex, nullptr);
        }
        if (SUCCEEDED(hr) && htex && can_upload) {
            size_t off = 128;
            for (uint32_t face = 0; face < 6 && off < src_sz; ++face) {
                uint32_t mw = edge;
                for (uint32_t lv = 0; lv < mips; ++lv) {
                    uint32_t rows = 0;
                    const size_t need = static_cast<size_t>(dds.src_row(mw, mw, rows)) * rows;
                    if (off + need > src_sz) {
                        D3DLOGE("Cubemap DDS %u fmt=0x%X acaba na face %u, nivel %u", edge, out_fmt, face, lv);
                        off = src_sz;
                        break;
                    }
                    D3DLOCKED_RECT lr{};
                    if (SUCCEEDED(htex->LockRect(static_cast<D3DCUBEMAP_FACES>(face), lv, &lr, nullptr, 0)) && lr.pBits) {
                        tex::upload_level(dds, src + off, static_cast<uint8_t*>(lr.pBits),
                                          static_cast<size_t>(lr.Pitch), mw, mw, emu_dxt);
                        htex->UnlockRect(static_cast<D3DCUBEMAP_FACES>(face), lv);
                    }
                    off += need;
                    mw = std::max(1u, mw >> 1);
                }
            }
        }
    } else if (dev) {
        hr = dev->CreateCubeTexture(64, 1, 0, D3DFMT_A8R8G8B8, D3DPOOL_MANAGED, &htex, nullptr);
    }
    if (FAILED(hr)) {
        D3DLOGE("CreateCubeTextureFromFileInMemoryEx(%u fmt=0x%X) FAILED hr=0x%08X", edge, out_fmt, static_cast<uint32_t>(hr));
    }
    if (SUCCEEDED(hr)) g_tex_created.fetch_add(1);
    if (src_info_va && SUCCEEDED(hr)) {
        wr32(base, src_info_va + 0, edge);
        wr32(base, src_info_va + 4, edge);
        wr32(base, src_info_va + 8, 1);
        wr32(base, src_info_va + 12, mips);
        wr32(base, src_info_va + 16, out_fmt);
        wr32(base, src_info_va + 20, 5); // D3DRTYPE_CUBETEXTURE
        wr32(base, src_info_va + 24, 4); // D3DXIFF_DDS
    }
    GuestComObj t{}; t.kind = ObjKind::CubeTex; t.host = htex; t.width = edge; t.height = edge; t.format = out_fmt; t.dxt_emulated = emu_dxt;
    if (out) wr32(base, out, SUCCEEDED(hr) ? create_guest_obj(base, g_vt_res, t) : 0);
    ret_stdcall(ctx, 14, static_cast<uint32_t>(hr));
}
void d3dx_CompileShader(X86Context& ctx, uint8_t*) {
    D3DLOGE("D3DXCompileShader CHAMADO!");
    ret_stdcall(ctx, 10, 0x80004005u);
}

} // namespace

void set_native_window(void* window, int width, int height) {
    std::unique_lock<std::mutex> lk(g_win_mtx);
    g_native_window = window;
    if (!window) {
        // Espera o Present em curso e, em seguida, a fila do DXVK. Se o jogo estiver carregando, sem apresentar, nao ha
        // present pendente e a thread so vai parar no proximo quadro: o limite evita prender a thread de UI.
        const bool idle = g_win_cv.wait_for(lk, std::chrono::milliseconds(1500), [] { return g_parked; });
        if (!idle) {
            std::fprintf(stderr, "[DS1-D3D9] janela solta com o jogo sem apresentar (presenting=%d)\n", g_presenting ? 1 : 0);
        }
        if (g_dxvk_set_window) g_dxvk_set_window(nullptr);
        return;
    }
    if (g_dxvk_set_window) g_dxvk_set_window(window);
    if (g_dxvk_set_render_size) g_dxvk_set_render_size(static_cast<uint32_t>(width), static_cast<uint32_t>(height));
    lk.unlock();
    g_win_cv.notify_all();
}

uint64_t present_count() { return g_present_count.load(std::memory_order_relaxed); }

void register_ds1_d3d9_apis() {
    auto& rt = dfd::rt::Runtime::instance();
    rt.register_api("d3d9.dll", "Direct3DCreate9", api_Direct3DCreate9);
    rt.register_api("d3dx9_43.dll", "D3DXCreateTexture", d3dx_CreateTexture);
    rt.register_api("d3dx9_43.dll", "D3DXCreateCubeTexture", d3dx_CreateCubeTexture);
    rt.register_api("d3dx9_43.dll", "D3DXCreateTextureFromFileInMemory", d3dx_CreateTextureFromFileInMemory);
    rt.register_api("d3dx9_43.dll", "D3DXCreateTextureFromFileInMemoryEx", d3dx_CreateTextureFromFileInMemoryEx);
    rt.register_api("d3dx9_43.dll", "D3DXCreateCubeTextureFromFileInMemoryEx", d3dx_CreateCubeTextureFromFileInMemoryEx);
    rt.register_api("d3dx9_43.dll", "D3DXCompileShader", d3dx_CompileShader);
}

} // namespace ds1
