#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <mutex>

#include <android/log.h>

std::atomic<bool> g_souls_pause{false};
std::mutex g_souls_pause_mu;
std::condition_variable g_souls_pause_cv;
std::atomic<uint64_t> g_souls_frames{0};

extern "C" void (*rex_vdswap_hook)(void);

void SoulsPausePoint() {
  const uint64_t n = g_souls_frames.fetch_add(1, std::memory_order_relaxed) + 1;
  if (n == 1 || n == 30 || (n % 300) == 0) {
    __android_log_print(ANDROID_LOG_INFO, "DarkSouls", "VdSwap frame #%llu",
                        static_cast<unsigned long long>(n));
  }
  if (!g_souls_pause.load(std::memory_order_acquire)) {
    return;
  }
  std::unique_lock<std::mutex> lock(g_souls_pause_mu);
  g_souls_pause_cv.wait(lock, [] { return !g_souls_pause.load(std::memory_order_acquire); });
}

namespace {
struct InstallHooks {
  InstallHooks() {
    rex_vdswap_hook = &SoulsPausePoint;
  }
} g_install_hooks;
}  // namespace
