// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

// Pacote PT-BR opcional do DS1 PC: sobreposicao nao destrutiva dos arquivos de dvdbnd0..3.bdt.
//
// O DARKSOULS.exe nao le arquivos soltos: cada arquivo do jogo e uma faixa de um dvdbndN.bdt, achada pelo
// dvdbndN.bhd5 (cabecalho "BHD5", buckets {count, offset} e entradas de 16 bytes
// {u32 hash do caminho, u32 tamanho, u64 offset no .bdt}; hash FromSoftware: caminho em minusculas com '/',
// h = h*37 + c em 32 bits, ex.: "/msg/english/menu.msgbnd.dcx").
//
// Com DS1_PC_PTBR=1 e a pasta do pacote presente (DS1_PC_PTBR_DIR, ou <REX_APP_DIR>/mods/ds1_pc/ptbr),
// cada arquivo da pasta (ex.: msg/ENGLISH/menu.msgbnd.dcx) tem o hash calculado. Quando o jogo le o .bhd5,
// recebe uma copia em memoria com o tamanho novo e um offset virtual depois do fim do .bdt correspondente;
// quando le essa faixa virtual do .bdt, recebe os bytes do arquivo do pacote. Nada no disco do jogo muda.
//
// Um arquivo sem ".dcx" cujo caminho so existe com ".dcx" no jogo (ex.: msg/ENGLISH/menu.msgbnd) e
// embrulhado em DCX/DFLT (zlib) na carga, porque o motor espera o conteudo comprimido.
//
// As APIs so sao substituidas quando o pacote esta ativo; sem ele o HLE de arquivos fica intacto.

#include "ds1_runtime.hpp"

#include "dfd/rt/ops.hpp"

#include <algorithm>
#include <array>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <string>
#include <system_error>
#include <unordered_map>
#include <vector>

#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <zlib.h>

namespace fs = std::filesystem;

namespace ds1 {

namespace {

using dfd::rt::HandleKind;
using dfd::rt::KernelObject;
using dfd::rt::KernelState;

constexpr int kNumArchives = 4;
constexpr uint64_t kVirtAlign = 16;                   // mesmo alinhamento dos offsets originais
constexpr uint64_t kMaxWrapBytes = 256ull << 20;      // limite para embrulhar em DCX na memoria
constexpr uint64_t kSigned32Limit = 0x80000000ull;    // aviso: offsets acima de 2 GiB

struct OverlayFile {
    std::string rel;             // caminho relativo no pacote (log)
    std::string host_path;       // arquivo no disco (quando data esta vazio)
    std::vector<uint8_t> data;   // conteudo embrulhado em DCX (quando aplicavel)
    uint64_t size = 0;
    bool in_memory = false;
};

struct Placement {
    uint64_t voff = 0;
    uint64_t size = 0;
    size_t file = 0;
};

struct Archive {
    bool active = false;
    uint64_t real_bdt_size = 0;
    uint64_t virt_end = 0;          // fim logico do .bdt com a sobreposicao
    std::vector<uint8_t> bhd;       // .bhd5 corrigido (mesmo tamanho do original)
    std::vector<Placement> placed;  // ordenado por voff
};

std::vector<OverlayFile> g_files;
std::array<Archive, kNumArchives> g_arch{};
bool g_active = false;

uint32_t fs_path_hash(const std::string& p) {
    uint32_t h = 0;
    for (unsigned char c : p) {
        if (c == '\\') c = '/';
        if (c >= 'A' && c <= 'Z') c = static_cast<unsigned char>(c - 'A' + 'a');
        h = h * 37u + c;
    }
    return h;
}

uint64_t align_up(uint64_t v, uint64_t a) {
    return (v + a - 1) / a * a;
}

std::string lower(std::string s) {
    for (auto& c : s) {
        if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
    }
    return s;
}

// Acha "name" na pasta do jogo sem diferenciar maiusculas/minusculas.
fs::path find_ci(const fs::path& dir, const std::string& name) {
    std::error_code ec;
    fs::path exact = dir / name;
    if (fs::is_regular_file(exact, ec)) return exact;
    const std::string want = lower(name);
    for (fs::directory_iterator it(dir, ec), end; !ec && it != end; it.increment(ec)) {
        if (lower(it->path().filename().string()) == want) return it->path();
    }
    return {};
}

bool read_whole(const fs::path& p, std::vector<uint8_t>& out, uint64_t limit) {
    std::error_code ec;
    const uint64_t sz = fs::file_size(p, ec);
    if (ec || sz > limit) return false;
    FILE* f = std::fopen(p.c_str(), "rb");
    if (!f) return false;
    out.resize(static_cast<size_t>(sz));
    const size_t got = sz ? std::fread(out.data(), 1, out.size(), f) : 0;
    std::fclose(f);
    return got == out.size();
}

uint32_t le32(const std::vector<uint8_t>& b, size_t off) {
    uint32_t v = 0;
    std::memcpy(&v, b.data() + off, 4);
    return v;
}
uint64_t le64(const std::vector<uint8_t>& b, size_t off) {
    uint64_t v = 0;
    std::memcpy(&v, b.data() + off, 8);
    return v;
}
void put_be32(std::vector<uint8_t>& b, uint32_t v) {
    b.push_back(static_cast<uint8_t>(v >> 24));
    b.push_back(static_cast<uint8_t>(v >> 16));
    b.push_back(static_cast<uint8_t>(v >> 8));
    b.push_back(static_cast<uint8_t>(v));
}

// DCX do DS1 (big-endian): DCX/DCS/DCP "DFLT"/DCA + fluxo zlib, igual ao dos arquivos originais.
bool wrap_dcx(const std::vector<uint8_t>& raw, std::vector<uint8_t>& out) {
    uLongf zcap = compressBound(static_cast<uLong>(raw.size()));
    std::vector<uint8_t> z(zcap);
    if (compress2(z.data(), &zcap, raw.data(), static_cast<uLong>(raw.size()), 9) != Z_OK) return false;
    z.resize(zcap);
    out.clear();
    out.reserve(0x4C + z.size());
    const uint8_t magic_dcx[4] = {'D', 'C', 'X', 0};
    out.insert(out.end(), magic_dcx, magic_dcx + 4);
    put_be32(out, 0x00010000u);
    put_be32(out, 0x18u);
    put_be32(out, 0x24u);
    put_be32(out, 0x24u);
    put_be32(out, 0x2Cu);
    const uint8_t magic_dcs[4] = {'D', 'C', 'S', 0};
    out.insert(out.end(), magic_dcs, magic_dcs + 4);
    put_be32(out, static_cast<uint32_t>(raw.size()));
    put_be32(out, static_cast<uint32_t>(z.size()));
    const uint8_t magic_dcp[8] = {'D', 'C', 'P', 0, 'D', 'F', 'L', 'T'};
    out.insert(out.end(), magic_dcp, magic_dcp + 8);
    put_be32(out, 0x20u);
    put_be32(out, 0x09000000u);
    put_be32(out, 0u);
    put_be32(out, 0u);
    put_be32(out, 0u);
    put_be32(out, 0x00010100u);
    const uint8_t magic_dca[4] = {'D', 'C', 'A', 0};
    out.insert(out.end(), magic_dca, magic_dca + 4);
    put_be32(out, 8u);
    out.insert(out.end(), z.begin(), z.end());
    return true;
}

struct EntryRef {
    int arch;
    uint32_t off; // posicao da entrada dentro do .bhd5
};

// Le e valida um .bhd5; preenche idx (hash -> entradas). Falha se algo nao bater com o formato do DS1.
bool load_bhd5(int n, const fs::path& bhd_path, uint64_t bdt_size, std::vector<uint8_t>& bhd,
               std::unordered_map<uint32_t, std::vector<EntryRef>>& idx) {
    if (!read_whole(bhd_path, bhd, 64ull << 20) || bhd.size() < 24) return false;
    if (std::memcmp(bhd.data(), "BHD5", 4) != 0 || bhd[4] != 0xFF) return false;
    const uint32_t file_size = le32(bhd, 12);
    const uint32_t bucket_count = le32(bhd, 16);
    const uint32_t buckets_off = le32(bhd, 20);
    if (file_size != bhd.size() || bucket_count == 0) return false;
    if (static_cast<uint64_t>(buckets_off) + static_cast<uint64_t>(bucket_count) * 8u > bhd.size()) return false;
    for (uint32_t b = 0; b < bucket_count; ++b) {
        const uint32_t cnt = le32(bhd, buckets_off + b * 8u);
        const uint32_t eoff = le32(bhd, buckets_off + b * 8u + 4u);
        if (static_cast<uint64_t>(eoff) + static_cast<uint64_t>(cnt) * 16u > bhd.size()) return false;
        for (uint32_t i = 0; i < cnt; ++i) {
            const uint32_t at = eoff + i * 16u;
            const uint32_t hash = le32(bhd, at);
            const uint32_t size = le32(bhd, at + 4u);
            const uint64_t off = le64(bhd, at + 8u);
            // Se o layout nao for {hash, size, u64 offset}, as faixas caem fora do .bdt: desliga.
            if (hash % bucket_count != b || off + size > bdt_size) return false;
            idx[hash].push_back(EntryRef{n, at});
        }
    }
    return true;
}

bool file_kind(const KernelObject& obj, int& arch, bool& is_bhd) {
    const std::string name = lower(obj.file_path.filename().string());
    if (name.size() != 11 && name.size() != 12) return false; // "dvdbndN.bdt" / "dvdbndN.bhd5"
    if (name.compare(0, 6, "dvdbnd") != 0) return false;
    const int n = name[6] - '0';
    if (n < 0 || n >= kNumArchives || !g_arch[n].active) return false;
    if (name.compare(7, std::string::npos, ".bdt") == 0) {
        is_bhd = false;
    } else if (name.compare(7, std::string::npos, ".bhd5") == 0) {
        is_bhd = true;
    } else {
        return false;
    }
    arch = n;
    return true;
}

// pread ate completar n bytes ou chegar ao fim do arquivo. -1 em erro.
ssize_t pread_full(int fd, uint8_t* dst, size_t n, uint64_t off) {
    size_t done = 0;
    while (done < n) {
        const ssize_t r = ::pread(fd, dst + done, n - done, static_cast<off_t>(off + done));
        if (r < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        if (r == 0) break;
        done += static_cast<size_t>(r);
    }
    return static_cast<ssize_t>(done);
}

// Copia [off, off+n) do arquivo da sobreposicao. Falta de bytes (arquivo encolheu) vira zero.
bool read_overlay(const OverlayFile& f, uint64_t off, uint8_t* dst, size_t n) {
    if (off >= f.size) {
        std::memset(dst, 0, n);
        return true;
    }
    const size_t avail = static_cast<size_t>(std::min<uint64_t>(n, f.size - off));
    if (f.in_memory) {
        std::memcpy(dst, f.data.data() + off, avail);
    } else {
        const int fd = ::open(f.host_path.c_str(), O_RDONLY | O_CLOEXEC);
        if (fd < 0) return false;
        const ssize_t r = pread_full(fd, dst, avail, off);
        ::close(fd);
        if (r < 0) return false;
        if (static_cast<size_t>(r) < avail) std::memset(dst + r, 0, avail - static_cast<size_t>(r));
    }
    if (avail < n) std::memset(dst + avail, 0, n - avail);
    return true;
}

// Le a faixa [pos, pos+n) do .bdt logico: parte real (pread) + faixa virtual (sobreposicao/padding).
// Devolve os bytes lidos (curto no fim logico) ou -1.
ssize_t read_bdt_logical(const Archive& a, int fd, uint8_t* dst, size_t n, uint64_t pos) {
    size_t done = 0;
    if (pos < a.real_bdt_size) {
        const size_t want = static_cast<size_t>(std::min<uint64_t>(n, a.real_bdt_size - pos));
        const ssize_t r = pread_full(fd, dst, want, pos);
        if (r < 0) return -1;
        done = static_cast<size_t>(r);
        if (done < want) return static_cast<ssize_t>(done); // .bdt real menor que o esperado: para aqui
    }
    const uint64_t end = std::min<uint64_t>(pos + n, a.virt_end);
    uint64_t cur = pos + done;
    while (cur < end) {
        // Primeira colocacao que termina depois de cur.
        auto it = std::upper_bound(a.placed.begin(), a.placed.end(), cur,
                                   [](uint64_t v, const Placement& p) { return v < p.voff + p.size; });
        if (it == a.placed.end()) break;
        if (cur < it->voff) { // padding entre o fim do .bdt/arquivo anterior e o proximo
            const uint64_t gap = std::min(end, it->voff) - cur;
            std::memset(dst + (cur - pos), 0, static_cast<size_t>(gap));
            cur += gap;
            continue;
        }
        const uint64_t chunk = std::min(end, it->voff + it->size) - cur;
        if (!read_overlay(g_files[it->file], cur - it->voff, dst + (cur - pos), static_cast<size_t>(chunk))) {
            return -1;
        }
        cur += chunk;
    }
    return static_cast<ssize_t>(cur > pos ? cur - pos : 0);
}

bool guest_range_ok(uint32_t va, uint32_t n) {
    return static_cast<uint64_t>(va) + n <= 0x100000000ull;
}

// ---------------------------------------------------------------------------------------------
// APIs substituidas (so com o pacote ativo). Fora dos dvdbnd, repetem o HLE base do DFDRecomp.
// ---------------------------------------------------------------------------------------------

void ptbr_ReadFile(X86Context& ctx, uint8_t* base) {
    const uint32_t h = arg(ctx, base, 0);
    const uint32_t buf_va = arg(ctx, base, 1);
    const uint32_t nbytes = arg(ctx, base, 2);
    const uint32_t read_p = arg(ctx, base, 3);
    const uint32_t ov_va = arg(ctx, base, 4);
    auto obj = KernelState::instance().get_object(h);
    if (!obj || obj->kind != HandleKind::File || obj->fd < 0 || !guest_range_ok(buf_va, nbytes)) {
        ret_stdcall(ctx, 5, 0u);
        return;
    }
    const int fd = obj->fd;
    uint8_t* dst = base + buf_va;
    int arch = -1;
    bool is_bhd = false;
    const bool tracked = file_kind(*obj, arch, is_bhd);

    uint64_t pos = 0;
    if (ov_va) {
        pos = (static_cast<uint64_t>(rd32(base, ov_va + 12u)) << 32) | rd32(base, ov_va + 8u);
    } else if (tracked) {
        const off_t cur = ::lseek(fd, 0, SEEK_CUR);
        if (cur < 0) {
            ret_stdcall(ctx, 5, 0u);
            return;
        }
        pos = static_cast<uint64_t>(cur);
    }

    ssize_t r = 0;
    if (tracked && !is_bhd && pos + nbytes > g_arch[arch].real_bdt_size) {
        r = read_bdt_logical(g_arch[arch], fd, dst, nbytes, pos);
        if (r < 0) {
            ret_stdcall(ctx, 5, 0u);
            return;
        }
        if (!ov_va) ::lseek(fd, static_cast<off_t>(pos + static_cast<uint64_t>(r)), SEEK_SET);
    } else {
        r = ov_va ? ::pread(fd, dst, nbytes, static_cast<off_t>(pos)) : ::read(fd, dst, nbytes);
        if (r < 0) {
            ret_stdcall(ctx, 5, 0u);
            return;
        }
        if (tracked && is_bhd) {
            // Troca os bytes lidos pelos do .bhd5 corrigido (mesmo tamanho; so as entradas mudam).
            const auto& bhd = g_arch[arch].bhd;
            if (pos < bhd.size()) {
                const size_t cnt = static_cast<size_t>(std::min<uint64_t>(static_cast<uint64_t>(r), bhd.size() - pos));
                std::memcpy(dst, bhd.data() + pos, cnt);
            }
        }
    }
    if (ov_va) {
        wr32(base, ov_va + 0u, 0u);
        wr32(base, ov_va + 4u, static_cast<uint32_t>(r));
        if (const uint32_t hev = rd32(base, ov_va + 16u)) KernelState::instance().set_event(hev);
    }
    if (read_p) wr32(base, read_p, static_cast<uint32_t>(r));
    KernelState::set_last_error(0u);
    ret_stdcall(ctx, 5, 1u);
}

void ptbr_SetFilePointer(X86Context& ctx, uint8_t* base) {
    const uint32_t h = arg(ctx, base, 0);
    const int32_t dist = static_cast<int32_t>(arg(ctx, base, 1));
    const uint32_t hi_ptr = arg(ctx, base, 2);
    const uint32_t method = arg(ctx, base, 3);
    auto obj = KernelState::instance().get_object(h);
    if (!obj || obj->kind != HandleKind::File || obj->fd < 0) {
        ret_stdcall(ctx, 4, 0xFFFFFFFFu);
        return;
    }
    int64_t off64 = dist;
    if (hi_ptr) {
        const int32_t hi = static_cast<int32_t>(rd32(base, hi_ptr));
        off64 = static_cast<int64_t>((static_cast<uint64_t>(static_cast<uint32_t>(hi)) << 32) |
                                     static_cast<uint32_t>(dist));
    }
    int whence = (method == 1u) ? SEEK_CUR : (method == 2u ? SEEK_END : SEEK_SET);
    int arch = -1;
    bool is_bhd = false;
    if (whence == SEEK_END && file_kind(*obj, arch, is_bhd) && !is_bhd) {
        // FILE_END do .bdt e o fim logico (com a sobreposicao).
        off64 += static_cast<int64_t>(g_arch[arch].virt_end);
        whence = SEEK_SET;
    }
    const off_t res = ::lseek(obj->fd, static_cast<off_t>(off64), whence);
    if (res < 0) {
        ret_stdcall(ctx, 4, 0xFFFFFFFFu);
        return;
    }
    if (hi_ptr) wr32(base, hi_ptr, static_cast<uint32_t>(static_cast<uint64_t>(res) >> 32));
    ret_stdcall(ctx, 4, static_cast<uint32_t>(res));
}

void ptbr_GetFileInformationByHandle(X86Context& ctx, uint8_t* base) {
    const uint32_t h = arg(ctx, base, 0);
    const uint32_t p = arg(ctx, base, 1);
    auto obj = KernelState::instance().get_object(h);
    if (p) {
        std::memset(base + p, 0, 52);
        wr32(base, p + 0, 0x80u);
        if (obj && obj->kind == HandleKind::File && obj->fd >= 0) {
            struct stat st{};
            if (::fstat(obj->fd, &st) == 0) {
                wr32(base, p + 0, S_ISDIR(st.st_mode) ? 0x10u : 0x80u);
                uint64_t sz = static_cast<uint64_t>(st.st_size);
                int arch = -1;
                bool is_bhd = false;
                if (file_kind(*obj, arch, is_bhd) && !is_bhd) sz = g_arch[arch].virt_end;
                wr32(base, p + 32, static_cast<uint32_t>(sz >> 32));
                wr32(base, p + 36, static_cast<uint32_t>(sz & 0xFFFFFFFFu));
            }
        }
    }
    ret_stdcall(ctx, 2, 1u);
}

struct Candidate {
    size_t file = 0;
    bool exact = false; // nome igual ao do jogo (sem embrulho DCX)
};

} // namespace

bool init_ptbr_overlay(const std::string& game_dir) {
    const char* on = std::getenv("DS1_PC_PTBR");
    if (!on || on[0] != '1') return false;

    fs::path dir;
    if (const char* d = std::getenv("DS1_PC_PTBR_DIR"); d && d[0]) {
        dir = d;
    } else if (const char* app = std::getenv("REX_APP_DIR"); app && app[0]) {
        dir = fs::path(app) / "mods" / "ds1_pc" / "ptbr";
    }
    std::error_code ec;
    if (dir.empty() || !fs::is_directory(dir, ec)) {
        std::fprintf(stderr, "[DS1-PTBR] pacote ligado, mas a pasta nao existe (%s): jogo original\n", dir.c_str());
        return false;
    }

    // 1. Indice de todas as entradas dos .bhd5 (hash -> entradas).
    std::unordered_map<uint32_t, std::vector<EntryRef>> idx;
    const fs::path gdir(game_dir);
    for (int n = 0; n < kNumArchives; ++n) {
        char name[16];
        std::snprintf(name, sizeof(name), "dvdbnd%d.bhd5", n);
        const fs::path bhd_path = find_ci(gdir, name);
        std::snprintf(name, sizeof(name), "dvdbnd%d.bdt", n);
        const fs::path bdt_path = find_ci(gdir, name);
        if (bhd_path.empty() || bdt_path.empty()) continue;
        const uint64_t bdt_size = fs::file_size(bdt_path, ec);
        if (ec) continue;
        std::unordered_map<uint32_t, std::vector<EntryRef>> one;
        Archive& a = g_arch[n];
        if (!load_bhd5(n, bhd_path, bdt_size, a.bhd, one)) {
            std::fprintf(stderr, "[DS1-PTBR] %s com formato inesperado: ignorado\n", bhd_path.c_str());
            a.bhd.clear();
            continue;
        }
        a.real_bdt_size = bdt_size;
        for (auto& [hash, refs] : one) {
            auto& dst = idx[hash];
            dst.insert(dst.end(), refs.begin(), refs.end());
        }
    }
    if (idx.empty()) {
        std::fprintf(stderr, "[DS1-PTBR] nenhum dvdbnd*.bhd5 valido em %s\n", game_dir.c_str());
        return false;
    }

    // 2. Arquivos do pacote -> hash. Aceita o nome exato do jogo, o mesmo sem ".dcx" (embrulhado aqui) e um
    //    primeiro diretorio sobrando (ex.: DATA/msg/...).
    std::unordered_map<uint32_t, Candidate> chosen;
    size_t ignored = 0;
    fs::recursive_directory_iterator it(dir, fs::directory_options::skip_permission_denied, ec), end;
    for (; !ec && it != end; it.increment(ec)) {
        if (!it->is_regular_file(ec)) continue;
        const fs::path p = it->path();
        const std::string fname = p.filename().string();
        if (fname.empty() || fname[0] == '.') continue;
        std::string rel = fs::relative(p, dir, ec).generic_string();
        if (ec || rel.empty() || rel.find("..") != std::string::npos) {
            ec.clear();
            continue;
        }
        const uint64_t fsize = fs::file_size(p, ec);
        if (ec || fsize == 0 || fsize >= 0xFFFFFFFFull) {
            ec.clear();
            ++ignored;
            continue;
        }

        std::vector<std::string> tries{rel};
        if (auto slash = rel.find('/'); slash != std::string::npos) tries.push_back(rel.substr(slash + 1));
        uint32_t hash = 0;
        bool exact = false, found = false;
        for (const auto& t : tries) {
            if (idx.count(fs_path_hash("/" + t))) {
                hash = fs_path_hash("/" + t);
                exact = true;
                found = true;
                break;
            }
            if (idx.count(fs_path_hash("/" + t + ".dcx"))) {
                hash = fs_path_hash("/" + t + ".dcx");
                found = true;
                break;
            }
        }
        if (!found) {
            std::fprintf(stderr, "[DS1-PTBR] sem correspondente no jogo: %s\n", rel.c_str());
            ++ignored;
            continue;
        }
        auto prev = chosen.find(hash);
        if (prev != chosen.end() && (prev->second.exact || !exact)) {
            std::fprintf(stderr, "[DS1-PTBR] duplicado (mantido %s): %s\n",
                         g_files[prev->second.file].rel.c_str(), rel.c_str());
            continue;
        }

        OverlayFile f;
        f.rel = rel;
        f.host_path = p.string();
        f.size = fsize;
        if (!exact) {
            std::vector<uint8_t> raw;
            if (!read_whole(p, raw, kMaxWrapBytes)) {
                std::fprintf(stderr, "[DS1-PTBR] nao consegui ler %s para embrulhar em DCX\n", rel.c_str());
                ++ignored;
                continue;
            }
            if (raw.size() >= 4 && std::memcmp(raw.data(), "DCX\0", 4) == 0) {
                f.data.swap(raw); // ja e DCX, so faltava a extensao
            } else if (!wrap_dcx(raw, f.data)) {
                std::fprintf(stderr, "[DS1-PTBR] falha ao comprimir %s\n", rel.c_str());
                ++ignored;
                continue;
            }
            f.in_memory = true;
            f.size = f.data.size();
            f.host_path.clear();
        }
        if (prev != chosen.end()) {
            g_files[prev->second.file] = std::move(f); // o nome exato substitui o embrulhado
        } else {
            g_files.push_back(std::move(f));
            chosen[hash] = Candidate{g_files.size() - 1, exact};
        }
    }

    // 3. Coloca cada arquivo depois do fim de cada .bdt que o referencia e corrige as entradas do .bhd5.
    std::array<uint64_t, kNumArchives> cursor{};
    for (int n = 0; n < kNumArchives; ++n) cursor[n] = align_up(g_arch[n].real_bdt_size, kVirtAlign);
    size_t patched = 0;
    for (const auto& [hash, cand] : chosen) {
        const OverlayFile& f = g_files[cand.file];
        std::array<int64_t, kNumArchives> voff_by_arch;
        voff_by_arch.fill(-1);
        for (const EntryRef& ref : idx[hash]) {
            Archive& a = g_arch[ref.arch];
            if (voff_by_arch[ref.arch] < 0) {
                voff_by_arch[ref.arch] = static_cast<int64_t>(cursor[ref.arch]);
                a.placed.push_back(Placement{cursor[ref.arch], f.size, cand.file});
                a.virt_end = cursor[ref.arch] + f.size; // fim logico = fim do ultimo arquivo (sem padding)
                cursor[ref.arch] = align_up(a.virt_end, kVirtAlign);
                a.active = true;
            }
            const uint32_t sz32 = static_cast<uint32_t>(f.size);
            const uint64_t off64 = static_cast<uint64_t>(voff_by_arch[ref.arch]);
            std::memcpy(a.bhd.data() + ref.off + 4u, &sz32, 4);
            std::memcpy(a.bhd.data() + ref.off + 8u, &off64, 8);
            ++patched;
            DS1_DLOG("[DS1-PTBR] %s -> dvdbnd%d hash=0x%08X %u bytes @0x%llX%s\n", f.rel.c_str(),
                         ref.arch, hash, sz32, static_cast<unsigned long long>(off64),
                         f.in_memory ? " (DCX gerado)" : "");
        }
    }
    for (int n = 0; n < kNumArchives; ++n) {
        Archive& a = g_arch[n];
        if (!a.active) {
            a.bhd.clear();
            a.bhd.shrink_to_fit();
            continue;
        }
        std::sort(a.placed.begin(), a.placed.end(),
                  [](const Placement& x, const Placement& y) { return x.voff < y.voff; });
        if (a.virt_end > kSigned32Limit) {
            std::fprintf(stderr, "[DS1-PTBR] AVISO: dvdbnd%d passa de 2 GiB com a sobreposicao (%llu bytes)\n", n,
                         static_cast<unsigned long long>(a.virt_end));
        }
        g_active = true;
    }
    std::fprintf(stderr, "[DS1-PTBR] pacote %s: %zu arquivo(s), %zu entrada(s) corrigida(s), %zu ignorado(s)\n",
                 dir.c_str(), chosen.size(), patched, ignored);
    return g_active;
}

void register_ds1_ptbr_overlay(const std::string& game_dir) {
    if (!init_ptbr_overlay(game_dir)) return;
    auto& rt = dfd::rt::Runtime::instance();
    rt.register_api("kernel32.dll", "ReadFile", ptbr_ReadFile);
    rt.register_api("kernel32.dll", "SetFilePointer", ptbr_SetFilePointer);
    rt.register_api("kernel32.dll", "GetFileInformationByHandle", ptbr_GetFileInformationByHandle);
}

} // namespace ds1
