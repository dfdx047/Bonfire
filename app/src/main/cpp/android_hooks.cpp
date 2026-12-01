#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <mutex>
#include <string>
#include <vector>

#include <dirent.h>
#include <sched.h>
#include <sys/types.h>

#include <android/log.h>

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

void SoulsPausePoint() {
  const uint64_t n = g_souls_frames.fetch_add(1, std::memory_order_relaxed) + 1;
  if (n == 1 || n == 30 || (n % 300) == 0) {
    __android_log_print(ANDROID_LOG_INFO, "DarkSouls", "VdSwap frame #%llu",
                        static_cast<unsigned long long>(n));
  }
  if (g_souls_bench.load(std::memory_order_relaxed)) {
    const int64_t now = std::chrono::duration_cast<std::chrono::nanoseconds>(
                            std::chrono::steady_clock::now().time_since_epoch())
                            .count();
    std::lock_guard<std::mutex> lock(g_souls_bench_mu);
    g_souls_bench_ns.push_back(now);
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
