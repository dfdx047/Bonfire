// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#include "ds1_runtime.hpp"

#include "dfd/rt/win32_hle.hpp"
#include "dfd/rt/unicorn_fallback.hpp"

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <string>

void dfd_register_generated_module(dfd::rt::Runtime& rt);

namespace {

void ds1_trap_handler(dfd::rt::X86Context& ctx, uint32_t eip, const char* text) {
    std::fprintf(stderr, "[DS1-TRAP] EIP=0x%08X ESP=0x%08X EAX=0x%08X: %s\n",
                 eip, ctx.esp, ctx.eax, text ? text : "");
    static int trap_hits = 0;
    if (++trap_hits >= 10) {
        std::fprintf(stderr, "[DS1-TRAP] Muitos traps (%d), encerrando diagnostico.\n", trap_hits);
        std::exit(2);
    }
}

} // namespace

int main(int argc, char** argv) {
    // Uso: ds1_pc_host [DARKSOULS.exe] [pasta_do_jogo]. Padrao: DS1_PC_SOURCE ou ./pc_source (raiz do repo).
    const char* env_src = std::getenv("DS1_PC_SOURCE");
    std::string game_dir = (env_src && *env_src) ? env_src : "pc_source";
    std::string exe_path = game_dir + "/DARKSOULS.exe";
    if (argc >= 2) exe_path = argv[1];
    if (argc >= 3) game_dir = argv[2];

    std::fprintf(stderr, "=== Dark Souls: Prepare To Die Edition (DFDRecomp PC -> Native) ===\n");
    std::fprintf(stderr, "EXE: %s\nDIR: %s\n", exe_path.c_str(), game_dir.c_str());

    ds1::set_game_root_dir(game_dir);
    ds1::load_graphics_config_from_ini(game_dir + "/DarkSouls.ini");

    auto& rt = dfd::rt::Runtime::instance();
    rt.set_trap_handler(ds1_trap_handler);

    // 1. Reserva memoria virtual de 4 GB e carrega imagem PE32 do DARKSOULS.exe
    std::string err;
    uint32_t entry_va = 0;
    uint32_t image_base = 0;
    if (!rt.memory().reserve_4gb(err)) {
        std::fprintf(stderr, "[DS1] ERRO reserve_4gb: %s\n", err.c_str());
        return 1;
    }
    if (!rt.memory().load_pe32_image(exe_path, entry_va, image_base, err)) {
        std::fprintf(stderr, "[DS1] ERRO load_pe32_image: %s\n", err.c_str());
        return 1;
    }
    std::fprintf(stderr, "[DS1] PE32 carregado em 0x%08X (host base=%p), EntryPoint=0x%08X\n",
                 image_base, static_cast<void*>(rt.memory().base()), entry_va);
    ds1::set_guest_state_base(rt.memory().base());

    // 2. Inicializa KernelState (heap, TIB, arquivos)
    auto& ks = dfd::rt::KernelState::instance();
    if (!ks.init(rt.memory(), image_base)) {
        std::fprintf(stderr, "[DS1] ERRO KernelState::init\n");
        return 1;
    }
    ks.set_current_dir(game_dir);
    ks.set_path_filter(ds1::redirect_save);

    // 3. Registra APIs HLE base + DS1 (Win32, Steam, FMOD, D3D9)
    dfd::rt::register_win32_hle_apis(rt);
    ds1::register_ds1_win32_apis();
    ds1::register_ds1_steam_apis();
    ds1::register_ds1_fmod_apis();
    ds1::register_ds1_d3d9_apis();
    ds1::register_ds1_ptbr_overlay(game_dir); // so com DS1_PC_PTBR=1 e o pacote presente

    // 4. Registra todas as 64.384 funcoes recompiladas + 328 imports + patch IAT
    dfd_register_generated_module(rt);
    rt.patch_iat_thunks(rt.memory().base());

    // 5. Fallback Unicorn para quaisquer funcoes dinamicas ou nao descobertas
    dfd::rt::UnicornEngineBridge::clear_mapped_regions();
    for (const auto& reg : rt.memory().committed_regions()) {
        dfd::rt::UnicornEngineBridge::register_mapped_region(reg.va, reg.size);
    }
    dfd::rt::UnicornEngineBridge::install_as_runtime_fallback();

    // 6. Aloca pilha principal de 4 MB + TIB para thread principal
    constexpr uint32_t kStackSize = 4u * 1024u * 1024u;
    uint32_t stack_base = rt.memory().alloc_virtual(0x0F000000u, kStackSize);
    uint32_t tib_va = ks.alloc_tib_for_thread(stack_base, kStackSize);
    dfd::rt::UnicornEngineBridge::register_mapped_region(stack_base, kStackSize);
    dfd::rt::UnicornEngineBridge::register_mapped_region(tib_va & ~0xFFFu, 0x10000u);
    dfd::rt::UnicornEngineBridge::register_mapped_region(0x20000000u, 0x04000000u); // heap inicial

    dfd::rt::X86Context ctx{};
    ctx.esp = stack_base + kStackSize - 0x100u;
    ctx.ebp = ctx.esp;
    ctx.fs_base = tib_va;
    // Endereco de retorno sentinela (0xDEAD0000)
    ds1::wr32(rt.memory().base(), ctx.esp, 0xDEAD0000u);

    std::fprintf(stderr, "[DS1] Iniciando execucao em 0x%08X (ESP=0x%08X, FS=0x%08X)...\n",
                 entry_va, ctx.esp, ctx.fs_base);

    if (const char* t = std::getenv("DS1_PC_SELFTEST"); t && *t == '1')
        return ds1::longjmp_selftest(ctx, rt.memory().base()) ? 0 : 1;

    auto fn = rt.lookup_function(entry_va);
    if (!fn) {
        std::fprintf(stderr, "[DS1] ERRO: EntryPoint 0x%08X nao encontrado na tabela!\n", entry_va);
        return 1;
    }

    fn(ctx, rt.memory().base());

    std::fprintf(stderr, "[DS1] Execucao encerrada: EAX=0x%08X, traps=%llu, missing_apis=%llu, fallbacks=%llu\n",
                 ctx.eax,
                 static_cast<unsigned long long>(rt.trap_count()),
                 static_cast<unsigned long long>(rt.missing_api_count()),
                 static_cast<unsigned long long>(rt.fallback_count()));
    return 0;
}
