#include <jni.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <mutex>

#include <rex/audio/audio_system.h>
#include <rex/audio/downmix.h>
#include <rex/cvar.h>
#include <rex/runtime.h>

extern std::atomic<bool> g_souls_pause;
extern std::mutex g_souls_pause_mu;
extern std::condition_variable g_souls_pause_cv;
extern std::atomic<uint64_t> g_souls_frames;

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
