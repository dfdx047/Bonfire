// DS1: o pulo de quadro do proprio jogo. Enderecos do Default.xex do titulo 4E4D083A.
//
// sub_82F94F00(tela, imagem, parametros) troca a imagem e mede o quadro. Atrasado, marca [53] e devolve 2. O ouvinte do
// render (sub_82288140) guarda isso, e o passo seguinte do jogo roda sem desenhar a cena: a troca dele mostra a mistura
// dos dois ultimos quadros ([53]) e ainda espera o prazo da tela. O historico (copia de [40..] para [56..]) impede dois
// pulos seguidos. Assim, abaixo de 30 FPS metade das trocas nao traz imagem nova.
//
// Cada passo do jogo avanca um tempo fixo, desenhado ou nao: sem o pulo ha mais imagens, mas a velocidade do jogo passa a
// ser a das imagens.

#include "generated/ds1/ds1_init.h"

#include <rex/cvar.h>
#include <rex/hook.h>
#include <rex/logging.h>

#include <atomic>

REXCVAR_DEFINE_BOOL(souls_ds1_frame_skip, true, "DS1",
                    "Dark Souls 1 (Xbox 360): true = como no console, um quadro atrasado faz o jogo pular o desenho do "
                    "seguinte; false = desenha todos")
    .lifecycle(rex::cvar::Lifecycle::kHotReload);

REX_HOOK_RAW(sub_82F94F00) {
  constexpr uint32_t kShowBlendNext = 53;
  const uint32_t screen = ctx.r3.u32;
  __imp__sub_82F94F00(ctx, base);
  const bool skip = REXCVAR_GET(souls_ds1_frame_skip);
  if (!skip && screen && ctx.r3.u32 == 2) {
    base[screen + kShowBlendNext] = 0;
    ctx.r3.u64 = 0;
  }
  static std::atomic<int> logged{-1};
  if (logged.exchange(int(skip)) != int(skip)) REXLOG_INFO("ds1: pulo de quadro do jogo {}", skip ? "ligado" : "desligado");
}
