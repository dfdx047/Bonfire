// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#ifdef __ANDROID__

#include "ds1_exe_check.hpp"
#include "ds1_runtime.hpp"
#include "ds1_save_guard.hpp"
#include "dfd/rt/env.hpp"
#include "dfd/rt/win32_hle.hpp"

#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>

#include <atomic>
#include <cstdio>
#include <cstdlib>
#include <mutex>
#include <string>

#define ALOGI(...) __android_log_print(ANDROID_LOG_INFO,  "DS1PC", __VA_ARGS__)
#define ALOGE(...) __android_log_print(ANDROID_LOG_ERROR, "DS1PC", __VA_ARGS__)

void dfd_register_generated_module(dfd::rt::Runtime& rt);
extern "C" int ds1pc_play_control_state();

namespace {

std::mutex g_anw_mtx; // UI (surfaceDestroyed) e ds1-pc-main (primeira janela)
ANativeWindow* g_anw = nullptr;
std::atomic<uint32_t> g_trap_logs{0};

void android_trap_handler(dfd::rt::X86Context& ctx, uint32_t eip, const char* text) {
    uint32_t n = g_trap_logs.fetch_add(1, std::memory_order_relaxed);
    if (n < 40) {
        auto* base = dfd::rt::Runtime::instance().memory().base();
        uint32_t ret_va = (base && ctx.esp >= 0x1000u) ? ds1::rd32(base, ctx.esp) : 0;
        ALOGE("[DS1-TRAP #%u] target=0x%08X from=0x%08X ret=0x%08X ESP=0x%08X EAX=0x%08X: %s",
              n, eip, ctx.eip_atual, ret_va, ctx.esp, ctx.eax, text ? text : "");
    }
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_PcGameActivity_nativeSetSurface(
    JNIEnv* env, jclass, jobject surface, jint width, jint height) {
    std::lock_guard<std::mutex> lk(g_anw_mtx);
    ANativeWindow* old = g_anw;
    g_anw = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    ALOGI("nativeSetSurface: %p (%dx%d)", static_cast<void*>(g_anw), width, height);
    ds1::set_native_window(g_anw, width, height);
    if (old) ANativeWindow_release(old);
}

JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_PcGameActivity_nativeClearSurface(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lk(g_anw_mtx);
    if (g_anw) {
        // So volta com a apresentacao parada: o Android destroi a janela logo depois.
        ds1::set_native_window(nullptr, 0, 0);
        ANativeWindow_release(g_anw);
        g_anw = nullptr;
    }
}

JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_PcGameActivity_nativeUpdateGamepad(
    JNIEnv*, jclass, jint buttons, jint lt, jint rt, jint lx, jint ly, jint rx, jint ry) {
    ds1::update_gamepad_state(
        static_cast<uint16_t>(buttons),
        static_cast<uint8_t>(lt),
        static_cast<uint8_t>(rt),
        static_cast<int16_t>(lx),
        static_cast<int16_t>(ly),
        static_cast<int16_t>(rx),
        static_cast<int16_t>(ry));
}

JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_PcGameActivity_nativeSendChar(JNIEnv*, jclass, jint ch) {
    ds1::enqueue_win_char(static_cast<uint16_t>(ch));
}

// Troca automatica A·MENU <-> COMB do overlay de toque (GameOverlay.kt): -1 = jogo ainda nao carregado,
// 0 = menu/cutscene/morto/carregando, 1 = gameplay livre. Le a memoria guest de forma segura (ds1_game_state.cpp).
JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_PcGameActivity_nativeSetAudio(JNIEnv*, jclass, jboolean paused, jint volume) {
    ds1::set_audio(paused == JNI_TRUE, volume);
}

JNIEXPORT jlong JNICALL
Java_com_dfdx047_bonfire_game_PcGameActivity_nativeFrames(JNIEnv*, jclass) {
    return static_cast<jlong>(ds1::present_count());
}

JNIEXPORT jint JNICALL
Java_com_dfdx047_bonfire_game_PcGameActivity_nativePlayControlState(JNIEnv*, jclass) {
    return static_cast<jint>(ds1pc_play_control_state());
}

JNIEXPORT jstring JNICALL
Java_com_dfdx047_bonfire_game_PcGameActivity_nativeDebugPlayState(JNIEnv* env, jclass) {
    return env->NewStringUTF(ds1::debug_play_state().c_str());
}

// Devolve null quando o jogo rodou e saiu, ou o codigo da causa (ds1_exe_check.hpp, "memory" ou "runtime").
JNIEXPORT jstring JNICALL
Java_com_dfdx047_bonfire_game_PcGameActivity_nativeStartDs1Pc(
    JNIEnv* env, jclass, jstring jExePath, jstring jGameDir, jint width, jint height, jint fpsCap) {
    const char* exe_c = env->GetStringUTFChars(jExePath, nullptr);
    const char* dir_c = env->GetStringUTFChars(jGameDir, nullptr);
    std::string exe_path = exe_c ? exe_c : "";
    std::string game_dir = dir_c ? dir_c : "";
    if (exe_c) env->ReleaseStringUTFChars(jExePath, exe_c);
    if (dir_c) env->ReleaseStringUTFChars(jGameDir, dir_c);

    // Redireciona stderr para o arquivo de log da sessao PC se DFD_LOG_FILE estiver definido
    if (const char* log_file = std::getenv("DFD_LOG_FILE"); log_file && log_file[0]) {
        std::freopen(log_file, "w", stderr);
        std::setvbuf(stderr, nullptr, _IONBF, 0);
    }

    ALOGI("=== Iniciando Dark Souls 1 PC (DFDRecomp ARM64) ===");
    ALOGI("EXE: %s | DIR: %s | %dx%d @ %d FPS", exe_path.c_str(), game_dir.c_str(), width, height, fpsCap);
    std::fprintf(stderr, "=== Dark Souls 1 PC (DFDRecomp ARM64) ===\nEXE=%s\nDIR=%s\n%dx%d@%d\n",
                 exe_path.c_str(), game_dir.c_str(), width, height, fpsCap);

    if (const char* dbg = std::getenv("DS1_PC_DEBUG"); dbg && dbg[0] == '1') {
        ds1::g_ds1_debug = true;
        // Diagnostico do runtime DFDRecomp ([DFD-THREAD-*], [DFD-READ], [DFD-SLEEPEX]) so com o log de depuracao.
        setenv("DFD_LOG_LEVEL", "2", 0);
        dfd::rt::RuntimeConfig::reload_from_env();
    }
    ds1::set_game_root_dir(game_dir);
    ds1::load_graphics_config_from_ini(game_dir + "/DarkSouls.ini");
    if (const char* vs = std::getenv("DS1_PC_VSYNC"); vs && vs[0]) ds1::graphics_config().vsync = (vs[0] == '1');
    if (width >= 320) ds1::graphics_config().width = width;
    if (height >= 240) ds1::graphics_config().height = height;
    if (fpsCap >= 15) ds1::graphics_config().fps_cap = fpsCap;
    if (const char* env_unlock = std::getenv("DS1_PC_UNLOCK_FPS"); env_unlock && env_unlock[0]) {
        if (std::strcmp(env_unlock, "0") == 0) {
            ds1::graphics_config().unlock_fps = false;
            ds1::graphics_config().fps_cap = 30;
        } else {
            ds1::graphics_config().unlock_fps = true;
        }
    } else {
        ds1::graphics_config().unlock_fps = (ds1::graphics_config().fps_cap > 30);
    }
    if (const char* env_cap = std::getenv("DS1_PC_FPS_CAP"); env_cap && env_cap[0]) {
        int cap = std::atoi(env_cap);
        if (cap >= 15) {
            ds1::graphics_config().fps_cap = ds1::graphics_config().unlock_fps ? cap : 30;
        }
    }
    ALOGI("Config grafica: %dx%d unlock_fps=%d fps_cap=%d",
          ds1::graphics_config().width, ds1::graphics_config().height,
          ds1::graphics_config().unlock_fps ? 1 : 0, ds1::graphics_config().fps_cap);
    std::fprintf(stderr, "[DS1-CFG] %dx%d unlock_fps=%d fps_cap=%d\n",
                 ds1::graphics_config().width, ds1::graphics_config().height,
                 ds1::graphics_config().unlock_fps ? 1 : 0, ds1::graphics_config().fps_cap);

    auto fail = [env](const char* code) { return env->NewStringUTF(code); };
    std::string exe_detail;
    const std::string exe_error = ds1::check_exe(exe_path, exe_detail);
    std::fprintf(stderr, "[DS1-EXE] %s: %s\n", exe_error.empty() ? "ok" : exe_error.c_str(), exe_detail.c_str());
    if (!exe_error.empty()) {
        ALOGE("DARKSOULS.exe recusado (%s): %s", exe_error.c_str(), exe_detail.c_str());
        return fail(exe_error.c_str());
    }
    for (const std::string& save : {game_dir + "/DRAKS0005.sl2", ds1::save_dir() + "/DRAKS0005.sl2"}) {
        ds1::save_guard::restore_if_broken(save, ds1::save_copies_dir());
    }

    auto& rt = dfd::rt::Runtime::instance();
    rt.set_trap_handler(android_trap_handler);

    std::string err;
    uint32_t entry_va = 0;
    uint32_t image_base = 0;
    if (!rt.memory().reserve_4gb(err)) {
        ALOGE("ERRO reserve_4gb: %s", err.c_str());
        std::fprintf(stderr, "[DS1] ERRO reserve_4gb: %s\n", err.c_str());
        return fail("memory");
    }
    if (!rt.memory().load_pe32_image(exe_path, entry_va, image_base, err)) {
        ALOGE("ERRO load_pe32_image: %s", err.c_str());
        std::fprintf(stderr, "[DS1] ERRO load_pe32_image: %s\n", err.c_str());
        return fail("exe_not_pe");
    }
    ALOGI("PE32 carregado em 0x%08X (host base=%p), EntryPoint=0x%08X",
          image_base, static_cast<void*>(rt.memory().base()), entry_va);
    ds1::set_guest_state_base(rt.memory().base());

    auto& ks = dfd::rt::KernelState::instance();
    if (!ks.init(rt.memory(), image_base)) {
        ALOGE("ERRO KernelState::init");
        return fail("runtime");
    }
    ks.set_current_dir(game_dir);
    ks.set_path_filter(ds1::redirect_save);

    dfd::rt::register_win32_hle_apis(rt);
    ds1::register_ds1_win32_apis();
    ds1::register_ds1_steam_apis();
    ds1::register_ds1_fmod_apis();
    ds1::register_ds1_d3d9_apis();
    ds1::register_ds1_ptbr_overlay(game_dir); // so com DS1_PC_PTBR=1 e o pacote presente

    dfd_register_generated_module(rt);
    ds1::register_ds1_extra_functions();
    rt.patch_iat_thunks(rt.memory().base());

    constexpr uint32_t kStackSize = 4u * 1024u * 1024u;
    uint32_t stack_base = rt.memory().alloc_virtual(0x0F000000u, kStackSize);
    uint32_t tib_va = ks.alloc_tib_for_thread(stack_base, kStackSize);

    dfd::rt::X86Context ctx{};
    ctx.esp = stack_base + kStackSize - 0x100u;
    ctx.ebp = ctx.esp;
    ctx.fs_base = tib_va;
    ds1::wr32(rt.memory().base(), ctx.esp, 0xDEAD0000u);

    if (const char* t = std::getenv("DS1_PC_SELFTEST"); t && *t == '1') ds1::longjmp_selftest(ctx, rt.memory().base());

    auto fn = rt.lookup_function(entry_va);
    if (!fn) {
        ALOGE("ERRO: EntryPoint 0x%08X nao encontrado!", entry_va);
        return fail("exe_version");
    }

    ALOGI("Executando DARKSOULS.exe @ 0x%08X...", entry_va);
    fn(ctx, rt.memory().base());
    ds1::set_guest_state_base(nullptr); // o overlay volta a receber -1 (jogo encerrado)
    ALOGI("DARKSOULS.exe encerrou: EAX=0x%08X traps=%llu missing=%llu",
          ctx.eax,
          static_cast<unsigned long long>(rt.trap_count()),
          static_cast<unsigned long long>(rt.missing_api_count()));
    ds1::save_guard::flush();
    return nullptr;
}

} // extern "C"

#endif // __ANDROID__
