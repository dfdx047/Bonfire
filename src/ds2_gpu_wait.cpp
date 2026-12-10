// DS2: a espera da GPU do Direct3D do proprio jogo dorme em vez de girar a CPU.
// Portado do ds2-sotfs-recomp (GPL-3.0, app/src/ds2_gpu_wait.cpp, que veio do DS2_switch v122). Mesmo executavel
// (Default.xex v0.0.0.22, titulo 465307E4), mesmo endereco e mesmos deslocamentos do device.
//
// As esperas do Direct3D pela GPU (o ponteiro de leitura do anel passar de um ponto, por exemplo quando a CPU esta um
// anel inteiro a frente) repetem uma funcao de iteracao, sub_829E9E28 (6 chamadores). r3 = registro da espera:
// [0] o device, [8] o ponteiro de leitura visto da ultima vez ([[device+11024]] e a palavra onde a GPU devolve o
// ponteiro de leitura), [12] o tick da ultima mudanca. Uma iteracao: um laco de atraso de 4 passos (32 db16cyc no
// console, nada aqui), depois: GPU travada (bit 0x02 de [device+11069]) -> 0; o ponteiro andou -> guarda; 5 s sem
// mudanca -> checagem de travamento sub_829F13A8; senao 1 (continua esperando). No console os atrasos tornam a espera
// leve; recompilada, ela vira um giro quente que ocupa um nucleo enquanto a thread de comandos da GPU, pela qual o
// jogo espera, precisa dele.
//
// O que isto faz: antes de uma iteracao em que nada pode ter mudado (o mesmo registro da iteracao anterior nesta
// thread, o ponteiro de leitura igual e nenhum progresso do command processor desde que ela voltou), dorme ate o
// proximo progresso, no maximo ds2_gpu_wait_max_us. Depois a iteracao original roda sem mudanca: o jogo le a mesma
// memoria e toma as mesmas decisoes, no maximo um despertar depois.

#include "generated/ds2/ds2_init.h"

#include <rex/cvar.h>
#include <rex/hook.h>
#include <rex/logging.h>

#include <atomic>
#include <cstdint>
#include <cstring>

REXCVAR_DEFINE_BOOL(ds2_gpu_wait_sleep, true, "DS2",
                    "A espera da GPU do Direct3D do jogo (sub_829E9E28) dorme ate o command processor andar, em vez "
                    "de girar a CPU. false = gira como antes");
REXCVAR_DEFINE_INT32(ds2_gpu_wait_max_us, 1000, "DS2",
                     "ds2_gpu_wait_sleep: maior sono por iteracao da espera, em microssegundos")
    .range(50, 20000);

namespace rex::graphics {
uint32_t SoulsRingProgress();
void SoulsWaitRingProgress(uint32_t seen, uint32_t max_us);
}  // namespace rex::graphics

namespace {

constexpr uint32_t kDeviceReadPointerWord = 11024;

inline uint32_t Ld(const uint8_t* base, uint32_t a) {
  if (a < 0x10000u) return 0;
  uint32_t v;
  std::memcpy(&v, base + a, 4);
  return __builtin_bswap32(v);
}

struct WaitState {
  uint32_t record = 0;
  uint32_t read_pointer = 0;
  uint32_t progress = 0;
  bool valid = false;
};
thread_local WaitState t_wait;
std::atomic<uint64_t> g_iterations{0};
std::atomic<uint64_t> g_sleeps{0};
std::atomic<bool> g_logged{false};

uint32_t ReadPointer(const uint8_t* base, uint32_t record) {
  const uint32_t device = Ld(base, record);
  const uint32_t word = device ? Ld(base, device + kDeviceReadPointerWord) : 0;
  return word ? Ld(base, word) : 0;
}

}  // namespace

REX_HOOK_RAW(sub_829E9E28) {
  static const bool enabled = REXCVAR_GET(ds2_gpu_wait_sleep);
  if (!enabled) {
    __imp__sub_829E9E28(ctx, base);
    return;
  }
  const uint32_t record = ctx.r3.u32;
  if (!g_logged.exchange(true)) {
    REXLOG_INFO("ds2: espera da GPU dormindo (sub_829E9E28 dorme ate o command processor andar, no maximo {} us)",
                REXCVAR_GET(ds2_gpu_wait_max_us));
  }
  const uint64_t it = g_iterations.fetch_add(1, std::memory_order_relaxed) + 1;
  if ((it & 0xFFFF) == 0) {
    REXLOG_INFO("ds2: espera da GPU: {} iteracoes, {} sonos", it, g_sleeps.load(std::memory_order_relaxed));
  }
  WaitState& w = t_wait;
  if (w.valid && w.record == record && rex::graphics::SoulsRingProgress() == w.progress &&
      ReadPointer(base, record) == w.read_pointer) {
    static const uint32_t max_us = uint32_t(REXCVAR_GET(ds2_gpu_wait_max_us));
    rex::graphics::SoulsWaitRingProgress(w.progress, max_us);
    g_sleeps.fetch_add(1, std::memory_order_relaxed);
  }
  __imp__sub_829E9E28(ctx, base);
  // Lido depois que a iteracao voltou e antes de o chamador conferir de novo: uma mudanca que o chamador possa perder
  // aparece como progresso, e a proxima iteracao nao dorme.
  w.progress = rex::graphics::SoulsRingProgress();
  w.read_pointer = ReadPointer(base, record);
  w.record = record;
  w.valid = (ctx.r3.u32 != 0);  // 0 = a espera acabou (GPU travada): recomeca do zero na proxima
}
