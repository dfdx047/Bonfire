#include "ds1_exe_check.hpp"

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <vector>

namespace ds1 {
namespace {

struct Section { const char* name; uint32_t va, vsize; uint64_t hash; };

// O executavel da recompilacao (pc/ds1_pc.toml): SHA-1 06f31203..., 17.616.896 bytes.
constexpr uint32_t kTimestamp = 0x557F2FD0u, kEntry = 0x6BE41Cu, kImageBase = 0x400000u, kImageSize = 0x11C2000u;
constexpr Section kSections[] = {
    {".text", 0x1000u, 0xCCAC36u, 0x1D5CED0F68E4FCDCull},
    {".rdata", 0xCCC000u, 0x1DD5B8u, 0x3159CEAF1065739Eull},
    {".data", 0xEAA000u, 0x1678BCu, 0xD348FDFF3DA94229ull},
};

uint64_t fnv1a(const uint8_t* p, size_t n) {
    uint64_t h = 0xCBF29CE484222325ull;
    for (size_t i = 0; i < n; ++i) h = (h ^ p[i]) * 0x100000001B3ull;
    return h;
}

} // namespace

std::string check_exe(const std::string& path, std::string& detail) {
    std::FILE* f = std::fopen(path.c_str(), "rb");
    if (!f) { detail = "nao abriu " + path; return "exe_missing"; }
    std::vector<uint8_t> d;
    std::fseek(f, 0, SEEK_END);
    const long len = std::ftell(f);
    std::rewind(f);
    if (len > 0 && len < (256 << 20)) {
        d.resize(static_cast<size_t>(len));
        if (std::fread(d.data(), 1, d.size(), f) != d.size()) d.clear();
    }
    std::fclose(f);
    char buf[256];
    std::snprintf(buf, sizeof(buf), "%ld bytes", len);
    detail = buf;

    auto u16 = [&](size_t o) { uint16_t v = 0; if (o + 2 <= d.size()) std::memcpy(&v, &d[o], 2); return v; };
    auto u32 = [&](size_t o) { uint32_t v = 0; if (o + 4 <= d.size()) std::memcpy(&v, &d[o], 4); return v; };
    const size_t pe = u32(0x3C);
    if (d.size() < 1024 || u16(0) != 0x5A4Du || pe + 256 > d.size() || u32(pe) != 0x4550u || u16(pe + 4) != 0x14Cu ||
        u16(pe + 24) != 0x10Bu)
        return "exe_not_pe";

    const uint32_t count = u16(pe + 6), ts = u32(pe + 8), opt_size = u16(pe + 20);
    const size_t opt = pe + 24;
    const uint32_t entry = u32(opt + 16), image_base = u32(opt + 28), image_size = u32(opt + 56);
    std::snprintf(buf, sizeof(buf), ", timestamp=0x%08X entry=0x%08X base=0x%08X imagem=0x%X", ts, entry, image_base, image_size);
    detail += buf;
    if (ts != kTimestamp) detail += " (timestamp diferente)";

    bool drm = false, cut = false;
    size_t matched = 0;
    for (uint32_t i = 0; i < count; ++i) {
        const size_t s = opt + opt_size + 40u * i;
        if (s + 40 > d.size()) { cut = true; break; }
        char name[9] = {};
        std::memcpy(name, &d[s], 8);
        const uint32_t vsize = u32(s + 8), va = u32(s + 12), raw = u32(s + 16), off = u32(s + 20);
        if (static_cast<uint64_t>(off) + raw > d.size()) cut = true;
        if (std::strcmp(name, ".bind") == 0 && entry >= va && entry < va + std::max(vsize, raw)) drm = true;
        for (const Section& k : kSections) {
            if (std::strcmp(name, k.name) != 0) continue;
            const bool same_map = va == k.va && vsize == k.vsize;
            matched += same_map;
            const uint64_t h = cut ? 0 : fnv1a(&d[off], raw);
            std::snprintf(buf, sizeof(buf), "; %s 0x%X+0x%X hash=%016llX%s", name, va, vsize,
                          static_cast<unsigned long long>(h), !same_map ? " (mapa diferente)" : h != k.hash ? " (conteudo diferente)" : "");
            detail += buf;
        }
    }
    if (drm) return "exe_drm";
    if (cut) return "exe_not_pe";
    if (entry != kEntry || image_base != kImageBase || image_size != kImageSize || matched != std::size(kSections))
        return "exe_version";
    return "";
}

} // namespace ds1
