// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#pragma once
#include <filesystem>
#include <string>
#include <utility>
#include <vector>

#include "dfd/rt/context.hpp"
#include "dfd/rt/runtime.hpp"
#include "dfd/rt/kernel.hpp"
#include "dfd/rt/heap.hpp"

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>

namespace ds1 {

using dfd::rt::X86Context;

// Helpers de acesso a memoria guest (x86 32-bit little-endian)
inline uint32_t rd32(uint8_t* base, uint32_t va) {
    uint32_t v = 0;
    std::memcpy(&v, base + va, 4);
    return v;
}
inline uint16_t rd16(uint8_t* base, uint32_t va) {
    uint16_t v = 0;
    std::memcpy(&v, base + va, 2);
    return v;
}
inline uint8_t rd8(uint8_t* base, uint32_t va) {
    return base[va];
}
inline void wr32(uint8_t* base, uint32_t va, uint32_t v) {
    std::memcpy(base + va, &v, 4);
}
inline void wr16(uint8_t* base, uint32_t va, uint16_t v) {
    std::memcpy(base + va, &v, 2);
}
inline void wr64(uint8_t* base, uint32_t va, uint64_t v) {
    std::memcpy(base + va, &v, 8);
}

// Argumento i (0-based) na pilha Win32 logo apos CALL (esp+0 = retaddr, esp+4 = arg0)
inline uint32_t arg(X86Context& ctx, uint8_t* base, uint32_t idx) {
    return rd32(base, ctx.esp + 4u + idx * 4u);
}

// Retorno stdcall (desempilha retaddr + n_args*4)
inline void ret_stdcall(X86Context& ctx, uint32_t n_args, uint32_t retval) {
    ctx.eax = retval;
    ctx.esp += 4u + n_args * 4u;
}

// Retorno cdecl (desempilha apenas retaddr)
inline void ret_cdecl(X86Context& ctx, uint32_t retval) {
    ctx.eax = retval;
    ctx.esp += 4u;
}

// Retorno thiscall (ECX = this, desempilha retaddr + n_stack_args*4)
inline void ret_thiscall(X86Context& ctx, uint32_t n_stack_args, uint32_t retval) {
    ctx.eax = retval;
    ctx.esp += 4u + n_stack_args * 4u;
}

// Conversao UTF-16LE guest <-> UTF-8 host
std::string read_cstr(uint8_t* base, uint32_t va, size_t max_len = 4096);
std::string read_wstr(uint8_t* base, uint32_t va, size_t max_chars = 2048);
uint32_t write_cstr(uint8_t* base, uint32_t va, uint32_t cap, const std::string& s);
uint32_t write_wstr(uint8_t* base, uint32_t va, uint32_t cap_wchars, const std::string& s);

// Resolucao de caminho Windows -> pasta do jogo no host/Android
std::string resolve_game_path(const std::string& win_path);
void set_game_root_dir(const std::string& dir);
const std::string& get_game_root_dir();
// Copias do save feitas pelo save_guard; fora de saves/ para nao entrar no exportar/importar do launcher.
std::string save_copies_dir();
std::string save_dir();
std::filesystem::path redirect_save(const std::filesystem::path& p); // .sl2 solto na raiz do jogo -> save_dir()

// Alocador de thunks COM sinteticos (0x7E000000..0x7EFFFFFF)
// Permite criar vtables C++ na memoria guest que despacham direto para funcoes C++ host!
using ComHandlerFn = void (*)(X86Context& ctx, uint8_t* base, uint32_t method_id);
uint32_t alloc_com_vtable(uint8_t* base, uint32_t num_methods, ComHandlerFn handler, uint32_t base_method_id);
uint32_t alloc_com_object(uint8_t* base, uint32_t vtable_va, uint32_t extra_bytes = 0);
bool dispatch_com_thunk(X86Context& ctx, uint8_t* base, uint32_t target_va);

// Logs de diagnostico [DS1-...] (DS1_PC_DEBUG=1 / "Log de depuracao" no launcher). Erros sempre saem.
extern bool g_ds1_debug;
#define DS1_DLOG(...) do { if (::ds1::g_ds1_debug) std::fprintf(stderr, __VA_ARGS__); } while (0)

// Configuracoes graficas sincronizadas com DarkSouls.ini e Launcher
struct Ds1GraphicsConfig {
    int width = 1280;
    int height = 720;
    int fps_cap = 60;          // limite de FPS do launcher (DS1_PC_FPS_CAP), nao vem do INI
    int refresh_rate = 60;     // RefreshRate do modo de tela cheia (DarkSouls.ini)
    bool unlock_fps = true;
    bool antialiasing = false;
    bool motion_blur = false;
    bool fullscreen = true;
    bool vsync = false;
};
Ds1GraphicsConfig& graphics_config();
void load_graphics_config_from_ini(const std::string& ini_path);
// Substitui so a secao `section` do INI (semantica de WritePrivateProfileSectionW), mantendo o resto.
void ini_replace_section(const std::string& ini_path, const std::string& section,
                         const std::vector<std::pair<std::string, std::string>>& entries);
// Le uma chave do INI; devolve false se nao existir.
bool ini_get_value(const std::string& ini_path, const std::string& section, const std::string& key,
                   std::string& out);

// Registro de todos os subsistemas HLE do DS1 PC
void register_ds1_win32_apis();
void register_ds1_steam_apis();
void register_ds1_fmod_apis();
// Som do jogo: silencio com o app em segundo plano; volume do launcher, 0 a 100. Qualquer thread.
void set_audio(bool paused, int volume_percent);
// DS1_PC_SELFTEST=1: testa o setjmp/longjmp com as funcoes da Lua do jogo, antes do EntryPoint (ds1_selftest.cpp).
bool longjmp_selftest(X86Context& ctx, uint8_t* base);
void register_ds1_d3d9_apis();
void register_ds1_extra_functions();

// Pacote PT-BR opcional (ds1_ptbr_overlay.cpp): com DS1_PC_PTBR=1 e a pasta do pacote presente, sobrepoe
// arquivos dos dvdbnd*.bdt sem alterar o disco. Chamar depois de register_ds1_win32_apis().
bool init_ptbr_overlay(const std::string& game_dir);
void register_ds1_ptbr_overlay(const std::string& game_dir);

// Estado de controle do jogador (ds1_game_state.cpp), para a troca automatica do layout de toque.
// set_guest_state_base: base host da memoria guest, depois do load_pe32_image (nullptr = indisponivel).
// play_control_state: -1 = guest nao carregado, 0 = menu/cutscene/morto/carregando, 1 = gameplay livre.
void set_guest_state_base(uint8_t* base);
int play_control_state();
std::string debug_play_state();

// Configuracao da janela nativa (Android ANativeWindow* ou Linux headless)
void set_native_window(void* window, int width, int height);
void update_gamepad_state(uint16_t buttons, uint8_t lt, uint8_t rt, int16_t lx, int16_t ly, int16_t rx, int16_t ry);
void enqueue_win_char(uint16_t ch);
uint64_t present_count();

} // namespace ds1
