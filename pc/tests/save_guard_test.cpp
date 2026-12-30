// Teste de PC do P9 e do P10: datas, save e conferencia do EXE. Argumento opcional: pasta com DARKSOULS.exe e
// DRAKS0005.sl2 (pc_source).
#include "ds1_exe_check.hpp"
#include "ds1_save_guard.hpp"
#include "ds1_time_util.hpp"

#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <vector>

#include <sys/wait.h>
#include <unistd.h>

namespace fs = std::filesystem;
using namespace ds1;

#define CHECK(c) do { if (!(c)) { std::printf("FALHOU %s:%d: %s\n", __FILE__, __LINE__, #c); std::exit(1); } } while (0)

static std::vector<uint8_t> slurp(const fs::path& p) {
    std::ifstream f(p, std::ios::binary);
    return {std::istreambuf_iterator<char>(f), {}};
}
static void spit(const fs::path& p, const std::vector<uint8_t>& d, size_t n) {
    std::ofstream(p, std::ios::binary).write(reinterpret_cast<const char*>(d.data()), static_cast<std::streamsize>(n));
}

// BND4 minimo com MD5 certo, para rodar sem arquivos do jogo.
static std::vector<uint8_t> fake_save(uint8_t seed) {
    const uint32_t n = 3;
    const uint64_t esz = 32, len = 5000;
    std::vector<uint8_t> d(64 + n * esz + n * len, seed);
    std::memcpy(&d[0], "BND4", 4);
    std::memcpy(&d[12], &n, 4);
    std::memcpy(&d[32], &esz, 8);
    for (uint32_t i = 0; i < n; ++i) {
        const uint32_t off = static_cast<uint32_t>(64 + n * esz + i * len);
        std::memcpy(&d[64 + i * esz + 8], &len, 8);
        std::memcpy(&d[64 + i * esz + 16], &off, 4);
        const std::string hex = save_guard::md5_hex(&d[off + 16], len - 16);
        for (int b = 0; b < 16; ++b) d[off + b] = static_cast<uint8_t>(std::stoi(hex.substr(b * 2, 2), nullptr, 16));
    }
    return d;
}

static void times() {
    using namespace wintime;
    SystemTime st;
    uint64_t ft = 0;
    CHECK(to_system(0, st) && st.year == 1601 && st.month == 1 && st.day == 1 && st.day_of_week == 1);
    CHECK(to_system(kUnixEpoch, st) && st.year == 1970 && st.month == 1 && st.day == 1 && st.day_of_week == 4);
    // Contra o gmtime da libc, de 1970 a 2100, em passos que caem em horas e dias variados.
    for (int64_t t = 0; t < 4102444800ll; t += 1234567) {
        const time_t tt = static_cast<time_t>(t);
        std::tm g{};
        gmtime_r(&tt, &g);
        CHECK(to_system(from_unix(t, 123000000), st));
        CHECK(st.year == g.tm_year + 1900 && st.month == g.tm_mon + 1 && st.day == g.tm_mday && st.day_of_week == g.tm_wday &&
              st.hour == g.tm_hour && st.minute == g.tm_min && st.second == g.tm_sec && st.ms == 123);
        CHECK(to_file(st, ft) && ft == from_unix(t, 123000000));
    }
    st = {2023, 2, 0, 29, 0, 0, 0, 0};
    CHECK(!to_file(st, ft));
    st.year = 2024;
    CHECK(to_file(st, ft));
    CHECK(!to_system(1ull << 63, st));
}

static void saves(const fs::path& tmp) {
    CHECK(save_guard::md5_hex(nullptr, 0) == "d41d8cd98f00b204e9800998ecf8427e");
    const char* abc = "12345678901234567890123456789012345678901234567890123456789012345678901234567890";
    CHECK(save_guard::md5_hex(reinterpret_cast<const uint8_t*>(abc), 80) == "57edf4a22be3c955ac49da2e2107b67a");

    const fs::path save = tmp / "DRAKS0005.sl2", copies = tmp / "copias";
    const auto a = fake_save(1), b = fake_save(2);
    CHECK(save_guard::is_valid_sl2(a.data(), a.size()));
    for (size_t cut : {size_t(0), size_t(63), size_t(200), a.size() - 1}) CHECK(!save_guard::is_valid_sl2(a.data(), cut));
    auto dirty = a;
    dirty[a.size() - 10] ^= 1;
    CHECK(!save_guard::is_valid_sl2(dirty.data(), dirty.size()));

    CHECK(!save_guard::restore_if_broken(save, copies)); // nada existe
    spit(save, a, a.size());
    save_guard::on_save_written(save, copies);
    save_guard::flush();
    CHECK(slurp(copies / "DRAKS0005.sl2.ultimo") == a && slurp(copies / "DRAKS0005.sl2.1") == a);
    spit(save, b, b.size());
    save_guard::on_save_written(save, copies);
    save_guard::flush();
    // A ultima gravacao entra sempre; o historico espera 5 minutos.
    CHECK(slurp(copies / "DRAKS0005.sl2.ultimo") == b && slurp(copies / "DRAKS0005.sl2.1") == a);
    CHECK(!fs::exists(copies / "DRAKS0005.sl2.2"));
    fs::last_write_time(copies / "DRAKS0005.sl2.1", fs::file_time_type::clock::now() - std::chrono::minutes(6));
    save_guard::on_save_written(save, copies);
    save_guard::flush();
    CHECK(slurp(copies / "DRAKS0005.sl2.1") == b && slurp(copies / "DRAKS0005.sl2.2") == a);

    CHECK(!save_guard::restore_if_broken(save, copies)); // inteiro: nao mexe
    spit(save, a, a.size() / 2);
    save_guard::on_save_written(save, copies); // cortado nao vira copia
    save_guard::flush();
    CHECK(slurp(copies / "DRAKS0005.sl2.ultimo") == b);
    CHECK(save_guard::restore_if_broken(save, copies) && slurp(save) == b);
    fs::remove(save);
    CHECK(!save_guard::restore_if_broken(save, copies) && !fs::exists(save)); // apagado pelo usuario

    // Mata um processo que grava sem parar, em 40 momentos diferentes: o save que sobra, depois da volta, e inteiro.
    spit(save, a, a.size());
    save_guard::on_save_written(save, copies);
    save_guard::flush();
    int restored = 0;
    for (int i = 0; i < 40; ++i) {
        const pid_t pid = fork();
        if (pid == 0) {
            for (;;) {
                std::FILE* f = std::fopen(save.c_str(), "r+b");
                const auto& d = (std::rand() & 1) ? a : b;
                for (size_t o = 0; o < d.size(); o += 512) {
                    std::fwrite(&d[o], 1, std::min<size_t>(512, d.size() - o), f);
                    std::fflush(f);
                }
                std::fclose(f);
            }
        }
        usleep(2000 + i * 317);
        kill(pid, SIGKILL);
        waitpid(pid, nullptr, 0);
        restored += save_guard::restore_if_broken(save, copies);
        const auto now = slurp(save);
        CHECK(save_guard::is_valid_sl2(now.data(), now.size()));
    }
    std::printf("  morte durante a gravacao: 40 vezes, %d com arquivo cortado e recuperado\n", restored);
    CHECK(restored > 0);
}

static void real_files(const fs::path& src, const fs::path& tmp) {
    std::string detail;
    CHECK(check_exe((tmp / "nada.exe").string(), detail) == "exe_missing");
    if (fs::exists(src / "DRAKS0005.sl2")) {
        const auto s = slurp(src / "DRAKS0005.sl2");
        CHECK(save_guard::is_valid_sl2(s.data(), s.size()));
        std::puts("  save real: valido");
    }
    if (!fs::exists(src / "DARKSOULS.exe")) return;
    auto exe = slurp(src / "DARKSOULS.exe");
    const fs::path p = tmp / "x.exe";
    auto run = [&](size_t n) { spit(p, exe, n); return check_exe(p.string(), detail); };
    CHECK(run(exe.size()).empty() && detail.find("diferente") == std::string::npos);
    CHECK(run(exe.size() / 2) == "exe_not_pe" && run(100) == "exe_not_pe");
    uint32_t pe;
    std::memcpy(&pe, &exe[0x3C], 4);
    exe[0x2000] ^= 1; // remendo no codigo: passa, com aviso no log
    CHECK(run(exe.size()).empty() && detail.find("conteudo diferente") != std::string::npos);
    exe[pe + 24 + 16] ^= 4; // outro EntryPoint
    CHECK(run(exe.size()) == "exe_version");
    uint16_t opt = 0;
    std::memcpy(&opt, &exe[pe + 20], 2);
    const size_t rsrc = pe + 24 + opt + 40 * 3;
    std::memcpy(&exe[rsrc], ".bind\0\0\0", 8);
    uint32_t va;
    std::memcpy(&va, &exe[rsrc + 12], 4);
    va += 16;
    std::memcpy(&exe[pe + 24 + 16], &va, 4);
    CHECK(run(exe.size()) == "exe_drm");
    std::puts("  EXE real: aceito; cortado, outra versao e DRM: recusados com a causa");
}

int main(int argc, char** argv) {
    const fs::path tmp = fs::temp_directory_path() / ("ds1-save-test-" + std::to_string(getpid()));
    fs::create_directories(tmp);
    times();
    saves(tmp);
    real_files(argc > 1 ? argv[1] : "/nao-existe", tmp);
    fs::remove_all(tmp);
    std::puts("save_guard_test: OK");
}
