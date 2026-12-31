// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

// DS1: resolucao de render do proprio jogo (ds1_render_height, por exemplo 540 = tela 960x540).
// RASCUNHO, nao testado e fora do CMakeLists. Modelado em ds2_render_size.cpp. Enderecos do default.xex
// (USA, Rev 1, SHA-1 50a6d16f...).
//
// O DS1 nao tem um descritor unico como o do DS2. Ele usa duas camadas de tamanho:
//
//  1. Saida (back buffer, 1280x720). sub_82217860 (init grafica) monta na pilha o descritor do sistema grafico
//     (construtor padrao sub_827DB688: 640x480 em +88/+92) e grava 1280x720 em +88/+92 com li (0x8221797C/0x82217984).
//     sub_8221BBA0(obj, desc) leva o descritor ate sub_827E5570, que chama sub_82F8D1A8(renderer, desc+88).
//     Ali, sub_82F8AFB0 copia desc+88/+92 para BackBufferWidth/Height dos parametros de apresentacao, chama
//     Direct3D_CreateDevice (sub_82695500) e cria a profundidade principal do mesmo tamanho (sub_826DF1E0, w=0(r24),
//     h=4(r24)). Depois, sub_8221A248 cria um alvo fixo de 1280x720 (sub_827D5B10(dev+4, 1280, 720, 47, 1, 0) em
//     0x8221A5B4, guardado em renderer+1764).
//
//  2. Cena 3D (1024x720 no console, esticada para 1280 na saida). Um bloco em .data, so com leitores e sem nenhuma
//     escrita no codigo:
//       0x830E5BB4 int 1024   0x830E5BB8 int 720   0x830E5BBC float 1024.0   0x830E5BC0 float 720.0
//       0x830E5BC4 int 512    0x830E5BC8 int 360   0x830E5BCC float 512.0    0x830E5BD0 float 360.0
//     sub_8227FD88 (gerente de alvos da cena, chamado uma vez via sub_8221A248 -> sub_822181D8) cria todos os alvos
//     do tamanho da cena a partir de 0x830E5BB4/B8: cor e profundidade principais (W x H), a cadeia de 1/2 (srawi 1),
//     1/4 (srawi 2) e 1/8 (srawi 3), e calcula os deslocamentos de EDRAM com esses valores.
//     Inicializadores estaticos (sub_8307A360 e sub_8307A378, rodam no CRT antes do main) copiam 512/360 para
//     0x831DC290/0x831DC294, lidos por sub_82320240 (alvo de meia resolucao da cena) e sub_82319530 (constante de
//     shader {w, h, 1/w, 1/h}). sub_82422C88 (consulta de oclusao, flare) le os floats 0x830E5BBC/C0 em tempo de
//     execucao e divide pelo espaco virtual de 1280x720, entao continua certo com a cena reduzida.
//
// HUD e menus desenham num espaco virtual fixo de 1280x720 (projecao ortografica de sub_822630B0 com as constantes
// float 0x820028E0 = {1280.0, 720.0}), entao acompanham o tamanho do alvo sem mudanca.
//
// Por padrao a cena mantem a proporcao do console (1024/1280 = 4/5 da largura da saida): 960x540 na saida vira cena de
// 768x540. ds1_scene_width troca isso, por exemplo 960 para a cena ter o mesmo tamanho da saida (pixel quadrado).

#include "generated/ds1/ds1_init.h"

#include <rex/cvar.h>
#include <rex/hook.h>
#include <rex/logging.h>

#include <cstdint>
#include <cstring>

REXCVAR_DEFINE_INT32(ds1_render_height, 0, "DS1",
                     "Altura da tela do proprio jogo (0 = 720 do console; 540 = 960x540). No maximo os pixels do "
                     "console. Vale no proximo boot")
    .range(0, 720);
REXCVAR_DEFINE_INT32(ds1_render_width, 0, "DS1",
                     "Largura da tela do proprio jogo (0 = 16:9 de ds1_render_height). Vale no proximo boot")
    .range(0, 1280);
// TODO: cvar extra, so para testar nos aparelhos; pode sair se a proporcao do console bastar.
REXCVAR_DEFINE_INT32(ds1_scene_width, 0, "DS1",
                     "Largura da cena 3D (0 = 4/5 da largura da tela, como os 1024 de 1280 do console). A altura e a "
                     "da tela. No maximo os pixels de 1024x720. Vale no proximo boot")
    .range(0, 1280);

namespace {
constexpr uint32_t kConsoleWidth = 1280;
constexpr uint32_t kConsoleHeight = 720;
constexpr uint32_t kConsoleSceneWidth = 1024;
constexpr uint32_t kConsoleSceneHeight = 720;

// Bloco de tamanho da cena em .data (ver o comentario do topo).
constexpr uint32_t kSceneSize = 0x830E5BB4;      // int w, int h
constexpr uint32_t kSceneSizeF = 0x830E5BBC;     // float w, float h
constexpr uint32_t kSceneHalf = 0x830E5BC4;      // int w/2, int h/2
constexpr uint32_t kSceneHalfF = 0x830E5BCC;     // float w/2, float h/2
constexpr uint32_t kSceneHalfCopy = 0x831DC290;  // int w/2, int h/2 (copia dos inicializadores estaticos)

inline uint32_t Load32(const uint8_t* base, uint32_t addr) {
  uint32_t v;
  std::memcpy(&v, base + addr, 4);
  return __builtin_bswap32(v);
}

inline void Store32(uint8_t* base, uint32_t addr, uint32_t value) {
  value = __builtin_bswap32(value);
  std::memcpy(base + addr, &value, 4);
}

inline uint32_t FloatBits(float f) {
  uint32_t v;
  std::memcpy(&v, &f, 4);
  return v;
}

// Tamanho de saida pedido (largura multipla de 16, altura de 4), ou 0x0 para o do console.
void WantedScreen(uint32_t& width, uint32_t& height) {
  const int32_t h = REXCVAR_GET(ds1_render_height), w = REXCVAR_GET(ds1_render_width);
  height = h > 0 ? uint32_t(h) & ~3u : kConsoleHeight;
  width = w > 0 ? (uint32_t(w) + 15) & ~15u : ((height * 16 / 9) + 15) & ~15u;
  if (width == kConsoleWidth && height == kConsoleHeight) {
    width = height = 0;
  } else if (height < 360 || width < 480 || uint64_t(width) * height > uint64_t(kConsoleWidth) * kConsoleHeight) {
    static bool warned = false;
    if (!warned) {
      warned = true;
      REXLOG_WARN("ds1 render size: {}x{} fora da faixa (360p ate os pixels de 1280x720); fica 1280x720", width,
                  height);
    }
    width = height = 0;
  }
}

// Tamanho da cena 3D pedido, ou 0x0 para os 1024x720 do console.
void WantedScene(uint32_t& width, uint32_t& height) {
  uint32_t screen_w, screen_h;
  WantedScreen(screen_w, screen_h);
  if (!screen_w) {
    screen_w = kConsoleWidth;
    screen_h = kConsoleHeight;
  }
  const int32_t sw = REXCVAR_GET(ds1_scene_width);
  height = screen_h;
  width = sw > 0 ? (uint32_t(sw) + 15) & ~15u : ((screen_w * kConsoleSceneWidth / kConsoleWidth) + 15) & ~15u;
  if (width == kConsoleSceneWidth && height == kConsoleSceneHeight) {
    width = height = 0;
  } else if (width < 384 ||
             uint64_t(width) * height > uint64_t(kConsoleSceneWidth) * kConsoleSceneHeight) {
    // Mais pixels que o console nao cabe nas contas de EDRAM do gerente de alvos (sub_8227FD88).
    REXLOG_WARN("ds1 render size: cena {}x{} fora da faixa (ate os pixels de 1024x720); fica 4/5 da tela", width,
                height);
    width = ((screen_w * kConsoleSceneWidth / kConsoleWidth) + 15) & ~15u;
    if (width == kConsoleSceneWidth && height == kConsoleSceneHeight) width = height = 0;
  }
}

// Um par {largura, altura} em addr igual a {from_w, from_h} vira {to_w, to_h}.
bool ResizePair(uint8_t* base, uint32_t addr, uint32_t from_w, uint32_t from_h, uint32_t to_w, uint32_t to_h,
                const char* what) {
  if (Load32(base, addr) != from_w || Load32(base, addr + 4) != from_h) {
    REXLOG_INFO("ds1 render size: {} em {:08X} e {}x{}, nao mexido", what, addr, Load32(base, addr),
                Load32(base, addr + 4));
    return false;
  }
  Store32(base, addr, to_w);
  Store32(base, addr + 4, to_h);
  REXLOG_INFO("ds1 render size: {} em {:08X} {}x{} -> {}x{}", what, addr, from_w, from_h, to_w, to_h);
  return true;
}

// O mesmo para um par de floats.
bool ResizePairF(uint8_t* base, uint32_t addr, float from_w, float from_h, float to_w, float to_h, const char* what) {
  if (Load32(base, addr) != FloatBits(from_w) || Load32(base, addr + 4) != FloatBits(from_h)) {
    REXLOG_INFO("ds1 render size: {} em {:08X} nao e {}x{}, nao mexido", what, addr, from_w, from_h);
    return false;
  }
  Store32(base, addr, FloatBits(to_w));
  Store32(base, addr + 4, FloatBits(to_h));
  REXLOG_INFO("ds1 render size: {} em {:08X} {}x{} -> {}x{}", what, addr, from_w, from_h, to_w, to_h);
  return true;
}

// Reescreve o bloco de tamanho da cena. Precisa rodar antes de sub_8227FD88 (criado dentro de sub_8221A248, depois
// de sub_8221BBA0) e de sub_82320240; os inicializadores estaticos que copiam a metade ja rodaram no CRT.
void ResizeScene(uint8_t* base) {
  static bool done = false;
  if (done) return;
  done = true;
  uint32_t w, h;
  WantedScene(w, h);
  if (!w) return;
  const uint32_t hw = w / 2, hh = h / 2;  // 1024/2 e 720/2 no console
  ResizePair(base, kSceneSize, kConsoleSceneWidth, kConsoleSceneHeight, w, h, "scene size");
  ResizePairF(base, kSceneSizeF, 1024.0f, 720.0f, float(w), float(h), "scene size (float)");
  ResizePair(base, kSceneHalf, 512, 360, hw, hh, "scene half size");
  ResizePairF(base, kSceneHalfF, 512.0f, 360.0f, float(hw), float(hh), "scene half size (float)");
  ResizePair(base, kSceneHalfCopy, 512, 360, hw, hh, "scene half size (copy)");
}
}  // namespace

// sub_8221BBA0(obj, desc): construtor do sistema grafico, chamado so por sub_82217860 (0x82217A68) com o descritor
// da pilha (r1+112). desc+88/+92 = 1280x720 viram BackBufferWidth/Height (sub_82F8AFB0) e o tamanho da profundidade
// principal (sub_82F8D1A8). Tambem e o primeiro ponto antes do gerente de alvos da cena, entao o bloco da cena e
// reescrito aqui.
REX_HOOK_RAW(sub_8221BBA0) {
  uint32_t width, height;
  WantedScreen(width, height);
  if (width) ResizePair(base, ctx.r4.u32 + 88, kConsoleWidth, kConsoleHeight, width, height, "present params");
  ResizeScene(base);
  __imp__sub_8221BBA0(ctx, base);
}

// sub_827D5B10(dev+4, w, h, fmt, levels, ext): enfileira a criacao de um alvo. Quatro chamadas, todas de init:
// tres em sub_8227FD88 (sombra 2048x2048 e duas do tamanho da cena, lido dos globais ja reescritos) e uma em
// sub_8221A248 (0x8221A5BC) com 1280x720 fixo, fmt 47, guardado em renderer+1764. So o par 1280x720 muda; a cena
// nunca chega a 1280x720 (WantedScene limita aos pixels de 1024x720).
// TODO: confirmar no aparelho para que serve o alvo de renderer+1764 (captura da tela ou fundo de menu?).
REX_HOOK_RAW(sub_827D5B10) {
  if (ctx.r4.u32 == kConsoleWidth && ctx.r5.u32 == kConsoleHeight) {
    uint32_t width, height;
    WantedScreen(width, height);
    if (width) {
      REXLOG_INFO("ds1 render size: alvo fixo 1280x720 (fmt {}) -> {}x{}", ctx.r6.u32, width, height);
      ctx.r4.u64 = width;
      ctx.r5.u64 = height;
    }
  }
  __imp__sub_827D5B10(ctx, base);
}

// Nao preciso: sub_826FCCC8 (construtor do renderer) grava {0, 0, 1280, 720} e 1280.0/720.0 como espaco virtual do
// 2D. Com a tela em 960x540 (Odin 3, 10/12/2026) o HUD, os menus e a tela de titulo saem no lugar e inteiros, entao
// esse retangulo e o espaco virtual e fica como esta.

// Nao mexidos de proposito:
// - sub_82238EB0 (0x82238F68): monta {1280, 720, ...} para sub_829D7578, aparentemente o player de video (abre um
//   arquivo antes). O video e uma textura de origem, amostrada para a tela. TODO: conferir os filmes com a tela menor.
// - sub_8269EBC8: VdQueryVideoMode/VdSetDisplayModeOverride (1280 ou 1920 de scanout). E o modo de saida do
//   console, nao o tamanho de render.
// - sub_8227FD88 cria tres superficies de EDRAM com largura fixa de 480 (0x82280188, 0x8228022C, 0x82280588; gerente
//   +60, +64, +108) e altura alinhada a 32 da cena (r20). Seguem a altura da cena; a largura 480 nao muda.
//   TODO: confirmar para que servem e que nao supoem cena de 1024 de largura (com cena abaixo de 480, por exemplo
//   saida de 480x270, ficariam mais largas que a cena).
