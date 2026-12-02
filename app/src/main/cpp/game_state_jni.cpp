#include <jni.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <mutex>
#include <string>
#include <vector>

#include <rex/audio/audio_system.h>
#include <rex/audio/downmix.h>
#include <rex/cvar.h>
#include <rex/perf/frame_rate.h>
#include <rex/runtime.h>

extern std::atomic<bool> g_souls_pause;
extern std::mutex g_souls_pause_mu;
extern std::condition_variable g_souls_pause_cv;
extern std::atomic<uint64_t> g_souls_frames;
extern std::atomic<bool> g_souls_bench;
extern std::mutex g_souls_bench_mu;
extern std::vector<int64_t> g_souls_bench_ns;
int SoulsPinThreads(uint64_t mask, const std::string& prefixes);

extern "C" JNIEXPORT void JNICALL
Java_com_dfdx047_darksouls_game_NativeGameState_nativeSetPaused(JNIEnv*, jclass, jboolean paused) {
  const bool want = (paused == JNI_TRUE);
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
Java_com_dfdx047_darksouls_game_NativeGameState_nativeFrames(JNIEnv*, jclass) {
  return static_cast<jlong>(g_souls_frames.load(std::memory_order_relaxed));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dfdx047_darksouls_game_NativeGameState_nativeSetCvar(JNIEnv* env, jclass, jstring name,
                                                              jstring value) {
  const char* n = env->GetStringUTFChars(name, nullptr);
  const char* v = env->GetStringUTFChars(value, nullptr);
  const bool ok = rex::cvar::SetFlagByName(n, v);
  env->ReleaseStringUTFChars(name, n);
  env->ReleaseStringUTFChars(value, v);
  return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_dfdx047_darksouls_game_NativeGameState_nativeSetVolume(JNIEnv*, jclass, jint percent) {
  const int p = percent < 0 ? 0 : (percent > 100 ? 100 : percent);
  const float linear = (p / 100.0f) * (p / 100.0f);
  rex::audio::SetOutputGain(linear);
}

extern "C" JNIEXPORT void JNICALL
Java_com_dfdx047_darksouls_game_NativeGameState_nativeSetDisplayRefreshRate(JNIEnv*, jclass,
                                                                            jfloat hz) {
  if (hz > 1.0f && hz < 1000.0f) {
    rex::perf::SetDisplayRefreshRate(hz);
  }
}

extern "C" JNIEXPORT void JNICALL
Java_com_dfdx047_darksouls_game_NativeGameState_nativeBenchStart(JNIEnv*, jclass) {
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
Java_com_dfdx047_darksouls_game_NativeGameState_nativeBenchStop(JNIEnv* env, jclass, jstring path) {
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
Java_com_dfdx047_darksouls_game_NativeGameState_nativePinThreads(JNIEnv* env, jclass, jlong mask,
                                                                 jstring prefixes) {
  const char* p = env->GetStringUTFChars(prefixes, nullptr);
  std::string list(p);
  env->ReleaseStringUTFChars(prefixes, p);
  const int changed = SoulsPinThreads(static_cast<uint64_t>(mask), list);
  return changed;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dfdx047_darksouls_game_NativeGameState_nativeInvokeCommand(JNIEnv* env, jclass,
                                                                    jstring name, jstring args) {
  if (!rex::Runtime::instance()) return JNI_FALSE;
  const char* n = env->GetStringUTFChars(name, nullptr);
  const char* a = env->GetStringUTFChars(args, nullptr);
  const bool ok = rex::cvar::InvokeCommand(n, a);
  env->ReleaseStringUTFChars(name, n);
  env->ReleaseStringUTFChars(args, a);
  return ok ? JNI_TRUE : JNI_FALSE;
}
