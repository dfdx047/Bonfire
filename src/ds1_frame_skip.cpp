// DS1: o pulo de quadro do proprio jogo. Enderecos do Default.xex do titulo 4E4D083A.
//
// sub_82F94F00(tela, imagem, parametros) troca a imagem e mede o quadro. Atrasado, marca [53] e devolve 2. O ouvinte do
// render (sub_82288140) guarda isso, e o passo seguinte do jogo roda sem desenhar a cena: a troca dele mostra a mistura
// dos dois ultimos quadros ([53]) e ainda espera o prazo da tela. O historico (copia de [40..] para [56..]) impede dois
// pulos seguidos. Assim, abaixo de 30 FPS metade das trocas nao traz imagem nova.
//
// Cada passo do jogo avanca um tempo fixo, desenhado ou nao: sem o pulo ha mais imagens, mas a velocidade do jogo passa a
// ser a das imagens.
//
// Atrasado ([52]), o jogo alterna um passo desenhado e um pulado. Depois de cada pulado ele mede os dois ultimos: se
// couberam no prazo, sai desse estado. Quando a GPU aguenta um desenho a cada dois passos, mas nao um por passo, ele sai,
// atrasa de novo logo em seguida e perde tempo a cada volta (Mi A3: 25 passos/s; alternando sempre, 30). Por isso, se a
// saida anterior durou pouco, o estado e mantido por mais tempo antes de tentar de novo; e enquanto a troca do passo
// pulado ainda encontra a GPU ocupada com o desenho anterior, nem tenta.

#include "generated/ds1/ds1_init.h"

#include <rex/cvar.h>
#include <rex/hook.h>
#include <rex/logging.h>
#include <rex/perf/frame_rate.h>

#include <algorithm>
#include <atomic>

REXCVAR_DEFINE_BOOL(souls_ds1_frame_skip, true, "DS1",
                    "Dark Souls 1 (Xbox 360): true = como no console, um quadro atrasado faz o jogo pular o desenho do "
                    "seguinte; false = desenha todos")
    .lifecycle(rex::cvar::Lifecycle::kHotReload);

REXCVAR_DEFINE_BOOL(souls_ds1_steady_skip, true, "DS1",
                    "Dark Souls 1 (Xbox 360): mantem a alternancia entre passo desenhado e pulado enquanto a GPU nao aguenta "
                    "desenhar todos, em vez de sair e atrasar de novo a cada tres passos")
    .lifecycle(rex::cvar::Lifecycle::kHotReload);

REX_HOOK_RAW(sub_82F94F00) {
  constexpr uint32_t kLate = 52, kShowBlendNext = 53;
  constexpr uint32_t kQuickReturn = 6, kFirstHold = 8, kMaxHold = 60;  // passos e pares de passos
  constexpr uint64_t kGpuBusyUs = 3000;
  static uint32_t hold = 0, next_hold = kFirstHold, steps_since_exit = kQuickReturn;
  const uint32_t screen = ctx.r3.u32;
  const bool was_late = screen && base[screen + kLate], was_skipped = screen && base[screen + kShowBlendNext];
  __imp__sub_82F94F00(ctx, base);
  const bool skip = REXCVAR_GET(souls_ds1_frame_skip);
  if (skip && screen && REXCVAR_GET(souls_ds1_steady_skip)) {
    const bool late = base[screen + kLate];
    if (was_late && was_skipped && !late) {
      if (rex::perf::RecentPresentWaitUs() > kGpuBusyUs) {
        base[screen + kLate] = 1;
      } else if (hold) {
        --hold;
        base[screen + kLate] = 1;
      } else {
        steps_since_exit = 0;
      }
    } else if (!was_late) {
      if (late && steps_since_exit < kQuickReturn) {
        hold = next_hold;
        next_hold = std::min(next_hold * 2, kMaxHold);
      } else if (!late && ++steps_since_exit >= kQuickReturn) {
        steps_since_exit = kQuickReturn;
        next_hold = kFirstHold;
      }
    }
  }
  if (!skip && screen && ctx.r3.u32 == 2) {
    base[screen + kShowBlendNext] = 0;
    ctx.r3.u64 = 0;
  }
  static std::atomic<int> logged{-1};
  if (logged.exchange(int(skip)) != int(skip)) REXLOG_INFO("ds1: pulo de quadro do jogo {}", skip ? "ligado" : "desligado");
}
