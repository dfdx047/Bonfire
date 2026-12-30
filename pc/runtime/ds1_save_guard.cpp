#include "ds1_save_guard.hpp"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <filesystem>
#include <map>
#include <mutex>
#include <thread>
#include <vector>

#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace ds1::save_guard {
namespace {

constexpr int kHistory = 5;
constexpr auto kHistorySpacing = std::chrono::minutes(5);

std::array<uint8_t, 16> md5(const uint8_t* data, size_t size) {
    static const auto k = [] {
        std::array<uint32_t, 64> t{};
        for (int i = 0; i < 64; ++i) t[i] = static_cast<uint32_t>(std::floor(std::fabs(std::sin(i + 1.0)) * 4294967296.0));
        return t;
    }();
    static constexpr uint8_t r[16] = {7, 12, 17, 22, 5, 9, 14, 20, 4, 11, 16, 23, 6, 10, 15, 21};
    uint32_t h[4] = {0x67452301u, 0xefcdab89u, 0x98badcfeu, 0x10325476u};
    auto block = [&](const uint8_t* p) {
        uint32_t w[16];
        std::memcpy(w, p, 64); // ARM64 e x86-64 sao little-endian, como o MD5
        uint32_t a = h[0], b = h[1], c = h[2], d = h[3];
        for (uint32_t i = 0; i < 64; ++i) {
            uint32_t f, g;
            if (i < 16)      { f = (b & c) | (~b & d); g = i; }
            else if (i < 32) { f = (d & b) | (~d & c); g = (5 * i + 1) & 15; }
            else if (i < 48) { f = b ^ c ^ d;          g = (3 * i + 5) & 15; }
            else             { f = c ^ (b | ~d);       g = (7 * i) & 15; }
            const uint32_t x = a + f + k[i] + w[g];
            const uint32_t s = r[(i / 16) * 4 + (i & 3)];
            a = d; d = c; c = b;
            b += (x << s) | (x >> (32 - s));
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d;
    };
    size_t off = 0;
    for (; off + 64 <= size; off += 64) block(data + off);
    uint8_t tail[128] = {};
    const size_t rest = size - off;
    if (rest) std::memcpy(tail, data + off, rest);
    tail[rest] = 0x80;
    const size_t total = rest < 56 ? 64 : 128;
    const uint64_t bits = static_cast<uint64_t>(size) * 8;
    std::memcpy(tail + total - 8, &bits, 8);
    for (size_t i = 0; i < total; i += 64) block(tail + i);
    std::array<uint8_t, 16> out;
    std::memcpy(out.data(), h, 16);
    return out;
}

bool read_file(const std::string& path, std::vector<uint8_t>& out) {
    const int fd = ::open(path.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    struct stat st{};
    bool ok = ::fstat(fd, &st) == 0 && S_ISREG(st.st_mode) && st.st_size < (64 << 20);
    if (ok) {
        out.resize(static_cast<size_t>(st.st_size));
        size_t done = 0;
        while (done < out.size()) {
            const ssize_t n = ::read(fd, out.data() + done, out.size() - done);
            if (n <= 0) { ok = false; break; }
            done += static_cast<size_t>(n);
        }
    }
    ::close(fd);
    return ok;
}

// Arquivo novo completo no disco antes de tomar o nome: uma queda no meio deixa a copia anterior.
bool write_file(const std::string& path, const std::vector<uint8_t>& data) {
    const std::string tmp = path + ".tmp";
    const int fd = ::open(tmp.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (fd < 0) return false;
    size_t done = 0;
    while (done < data.size()) {
        const ssize_t n = ::write(fd, data.data() + done, data.size() - done);
        if (n <= 0) break;
        done += static_cast<size_t>(n);
    }
    const bool ok = done == data.size() && ::fsync(fd) == 0;
    ::close(fd);
    if (ok && ::rename(tmp.c_str(), path.c_str()) == 0) return true;
    ::unlink(tmp.c_str());
    return false;
}

void keep_copy(const std::string& path, const std::string& dir) {
    std::vector<uint8_t> data;
    if (!read_file(path, data)) return;
    if (!is_valid_sl2(data.data(), data.size())) {
        // O jogo pode ja estar gravando de novo; o proximo fechamento passa por aqui outra vez.
        std::fprintf(stderr, "[DS1-SAVE] %s ainda incompleto (%zu bytes): sem copia\n", path.c_str(), data.size());
        return;
    }
    std::error_code ec;
    fs::create_directories(dir, ec);
    const std::string stem = dir + "/" + fs::path(path).filename().string();
    if (!write_file(stem + ".ultimo", data)) {
        std::fprintf(stderr, "[DS1-SAVE] nao consegui gravar a copia em %s\n", dir.c_str());
        return;
    }
    const auto newest = fs::last_write_time(stem + ".1", ec);
    if (!ec) {
        const auto age = fs::file_time_type::clock::now() - newest;
        // Relogio que voltou no tempo nao pode travar o historico.
        if (age >= std::chrono::seconds(0) && age < kHistorySpacing) return;
    }
    for (int i = kHistory - 1; i >= 1; --i) {
        fs::rename(stem + "." + std::to_string(i), stem + "." + std::to_string(i + 1), ec);
    }
    write_file(stem + ".1", data);
}

// Nunca destruidos: a thread dorme em g_cv ate o fim do processo, e o destrutor de uma condition_variable com alguem
// esperando trava o exit().
std::mutex& g_mtx = *new std::mutex;
std::condition_variable& g_cv = *new std::condition_variable;
std::map<std::string, std::string>& g_pending = *new std::map<std::string, std::string>; // so a gravacao mais nova
bool g_busy = false;
bool g_started = false;

void worker() {
    std::unique_lock<std::mutex> lk(g_mtx);
    for (;;) {
        g_cv.wait(lk, [] { return !g_pending.empty(); });
        const auto job = *g_pending.begin();
        g_pending.erase(g_pending.begin());
        g_busy = true;
        lk.unlock();
        keep_copy(job.first, job.second);
        lk.lock();
        g_busy = false;
        g_cv.notify_all();
    }
}

} // namespace

std::string md5_hex(const uint8_t* data, size_t size) {
    std::string s;
    char b[3];
    for (uint8_t v : md5(data, size)) { std::snprintf(b, sizeof(b), "%02x", v); s += b; }
    return s;
}

bool is_valid_sl2(const uint8_t* data, size_t size) {
    if (!data || size < 64 || std::memcmp(data, "BND4", 4) != 0) return false;
    uint32_t count = 0;
    uint64_t entry = 0;
    std::memcpy(&count, data + 12, 4);
    std::memcpy(&entry, data + 32, 8);
    if (count == 0 || count > 64 || entry < 20 || entry > 256 || 64 + count * entry > size) return false;
    for (uint32_t i = 0; i < count; ++i) {
        const uint8_t* e = data + 64 + i * entry;
        uint64_t len = 0;
        uint32_t off = 0;
        std::memcpy(&len, e + 8, 8);
        std::memcpy(&off, e + 16, 4);
        if (len < 16 || len > size || off > size - len) return false;
        if (std::memcmp(md5(data + off + 16, static_cast<size_t>(len) - 16).data(), data + off, 16) != 0) return false;
    }
    return true;
}

void on_save_written(const std::string& path, const std::string& copies_dir) {
    std::lock_guard<std::mutex> lk(g_mtx);
    if (!g_started) {
        g_started = true;
        std::thread(worker).detach();
    }
    g_pending[path] = copies_dir;
    g_cv.notify_all();
}

void flush() {
    std::unique_lock<std::mutex> lk(g_mtx);
    g_cv.wait_for(lk, std::chrono::seconds(5), [] { return g_pending.empty() && !g_busy; });
}

bool restore_if_broken(const std::string& path, const std::string& copies_dir) {
    std::vector<uint8_t> now, copy;
    if (::access(path.c_str(), F_OK) != 0 || !read_file(path, now) || is_valid_sl2(now.data(), now.size())) return false;
    const std::string stem = copies_dir + "/" + fs::path(path).filename().string();
    for (const std::string& name : {stem + ".ultimo", stem + ".1", stem + ".2"}) {
        if (!read_file(name, copy) || !is_valid_sl2(copy.data(), copy.size())) continue;
        const std::string bad = stem + ".cortado-" + std::to_string(static_cast<long long>(std::time(nullptr)));
        if (!write_file(bad, now) || !write_file(path, copy)) return false;
        std::fprintf(stderr, "[DS1-SAVE] save cortado (%zu bytes) trocado por %s; o arquivo ruim ficou em %s\n",
                     now.size(), name.c_str(), bad.c_str());
        return true;
    }
    std::fprintf(stderr, "[DS1-SAVE] save cortado (%zu bytes) e nenhuma copia inteira em %s\n", now.size(), copies_dir.c_str());
    return false;
}

} // namespace ds1::save_guard
