// Reproduz no PC uma captura de quadros (.dfc, ver rex/graphics/vulkan/dbz3_capture.h) com o renderizador do SDK e
// grava a imagem do ultimo quadro. Serve para comparar a imagem antes e depois de uma mudanca sem precisar do aparelho.
//
// Uso: dfc_replay captura.dfc saida.ppm [cvar=valor ...]   (tools/dfc_replay/run.py faz o resto)
//
// A captura guarda a memoria e os registos que os draws leram; aqui ela vira de novo pacotes PM4. O que vinha de um
// quadro anterior a captura nao existe, entao so os ultimos quadros sao fieis.
#include <condition_variable>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

#include <rex/cvar.h>
#include <rex/graphics/command_processor.h>
#include <rex/graphics/registers.h>
#include <rex/graphics/vulkan/graphics_system.h>
#include <rex/graphics/xenos.h>
#include <rex/logging.h>
#include <rex/runtime.h>
#include <rex/system/kernel_state.h>
#include <rex/system/title_profile.h>
#include <rex/ui/presenter.h>

namespace {

using namespace rex::graphics;  // os nomes dos registos
using rex::byte_swap;

struct Record {
  uint32_t type, size;
  const uint8_t* data;
  uint32_t U32(size_t index) const {
    uint32_t v;
    std::memcpy(&v, data + index * 4, 4);
    return v;
  }
  uint64_t U64(size_t offset) const {
    uint64_t v;
    std::memcpy(&v, data + offset, 8);
    return v;
  }
};

enum : uint32_t { kRegs = 1, kDraw = 2, kCopy = 3, kSwap = 4, kShader = 5, kMem = 6 };

constexpr uint32_t kPacketBytes = 1u << 20;

class Player {
 public:
  Player(rex::memory::Memory& memory, rex::graphics::CommandProcessor& processor, uint32_t packet_base)
      : memory_(memory), processor_(processor), packet_base_(packet_base) {}

  // Na thread do processador de comandos.
  void Play(const std::vector<Record>& records) {
    uint32_t draws = 0, swaps = 0;
    for (const Record& r : records) {
      switch (r.type) {
        case kRegs:
          for (uint32_t i = 0, n = r.U32(0); i < n; ++i) {
            const uint32_t index = r.U32(1 + i * 2), value = r.U32(2 + i * 2);
            if (index < regs_.size()) regs_[index] = value;
            Emit({index & 0x7FFF, value});  // tipo 0: um registo
          }
          break;
        case kDraw:
          // O resolve sai duas vezes na captura, como draw (no modo copia) e como kCopy. O jogo o faz uma vez so, e fazer
          // os dois impedia os atalhos que contam com isso (dbz3_render_into_texture).
          if ((regs_[XE_GPU_REG_RB_MODECONTROL] & 7) == uint32_t(rex::graphics::xenos::EdramMode::kCopy)) {
            Bind(0, r.U64(24));
            Bind(1, r.U64(32));
            break;
          }
          Bind(0, r.U64(24));
          Bind(1, r.U64(32));
          Draw();
          ++draws;
          break;
        case kCopy:  // o modo copia ja esta em RB_MODECONTROL; quem dispara o resolve e um draw
          Draw();
          break;
        case kSwap:
          Emit({Type3(0x64, 4), rex::graphics::xenos::kSwapSignature, r.U32(0), r.U32(1), r.U32(2)});
          Flush();
          ++swaps;
          break;
      }
    }
    Flush();
    std::printf("quadros %u, draws %u\n", swaps, draws);
  }

  std::unordered_map<uint64_t, Record> shaders;

 private:
  static uint32_t Type3(uint32_t opcode, uint32_t count) { return 3u << 30 | (count - 1) << 16 | opcode << 8; }

  void Emit(std::initializer_list<uint32_t> words) {
    for (uint32_t w : words) packet_.push_back(byte_swap(w));
    if (packet_.size() * 4 > kPacketBytes / 2) Flush();
  }

  void Flush() {
    if (packet_.empty()) return;
    std::memcpy(memory_.TranslatePhysical(packet_base_), packet_.data(), packet_.size() * 4);
    processor_.ExecutePacket(packet_base_, uint32_t(packet_.size()));
    packet_.clear();
  }

  void Bind(uint32_t type, uint64_t hash) {
    if (!hash || bound_[type] == hash) return;
    const auto it = shaders.find(hash);
    if (it == shaders.end()) return;
    bound_[type] = hash;
    const uint32_t n = it->second.U32(3);
    if ((packet_.size() + n + 3) * 4 > kPacketBytes) Flush();
    packet_.push_back(byte_swap(Type3(0x2B, 2 + n)));
    packet_.push_back(byte_swap(type));
    packet_.push_back(byte_swap(n));
    // LoadShader recebe as palavras como estao na memoria do jogo.
    const size_t at = packet_.size();
    packet_.resize(at + n);
    std::memcpy(packet_.data() + at, it->second.data + 16, n * 4);
    if (rex::cvar::GetFlagByName("dfc_shader_swap") == "true")
      for (size_t i = at; i < packet_.size(); ++i) packet_[i] = byte_swap(packet_[i]);
  }

  void Draw() {
    const uint32_t initiator = regs_[XE_GPU_REG_VGT_DRAW_INITIATOR];
    if ((initiator >> 6 & 3) == uint32_t(rex::graphics::xenos::SourceSelect::kDMA)) {
      Emit({Type3(0x22, 4), 0, initiator, regs_[XE_GPU_REG_VGT_DMA_BASE], regs_[XE_GPU_REG_VGT_DMA_SIZE]});
    } else {
      Emit({Type3(0x36, 1), initiator});
    }
  }

  rex::memory::Memory& memory_;
  rex::graphics::CommandProcessor& processor_;
  uint32_t packet_base_;
  std::vector<uint32_t> packet_;
  std::vector<uint32_t> regs_ = std::vector<uint32_t>(0x8000);
  uint64_t bound_[2] = {};
};

}  // namespace

REXCVAR_DEFINE_INT32(dfc_vezes, 1, "GPU", "dfc_replay: quantas vezes tocar a captura. Alguns atalhos do renderizador so "
                     "comecam depois de ver o mesmo passe em varios quadros");
REXCVAR_DEFINE_BOOL(dfc_shader_swap, true, "GPU", "dfc_replay: troca a ordem dos bytes dos shaders da captura");

int main(int argc, char** argv) {
  if (argc < 3) {
    std::fprintf(stderr, "uso: dfc_replay captura.dfc saida.ppm [cvar=valor ...]\n");
    return 2;
  }
  std::ifstream in(argv[1], std::ios::binary);
  const std::vector<uint8_t> file((std::istreambuf_iterator<char>(in)), {});
  if (file.size() < 4 || std::memcmp(file.data(), "DFC1", 4)) {
    std::fprintf(stderr, "%s nao e uma captura .dfc\n", argv[1]);
    return 2;
  }
  std::vector<Record> records;
  for (size_t at = 4; at + 8 <= file.size();) {
    Record r;
    std::memcpy(&r, file.data() + at, 8);
    r.data = file.data() + at + 8;
    if (r.size > file.size() - at - 8) break;  // captura cortada
    records.push_back(r);
    at += 8 + r.size;
  }

  const std::filesystem::path work = std::filesystem::absolute(argv[2]).parent_path() / "dfc_work";
  std::filesystem::create_directories(work);
  rex::InitLogging(work / "dfc_replay.log");
  // Tudo sincrono: um draw pulado porque o pipeline ainda compila mudaria a imagem.
  for (const char* flag : {"async_shader_compilation", "vulkan_async_shader_translation", "texture_replace_async"})
    rex::cvar::SetFlagByName(flag, "false");
  uint32_t title_id = 0;  // titulo=XXXXXXXX: liga os atalhos do jogo, como no aparelho
  for (int i = 3; i < argc; ++i) {
    const std::string arg = argv[i];
    const size_t eq = arg.find('=');
    if (!arg.rfind("titulo=", 0)) {
      title_id = uint32_t(std::strtoul(arg.c_str() + 7, nullptr, 16));
      continue;
    }
    if (eq == std::string::npos || !rex::cvar::SetFlagByName(arg.substr(0, eq), arg.substr(eq + 1)))
      std::fprintf(stderr, "aviso: cvar ignorada: %s\n", argv[i]);
  }

  auto graphics = std::make_unique<rex::graphics::vulkan::VulkanGraphicsSystem>();
  auto* gpu = graphics.get();
  if (XFAILED(gpu->SetupPresentation(nullptr))) {
    std::fprintf(stderr, "sem apresentador Vulkan; ver %s\n", (work / "dfc_replay.log").c_str());
    return 1;
  }
  rex::Runtime runtime(work, work, {}, work);
  rex::RuntimeConfig config;
  config.graphics = std::move(graphics);
  if (XFAILED(runtime.Setup(std::move(config)))) {
    std::fprintf(stderr, "o runtime nao subiu; ver %s\n", (work / "dfc_replay.log").c_str());
    return 1;
  }

  // A memoria do jogo e um arquivo em /dev/shm e este programa sai sem desligar o runtime: sem apagar o nome agora, cada
  // execucao deixava dezenas de MB presos na RAM do PC. O mapeamento continua valendo.
  {
    std::ifstream maps("/proc/self/maps");
    for (std::string line; std::getline(maps, line);) {
      const size_t at = line.find("/dev/shm/xenia_memory_");
      if (at != std::string::npos && line.find(" (deleted)") == std::string::npos) std::remove(line.c_str() + at);
    }
  }

  runtime.kernel_state()->SetTitleIdWithoutModule(title_id);
  rex::system::ApplyTitleProfile(title_id);

  auto& memory = *runtime.memory();
  uint32_t top = 0;
  for (const Record& r : records)
    if (r.type == kMem && r.size >= 8) top = std::max(top, r.U32(0) + r.U32(1));
  const uint32_t packet_base = (top + 0xFFFF) & ~0xFFFFu;
  if (packet_base + kPacketBytes > 0x20000000) {
    std::fprintf(stderr, "a captura usa o topo da memoria; sem lugar para os pacotes\n");
    return 1;
  }
  // Cada trecho foi gravado uma vez so, no primeiro uso; por isso pode ir todo antes do primeiro draw.
  Player player(memory, *gpu->command_processor(), packet_base);
  for (const Record& r : records) {
    if (r.type == kMem && r.size >= 8) std::memcpy(memory.TranslatePhysical(r.U32(0)), r.data + 8, r.size - 8);
    if (r.type == kShader) player.shaders.emplace(r.U64(4), r);
  }

  std::mutex mutex;
  std::condition_variable done_cv;
  bool done = false;
  gpu->command_processor()->CallInThread([&] {
    for (int i = 0, n = std::max(1, std::atoi(rex::cvar::GetFlagByName("dfc_vezes").c_str())); i < n; ++i) player.Play(records);
    std::lock_guard lock(mutex);
    done = true;
    done_cv.notify_all();
  });
  {
    std::unique_lock lock(mutex);
    done_cv.wait(lock, [&] { return done; });
  }

  rex::ui::RawImage image;
  if (!gpu->presenter()->CaptureGuestOutput(image) || !image.width) {
    std::fprintf(stderr, "nenhuma imagem saiu\n");
    return 1;
  }
  std::ofstream out(argv[2], std::ios::binary);
  out << "P6\n" << image.width << " " << image.height << "\n255\n";
  for (uint32_t y = 0; y < image.height; ++y)
    for (uint32_t x = 0; x < image.width; ++x)
      out.write(reinterpret_cast<const char*>(image.data.data() + y * image.stride + x * 4), 3);
  out.close();
  std::printf("%ux%u em %s\n", image.width, image.height, argv[2]);
  std::fflush(stdout);
  std::_Exit(0);  // o desligamento do runtime espera o jogo, que aqui nao existe
}
