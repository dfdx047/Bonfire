// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <mutex>
#include <string>
#include <vector>

#include <dirent.h>
#include <sched.h>
#include <sys/types.h>
#include <time.h>

#include <android/log.h>

#include <rex/cvar.h>

REXCVAR_DEFINE_INT32(souls_fps_limit, 30, "UI/Presenter",
                     "Real FPS cap at VdSwap using absolute monotonic deadlines (0 = unlimited, 30, 60)")
    .range(0, 240)
    .lifecycle(rex::cvar::Lifecycle::kHotReload);

std::atomic<bool> g_souls_pause{false};
std::mutex g_souls_pause_mu;
std::condition_variable g_souls_pause_cv;
std::atomic<uint64_t> g_souls_frames{0};

// Medicao (tools/bench.sh, comando "bench-start"/"bench-stop" do AutoPilot): o instante de cada
// VdSwap enquanto a medicao corre. Desligada, custa uma leitura atomica por frame.
std::atomic<bool> g_souls_bench{false};
std::mutex g_souls_bench_mu;
std::vector<int64_t> g_souls_bench_ns;

extern "C" void (*rex_vdswap_hook)(void);

// Fixa as threads deste processo cujo nome (/proc/self/task/<tid>/comm) comeca por um dos prefixos
// (lista separada por virgulas; "*" = todas) nos CPUs da mascara. Devolve quantas mudou.
int SoulsPinThreads(uint64_t mask, const std::string& prefixes) {
  std::vector<std::string> list;
  size_t start = 0;
  while (start <= prefixes.size()) {
    const size_t end = prefixes.find(',', start);
    std::string item = prefixes.substr(start, end == std::string::npos ? std::string::npos : end - start);
    if (!item.empty()) list.push_back(item);
    if (end == std::string::npos) break;
    start = end + 1;
  }
  cpu_set_t set;
  CPU_ZERO(&set);
  for (int i = 0; i < 64 && i < CPU_SETSIZE; ++i) {
    if (mask & (uint64_t(1) << i)) CPU_SET(i, &set);
  }
  DIR* dir = opendir("/proc/self/task");
  if (!dir) return 0;
  int changed = 0;
  while (dirent* e = readdir(dir)) {
    if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
    const pid_t tid = static_cast<pid_t>(std::atoi(e->d_name));
    char path[64];
    std::snprintf(path, sizeof(path), "/proc/self/task/%d/comm", tid);
    char comm[32] = {};
    if (FILE* f = std::fopen(path, "r")) {
      if (!std::fgets(comm, sizeof(comm), f)) comm[0] = 0;
      std::fclose(f);
    }
    std::string name(comm);
    while (!name.empty() && (name.back() == '\n' || name.back() == '\r')) name.pop_back();
    bool match = false;
    for (const auto& pre : list) {
      if (pre == "*" || name.compare(0, pre.size(), pre) == 0) {
        match = true;
        break;
      }
    }
    if (match && sched_setaffinity(tid, sizeof(set), &set) == 0) {
      ++changed;
    }
  }
  closedir(dir);
  return changed;
}

static int64_t MonotonicNowNs() {
  struct timespec ts {};
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return int64_t(ts.tv_sec) * 1000000000LL + int64_t(ts.tv_nsec);
}

static void PaceFrameToFpsLimit() {
  static int64_t s_next_deadline_ns = 0;
  static int32_t s_last_limit = -1;
  const int32_t limit = REXCVAR_GET(souls_fps_limit);
  if (limit <= 0) {
    s_next_deadline_ns = 0;
    s_last_limit = 0;
    return;
  }
  const int64_t period_ns = 1000000000LL / int64_t(limit);
  int64_t now = MonotonicNowNs();
  if (limit != s_last_limit || s_next_deadline_ns == 0 || now >= s_next_deadline_ns + period_ns) {
    s_last_limit = limit;
    s_next_deadline_ns = now + period_ns;
    return;
  }
  if (now < s_next_deadline_ns) {
    // Sleep until 400 us before deadline using TIMER_ABSTIME, then short yield/spin tail.
    constexpr int64_t kSpinTailNs = 400000LL;
    const int64_t sleep_target = s_next_deadline_ns - kSpinTailNs;
    if (now < sleep_target) {
      struct timespec ts {};
      ts.tv_sec = time_t(sleep_target / 1000000000LL);
      ts.tv_nsec = long(sleep_target % 1000000000LL);
      while (clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &ts, nullptr) == EINTR) {
      }
    }
    while ((now = MonotonicNowNs()) < s_next_deadline_ns) {
      if (s_next_deadline_ns - now > 100000LL) {
        sched_yield();
      }
    }
  }
  s_next_deadline_ns += period_ns;
  if (s_next_deadline_ns < now) {
    s_next_deadline_ns = now + period_ns;
  }
}

void SoulsPausePoint() {
  if (g_souls_pause.load(std::memory_order_acquire)) {
    std::unique_lock<std::mutex> lock(g_souls_pause_mu);
    g_souls_pause_cv.wait(lock, [] { return !g_souls_pause.load(std::memory_order_acquire); });
  }
  PaceFrameToFpsLimit();
  const uint64_t n = g_souls_frames.fetch_add(1, std::memory_order_relaxed) + 1;
  if (n == 1 || n == 30 || (n % 300) == 0) {
    __android_log_print(ANDROID_LOG_INFO, "DarkSouls", "VdSwap frame #%llu",
                        static_cast<unsigned long long>(n));
  }
  if (g_souls_bench.load(std::memory_order_relaxed)) {
    const int64_t now = MonotonicNowNs();
    std::lock_guard<std::mutex> lock(g_souls_bench_mu);
    g_souls_bench_ns.push_back(now);
  }
}

namespace {
struct InstallHooks {
  InstallHooks() {
    rex_vdswap_hook = &SoulsPausePoint;
  }
} g_install_hooks;
}  // namespace
