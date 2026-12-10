// DS2: resolucao de render do proprio jogo (ds2_render_height, por exemplo 540 = 960x540).
// Portado do ds2-sotfs-recomp (GPL-3.0, app/src/ds2_render_size.cpp), reports/02 item 10. So a parte que reduz:
// telas maiores que 1280x720 (mais EDRAM, pool de pos-processamento maior, HUD centralizado) ficaram de fora.
//
// O DS2 ignora o modo de video informado; o tamanho da tela vem da configuracao do renderer dele. A init do jogo
// (sub_8249C7C0) passa o retangulo {0, 0, 1280, 720} a sub_82EF1698, e sub_82EF47E0 copia o descritor do renderer
// (1280x720 no construtor padrao sub_82EF0160, largura em +4 e altura em +8). Reescrever os dois antes das originais
// faz todo alvo do tamanho da tela seguir junto (cor e profundidade principais, back e front buffer, a cadeia de
// pos-processamento de 1/2, 1/4 e 1/8), e o jogo monta HUD e menus para o tamanho novo. sub_82EF0F20 guarda o
// retangulo da app (lido pelo fade de tela), corrigido depois da chamada.
//
// Diferente do draw_resolution_percent do SDK (o host desenha menos pixels, mas o jogo continua resolvendo e copiando
// alvos de 1280x720), aqui o proprio jogo trabalha em 960x540: menos EDRAM, resolves e pos-processamento menores. No
// Thor deles (Turnip) 540p custou 17% menos ciclos de GPU por quadro.

#include "generated/ds2/ds2_init.h"

#include <rex/cvar.h>
#include <rex/hook.h>
#include <rex/logging.h>

#include <cstdint>
#include <cstring>

REXCVAR_DEFINE_INT32(ds2_render_height, 0, "DS2",
                     "Altura da tela do proprio jogo (0 = 720 do console; 540 = 960x540). No maximo os pixels do "
                     "console. Vale no proximo boot")
    .range(0, 720);
REXCVAR_DEFINE_INT32(ds2_render_width, 0, "DS2",
                     "Largura da tela do proprio jogo (0 = 16:9 de ds2_render_height). Vale no proximo boot")
    .range(0, 1280);

namespace {
constexpr uint32_t kConsoleWidth = 1280;
constexpr uint32_t kConsoleHeight = 720;

inline uint32_t Load32(const uint8_t* base, uint32_t addr) {
  uint32_t v;
  std::memcpy(&v, base + addr, 4);
  return __builtin_bswap32(v);
}

inline void Store32(uint8_t* base, uint32_t addr, uint32_t value) {
  value = __builtin_bswap32(value);
  std::memcpy(base + addr, &value, 4);
}

// Tamanho pedido (largura multipla de 16, altura de 4), ou 0x0 para o do console.
void WantedScreen(uint32_t& width, uint32_t& height) {
  const int32_t h = REXCVAR_GET(ds2_render_height), w = REXCVAR_GET(ds2_render_width);
  height = h > 0 ? uint32_t(h) & ~3u : kConsoleHeight;
  width = w > 0 ? (uint32_t(w) + 15) & ~15u : ((height * 16 / 9) + 15) & ~15u;
  if (width == kConsoleWidth && height == kConsoleHeight) {
    width = height = 0;
  } else if (height < 360 || width < 480 || uint64_t(width) * height > uint64_t(kConsoleWidth) * kConsoleHeight) {
    static bool warned = false;
    if (!warned) {
      warned = true;
      REXLOG_WARN("ds2 render size: {}x{} fora da faixa (360p ate os pixels de 1280x720); fica 1280x720", width,
                  height);
    }
    width = height = 0;
  }
}

// Um par {largura, altura} em addr que seja o 1280x720 do console vira o tamanho pedido.
void Resize(uint8_t* base, uint32_t addr, const char* what) {
  uint32_t width, height;
  WantedScreen(width, height);
  if (!width || !addr) return;
  if (Load32(base, addr) != kConsoleWidth || Load32(base, addr + 4) != kConsoleHeight) {
    REXLOG_INFO("ds2 render size: {} em {:08X} e {}x{}, nao mexido", what, addr, Load32(base, addr),
                Load32(base, addr + 4));
    return;
  }
  Store32(base, addr, width);
  Store32(base, addr + 4, height);
  REXLOG_INFO("ds2 render size: {} em {:08X} 1280x720 -> {}x{}", what, addr, width, height);
}
}  // namespace

// sub_82EF1698(renderer, rect): a init do jogo passa o retangulo da tela {0, 0, 1280, 720, 0}.
REX_HOOK_RAW(sub_82EF1698) {
  Resize(base, ctx.r4.u32 + 8, "screen rect");
  __imp__sub_82EF1698(ctx, base);
}

// sub_82EF0F20(app, ...): grava o retangulo da app {0, 0, w, h} em app+20 (lido pelo fade de tela, um quad preto do
// tamanho do retangulo). Corrigido depois da chamada.
REX_HOOK_RAW(sub_82EF0F20) {
  const uint32_t app = ctx.r3.u32;
  __imp__sub_82EF0F20(ctx, base);
  Resize(base, app + 28, "app screen rect");
}

// sub_82EF47E0(renderer, descriptor): copia o descritor de 32 bytes (largura +4, altura +8) e arredonda para
// multiplos de 4.
REX_HOOK_RAW(sub_82EF47E0) {
  Resize(base, ctx.r4.u32 + 4, "descriptor");
  __imp__sub_82EF47E0(ctx, base);
}
