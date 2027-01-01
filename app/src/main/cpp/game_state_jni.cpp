// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#include <jni.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <mutex>
#include <string>
#include <vector>

#include <rex/audio/audio_system.h>
#include <rex/audio/downmix.h>
#include <rex/cvar.h>
#include <rex/logging/macros.h>
#include <rex/memory.h>
#include <rex/perf/frame_rate.h>
#include <rex/runtime.h>

// rex/ui/vulkan/instance.h (librexruntime.so); o cabecalho inteiro puxa o RenderDoc.
namespace rex::ui::vulkan {
void AllowGpuPowerControl(bool allow);
}

extern std::atomic<bool> g_souls_pause;
extern std::mutex g_souls_pause_mu;
extern std::condition_variable g_souls_pause_cv;
extern std::atomic<uint64_t> g_souls_frames;
extern std::atomic<bool> g_souls_bench;
extern std::mutex g_souls_bench_mu;
extern std::vector<int64_t> g_souls_bench_ns;
int SoulsPinThreads(uint64_t mask, const std::string& prefixes);

extern "C" JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeSetPaused(JNIEnv*, jclass, jboolean paused) {
  const bool want = (paused == JNI_TRUE);
  // Bonfire (P3): marca no log o intervalo em que o menu lateral pausou o jogo, para que paradas de
  // 20-60 s com o menu aberto nao sejam confundidas com travamentos nas janelas de perf.
  static std::chrono::steady_clock::time_point paused_at{};
  const bool was = g_souls_pause.load(std::memory_order_acquire);
  if (want && !was) {
    paused_at = std::chrono::steady_clock::now();
    REXLOG_INFO("bonfire: jogo pausado (menu lateral aberto); janelas de perf ate a retomada nao contam");
  } else if (!want && was) {
    const double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - paused_at).count();
    REXLOG_INFO("bonfire: jogo retomado apos {:.1f}s de pausa (menu lateral)", s);
  }
  rex::ui::vulkan::AllowGpuPowerControl(!want);
  auto* rt = rex::Runtime::instance();
  auto* audio = rt ? static_cast<rex::audio::AudioSystem*>(rt->audio_system()) : nullptr;
  {
    std::lock_guard<std::mutex> lock(g_souls_pause_mu);
    g_souls_pause.store(want, std::memory_order_release);
  }
  if (audio) {
    if (want) {
      audio->Pause();
    } else {
      audio->Resume();
    }
  }
  if (!want) {
    g_souls_pause_cv.notify_all();
  }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeFrames(JNIEnv*, jclass) {
  return static_cast<jlong>(g_souls_frames.load(std::memory_order_relaxed));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeSetCvar(JNIEnv* env, jclass, jstring name,
                                                              jstring value) {
  const char* n = env->GetStringUTFChars(name, nullptr);
  const char* v = env->GetStringUTFChars(value, nullptr);
  const bool ok = rex::cvar::SetFlagByName(n, v);
  env->ReleaseStringUTFChars(name, n);
  env->ReleaseStringUTFChars(value, v);
  return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeSetVolume(JNIEnv*, jclass, jint percent) {
  const int p = percent < 0 ? 0 : (percent > 100 ? 100 : percent);
  const float linear = (p / 100.0f) * (p / 100.0f);
  rex::audio::SetOutputGain(linear);
}

extern "C" JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeSetDisplayRefreshRate(JNIEnv*, jclass,
                                                                            jfloat hz) {
  if (hz > 1.0f && hz < 1000.0f) {
    rex::perf::SetDisplayRefreshRate(hz);
  }
}

extern "C" JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeBenchStart(JNIEnv*, jclass) {
  {
    std::lock_guard<std::mutex> lock(g_souls_bench_mu);
    g_souls_bench_ns.clear();
    g_souls_bench_ns.reserve(1 << 16);
  }
  g_souls_bench.store(true, std::memory_order_relaxed);
}

// Para a medicao e grava em `path` o intervalo entre VdSwaps seguidos, um por linha (ms).
// Devolve quantos intervalos gravou (-1 se nao abriu o arquivo).
extern "C" JNIEXPORT jint JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeBenchStop(JNIEnv* env, jclass, jstring path) {
  g_souls_bench.store(false, std::memory_order_relaxed);
  std::vector<int64_t> ns;
  {
    std::lock_guard<std::mutex> lock(g_souls_bench_mu);
    ns.swap(g_souls_bench_ns);
  }
  const char* p = env->GetStringUTFChars(path, nullptr);
  FILE* f = std::fopen(p, "w");
  env->ReleaseStringUTFChars(path, p);
  if (!f) return -1;
  jint written = 0;
  for (size_t i = 1; i < ns.size(); ++i) {
    std::fprintf(f, "%.3f\n", double(ns[i] - ns[i - 1]) / 1.0e6);
    ++written;
  }
  std::fclose(f);
  return written;
}

// Fixa as threads do processo cujo nome comeca por um dos prefixos (separados por virgula; "*" =
// todas) nos CPUs de `mask`. Devolve quantas threads mudou.
extern "C" JNIEXPORT jint JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativePinThreads(JNIEnv* env, jclass, jlong mask,
                                                                 jstring prefixes) {
  const char* p = env->GetStringUTFChars(prefixes, nullptr);
  std::string list(p);
  env->ReleaseStringUTFChars(prefixes, p);
  const int changed = SoulsPinThreads(static_cast<uint64_t>(mask), list);
  return changed;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeInvokeCommand(JNIEnv* env, jclass,
                                                                    jstring name, jstring args) {
  if (!rex::Runtime::instance()) return JNI_FALSE;
  const char* n = env->GetStringUTFChars(name, nullptr);
  const char* a = env->GetStringUTFChars(args, nullptr);
  const bool ok = rex::cvar::InvokeCommand(n, a);
  env->ReleaseStringUTFChars(name, n);
  env->ReleaseStringUTFChars(args, a);
  return ok ? JNI_TRUE : JNI_FALSE;
}

namespace {

inline bool IsReadableGuestRange(rex::memory::Memory* mem, uint32_t addr, uint32_t size) {
  if (!mem || addr < 0x00010000u || addr >= 0xE0000000u) return false;
  if (addr >= 0x80000000u && addr < 0x82000000u) return false;
  if (addr >= 0x84000000u && addr < 0xA0000000u) return false;
  if (addr + size < addr) return false;
  auto* heap = mem->LookupHeap(addr);
  if (!heap) return false;
  return heap->QueryRangeAccess(addr, addr + size - 1u) != rex::memory::PageAccess::kNoAccess;
}

inline bool TryLoadBE32(rex::memory::Memory* mem, uint32_t addr, uint32_t* out) {
  if (!IsReadableGuestRange(mem, addr, 4u)) return false;
  const auto* p = mem->TranslateVirtual<const uint8_t*>(addr);
  if (!p) return false;
  *out = (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | uint32_t(p[3]);
  return true;
}

inline bool TryLoadU8(rex::memory::Memory* mem, uint32_t addr, uint8_t* out) {
  if (!IsReadableGuestRange(mem, addr, 1u)) return false;
  const auto* p = mem->TranslateVirtual<const uint8_t*>(addr);
  if (!p) return false;
  *out = p[0];
  return true;
}

inline bool IsHeapPtr(uint32_t p) {
  return p >= 0x40000000u && p < 0x60000000u && (p & 3u) == 0u;
}

// ============================================================================
// Dark Souls 1 (X360 Title Update) — ponteiros exatos do motor FromSoftware:
//   WorldChrMan*  = *(uint32_t*)0x831DE738 -> PlayerIns = *(+0x3C)
//     PlayerIns->deadFlag = *(+0x70) (0 = vivo, sub_82C18040 / IsLivePlayer)
//     PlayerIns->hp       = *(+0x2D0) (int32, sub_82450D40 / GetHp)
//   MenuMan*      = *(uint32_t*)0x831E8E88 (sub_825FF780 IsShowMenu + sub_825FFBE8 CampMenu)
//   RemoMan*      = *(uint32_t*)0x831DA3EC (cutscene: *(+0xE8) == 0 || *(+0xE4) != 0)
// ============================================================================
struct Ds1StateInfo {
  uint32_t world_chr_man = 0;
  uint32_t player_ins = 0;
  int32_t hp = -1;
  uint32_t dead_flag = 0;
  uint32_t menu_man = 0;
  uint32_t menu_mask = 0;
  uint32_t camp_menu = 0;
  uint32_t remo_man = 0;
  uint8_t remo_idle = 1;
  uint32_t remo_id = 0;
  int result = 0;  // 1 = gameplay livre, 0 = menu/nao-controlando
};

Ds1StateInfo ProbeDs1State(rex::memory::Memory* mem) {
  Ds1StateInfo st;
  uint32_t v = 0;
  uint8_t b = 0;

  if (!TryLoadBE32(mem, 0x831DE738u, &st.world_chr_man) || !IsHeapPtr(st.world_chr_man)) {
    st.result = 0;
    return st;
  }
  if (!TryLoadBE32(mem, st.world_chr_man + 0x3Cu, &st.player_ins) || !IsHeapPtr(st.player_ins)) {
    st.result = 0;
    return st;
  }
  if (TryLoadBE32(mem, st.player_ins + 0x2D0u, &v)) st.hp = static_cast<int32_t>(v);
  TryLoadBE32(mem, st.player_ins + 0x70u, &st.dead_flag);

  // Cutscene (RemoMan): idle=1 durante gameplay normal; 0 ou remo_id!=0 durante cutscene.
  if (TryLoadBE32(mem, 0x831DA3ECu, &st.remo_man) && IsHeapPtr(st.remo_man)) {
    if (TryLoadU8(mem, st.remo_man + 0xE8u, &b)) st.remo_idle = b;
    TryLoadBE32(mem, st.remo_man + 0xE4u, &st.remo_id);
  }

  // MenuMan: espelho exato de sub_825FF780 (IsShowMenu) + sub_825FFBE8 (IsShow_CampMenu).
  if (TryLoadBE32(mem, 0x831E8E88u, &st.menu_man) && IsHeapPtr(st.menu_man)) {
    auto slot = [&](uint32_t idx) -> uint32_t {
      uint32_t out = 0;
      TryLoadBE32(mem, st.menu_man + (idx + 5u) * 4u, &out);
      return out;
    };
    uint32_t mask = 0;
    if (slot(2) != 0) mask |= 0x00000200u;
    if (slot(3) != 0) mask |= 0x00000001u;
    uint8_t b17 = 0;
    TryLoadU8(mem, 0x831E6EC4u, &b17);
    if (slot(17) != 0 || b17 != 0) mask |= 0x00000008u;
    if (slot(42) != 0 || (slot(19) == 0 && slot(59) != 0)) mask |= 0x08000000u;
    if (slot(31) != 0) mask |= 0x00000800u;
    if (slot(51) != 0) mask |= 0x40000000u;
    const uint32_t s9 = slot(9);
    if (s9 >= 1u && s9 <= 4u) mask |= 0x00080080u;
    if (slot(52) != 0) mask |= 0x00100000u;
    if (slot(64) != 0) mask |= 0x00000002u;
    if (slot(56) != 0) mask |= 0x02000000u;
    if (slot(40) != 0) mask |= 0x00040000u;
    if (slot(21) != 0) mask |= 0x00400000u;
    if (slot(26) != 0) mask |= 0x01000000u;
    if (slot(16) != 0) mask |= 0x04000000u;
    uint8_t b47 = 0;
    TryLoadU8(mem, 0x831E8A00u, &b47);
    if (slot(47) != 0 || b47 != 0) mask |= 0x10000000u;

    static constexpr uint32_t kDirectOffsets[] = {
        52u, 64u, 68u, 72u, 92u, 112u, 120u, 128u, 148u, 152u, 164u, 280u, 700u,
    };
    for (uint32_t off : kDirectOffsets) {
      if (TryLoadBE32(mem, st.menu_man + off, &v) && v != 0) {
        mask |= 0x80000000u;
        break;
      }
    }
    TryLoadBE32(mem, st.menu_man + 520u, &st.camp_menu);
    st.menu_mask = mask;
  }

  const bool alive = (st.hp > 0);
  const bool in_cutscene = (st.remo_id != 0u);
  const bool menu_open = (st.menu_mask != 0u) || (st.camp_menu != 0u);
  st.result = (alive && !in_cutscene && !menu_open) ? 1 : 0;
  return st;
}

// ============================================================================
// Dark Souls II (X360) — ponteiros exatos do motor FromSoftware:
//   GameManagerImp* = *(uint32_t*)0x834AA89C
//   PlayerCtrl*     = *(GameManagerImp + 0x74) (0 no titulo/menu principal/loading/cutscene)
//     ctrlFlags*    = *(PlayerCtrl + 0xA4) -> bit 0 = controle bloqueado (sub_823844E0)
//   FeManager*      = *(GameManagerImp + 0xCE0)
//     FeManager+0x214 (532) != 0 -> overlay/menu ativo (ds2_recomp.135.cpp:5183)
//     FeManager+0x78 -> +0x48 (op) -> state=+0x58, sub=+0x60:
//       sub_826891E0: menu aberto se state != 0 && state != 4 && sub != 2
//     FeManager+0x6C (fe108):
//       +0x218 (dlg536): type=+16 in 1..3 && *(+12) != 0 (sub_8228EB00/F0C8/F700)
//       +0x234 (dlg564): *(+24) != 0 (sub_8228D310)
//       +0x264 (dlg612): *(+28) != 0 (sub_8267E518 / !sub_82299C90)
// ============================================================================
struct Ds2StateInfo {
  uint32_t game_man = 0;
  uint32_t player_ctrl = 0;
  uint32_t ctrl_flags = 0;
  int32_t pc_fc = -1;
  int32_t pc_104 = -1;
  uint32_t fe_man = 0;
  uint32_t fe_532 = 0;
  int32_t op_state = -1;
  int32_t op_sub = -1;
  uint32_t dlg_flags = 0;
  int result = 0;
};

Ds2StateInfo ProbeDs2State(rex::memory::Memory* mem) {
  Ds2StateInfo st;
  uint32_t v = 0;

  if (!TryLoadBE32(mem, 0x834AA89Cu, &st.game_man) || !IsHeapPtr(st.game_man)) {
    st.result = 0;
    return st;
  }
  if (!TryLoadBE32(mem, st.game_man + 0x74u, &st.player_ctrl) || !IsHeapPtr(st.player_ctrl)) {
    st.result = 0;
    return st;
  }
  if (TryLoadBE32(mem, st.player_ctrl + 0xFCu, &v)) st.pc_fc = static_cast<int32_t>(v);
  if (TryLoadBE32(mem, st.player_ctrl + 0x104u, &v)) st.pc_104 = static_cast<int32_t>(v);

  uint32_t ctrl_ptr = 0;
  if (TryLoadBE32(mem, st.player_ctrl + 0xA4u, &ctrl_ptr) && IsHeapPtr(ctrl_ptr)) {
    TryLoadBE32(mem, ctrl_ptr, &st.ctrl_flags);
  }

  bool menu_open = false;
  if (TryLoadBE32(mem, st.game_man + 0xCE0u, &st.fe_man) && IsHeapPtr(st.fe_man)) {
    if (TryLoadBE32(mem, st.fe_man + 532u, &st.fe_532) && st.fe_532 != 0u) {
      menu_open = true;
    }
    uint32_t fe120 = 0;
    if (TryLoadBE32(mem, st.fe_man + 120u, &fe120) && IsHeapPtr(fe120)) {
      uint32_t op = 0;
      if (TryLoadBE32(mem, fe120 + 72u, &op) && IsHeapPtr(op)) {
        uint32_t s = 0, sub = 0;
        if (TryLoadBE32(mem, op + 88u, &s) && TryLoadBE32(mem, op + 96u, &sub)) {
          st.op_state = static_cast<int32_t>(s);
          st.op_sub = static_cast<int32_t>(sub);
          if (st.op_state != 0 && st.op_state != 4 && st.op_sub != 2) {
            menu_open = true;
          }
        }
      }
    }
    uint32_t fe108 = 0;
    if (TryLoadBE32(mem, st.fe_man + 108u, &fe108) && IsHeapPtr(fe108)) {
      uint32_t d536 = 0;
      if (TryLoadBE32(mem, fe108 + 536u, &d536) && IsHeapPtr(d536)) {
        uint32_t dtype = 0, dact = 0;
        if (TryLoadBE32(mem, d536 + 16u, &dtype) && TryLoadBE32(mem, d536 + 12u, &dact)) {
          if (dtype >= 1u && dtype <= 3u && dact != 0u) {
            st.dlg_flags |= 1u;
            menu_open = true;
          }
        }
      }
      uint32_t d564 = 0;
      if (TryLoadBE32(mem, fe108 + 564u, &d564) && IsHeapPtr(d564)) {
        if (TryLoadBE32(mem, d564 + 24u, &v) && v != 0u) {
          st.dlg_flags |= 2u;
          menu_open = true;
        }
      }
      uint32_t d612 = 0;
      if (TryLoadBE32(mem, fe108 + 612u, &d612) && IsHeapPtr(d612)) {
        if (TryLoadBE32(mem, d612 + 28u, &v) && v != 0u) {
          st.dlg_flags |= 4u;
          menu_open = true;
        }
      }
    }
  }

  const bool ctrl_locked = (st.ctrl_flags & 1u) != 0u;
  // Verifica HP vivo quando valido (pc_104 = MaxHP > 0 e pc_fc = HP <= 0 -> morto).
  const bool dead = (st.pc_104 > 0 && st.pc_104 < 100000 && st.pc_fc <= 0);
  st.result = (!menu_open && !ctrl_locked && !dead) ? 1 : 0;
  return st;
}

}  // namespace

// Estado de controle do jogador para troca automatica de layout (COMB <-> MENU):
//   1 = jogador controlando o personagem (gameplay livre)
//   0 = menu / titulo / loading / pause START / fogueira / NPC / cutscene / player morto
//  -1 = ainda nao inicializado (overlay usa MENU por padrao no boot)
// game_id: 1 = Dark Souls 1, 2 = Dark Souls II.
extern "C" JNIEXPORT jint JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativePlayControlState(JNIEnv*, jclass,
                                                                       jint game_id) {
  auto* rt = rex::Runtime::instance();
  if (!rt || !rt->memory() || g_souls_frames.load(std::memory_order_relaxed) < 5) {
    return -1;
  }
  auto* mem = rt->memory();
  if (game_id == 1) {
    return ProbeDs1State(mem).result;
  }
  if (game_id == 2) {
    return ProbeDs2State(mem).result;
  }
  return -1;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeDebugGameState(JNIEnv* env, jclass,
                                                                     jint game_id) {
  auto* rt = rex::Runtime::instance();
  if (!rt || !rt->memory()) {
    return env->NewStringUTF("no-runtime");
  }
  char buf[320];
  if (game_id == 1) {
    const auto st = ProbeDs1State(rt->memory());
    std::snprintf(buf, sizeof(buf),
                  "ds1 res=%d wcm=%08X plr=%08X hp=%d dead=%u mm=%08X mask=%08X camp=%u remo=%08X idle=%u rid=%u",
                  st.result, st.world_chr_man, st.player_ins, st.hp, st.dead_flag, st.menu_man,
                  st.menu_mask, st.camp_menu, st.remo_man, unsigned(st.remo_idle), st.remo_id);
  } else if (game_id == 2) {
    const auto st = ProbeDs2State(rt->memory());
    std::snprintf(buf, sizeof(buf),
                  "ds2 res=%d gm=%08X pc=%08X cflg=%08X fc=%d mhp=%d fe=%08X fe532=%u op=%d/%d dlg=%u",
                  st.result, st.game_man, st.player_ctrl, st.ctrl_flags, st.pc_fc, st.pc_104,
                  st.fe_man, st.fe_532, st.op_state, st.op_sub, st.dlg_flags);
  } else {
    std::snprintf(buf, sizeof(buf), "unknown game=%d", game_id);
  }
  return env->NewStringUTF(buf);
}

// Ferramenta de diagnostico (debug): grava um trecho da memoria virtual do guest em `path`.
extern "C" JNIEXPORT jint JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeDumpGuestMem(JNIEnv* env, jclass,
                                                                   jlong addr, jint size,
                                                                   jstring path) {
  auto* rt = rex::Runtime::instance();
  if (!rt || !rt->memory() || size <= 0 || size > 16 * 1024 * 1024) return -1;
  const uint32_t guest_addr = static_cast<uint32_t>(addr);
  const auto* p = rt->memory()->TranslateVirtual<const uint8_t*>(guest_addr);
  if (!p) return -2;
  const char* out_path = env->GetStringUTFChars(path, nullptr);
  FILE* f = std::fopen(out_path, "wb");
  env->ReleaseStringUTFChars(path, out_path);
  if (!f) return -3;
  const size_t written = std::fwrite(p, 1, static_cast<size_t>(size), f);
  std::fclose(f);
  return static_cast<jint>(written);
}

namespace {
std::mutex g_ach_jni_mu;
JavaVM* g_ach_jvm = nullptr;
jclass g_ach_cls = nullptr;
jmethodID g_ach_mid = nullptr;
}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_dfdx047_bonfire_game_NativeGameState_nativeRegisterAchievementBridge(JNIEnv* env,
                                                                                jclass cls) {
  std::lock_guard<std::mutex> lock(g_ach_jni_mu);
  if (!g_ach_jvm) {
    env->GetJavaVM(&g_ach_jvm);
  }
  if (g_ach_cls) {
    env->DeleteGlobalRef(g_ach_cls);
    g_ach_cls = nullptr;
  }
  g_ach_cls = static_cast<jclass>(env->NewGlobalRef(cls));
  g_ach_mid = env->GetStaticMethodID(
      cls, "onNativeAchievementUnlocked",
      "(IIILjava/lang/String;Ljava/lang/String;)V");
}

void SoulsNotifyAchievementUnlocked(uint32_t id, uint32_t image_id, uint32_t score,
                                    const std::string& label, const std::string& desc) {
  JavaVM* jvm = nullptr;
  jclass cls = nullptr;
  jmethodID mid = nullptr;
  {
    std::lock_guard<std::mutex> lock(g_ach_jni_mu);
    jvm = g_ach_jvm;
    cls = g_ach_cls;
    mid = g_ach_mid;
  }
  if (!jvm || !cls || !mid) return;
  JNIEnv* env = nullptr;
  bool attached = false;
  if (jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
    if (jvm->AttachCurrentThread(&env, nullptr) != JNI_OK || !env) return;
    attached = true;
  }
  jstring jlabel = env->NewStringUTF(label.c_str());
  jstring jdesc = env->NewStringUTF(desc.c_str());
  env->CallStaticVoidMethod(cls, mid, static_cast<jint>(id), static_cast<jint>(image_id),
                            static_cast<jint>(score), jlabel, jdesc);
  if (env->ExceptionCheck()) env->ExceptionClear();
  if (jlabel) env->DeleteLocalRef(jlabel);
  if (jdesc) env->DeleteLocalRef(jdesc);
  if (attached) jvm->DetachCurrentThread();
}
