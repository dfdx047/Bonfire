#pragma once

// Leitura de DDS e copias de Lock/Unlock de textura do ds1_d3d9.cpp. Sem D3D9 nem estado: tudo aqui roda no teste de PC
// (pc/tests/texture_util_test.cpp).

#include "dfd/rt/dxt_etc2.hpp"

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

namespace ds1::tex {

// Valores de D3DFORMAT usados aqui (d3d9types.h).
enum : uint32_t {
    kA8R8G8B8 = 21, kR5G6B5 = 23, kA1R5G5B5 = 25, kA4R4G4B4 = 26, kA8 = 28, kA16B16G16R16 = 36,
    kL8 = 50, kA8L8 = 51, kL16 = 81, kR16F = 111, kA16B16G16R16F = 113, kA32B32G32R32F = 116,
    kDXT1 = 0x31545844u, kDXT3 = 0x33545844u, kDXT5 = 0x35545844u,
};

inline bool is_dxt(uint32_t fmt) { return fmt == kDXT1 || fmt == kDXT3 || fmt == kDXT5; }

// Bytes por linha (de pixels, ou de blocos 4x4 no DXT) e quantas linhas.
inline uint32_t row_size(uint32_t fmt, uint32_t w, uint32_t h, uint32_t& out_rows) {
    if (is_dxt(fmt)) {
        out_rows = std::max(1u, (h + 3u) / 4u);
        return std::max(1u, (w + 3u) / 4u) * (fmt == kDXT1 ? 8u : 16u);
    }
    out_rows = std::max(1u, h);
    uint32_t bpp = 4;
    switch (fmt) {
        case kR5G6B5: case kA1R5G5B5: case kA4R4G4B4: case kA8L8: case kL16: case kR16F: bpp = 2; break;
        case kL8: case kA8: bpp = 1; break;
        case kA16B16G16R16F: case kA16B16G16R16: bpp = 8; break;
        case kA32B32G32R32F: bpp = 16; break;
        default: break;
    }
    return std::max(1u, w) * bpp;
}

inline void copy_rows(uint8_t* dst, size_t dst_pitch, const uint8_t* src, size_t src_pitch, size_t row_bytes,
                      uint32_t rows) {
    for (uint32_t y = 0; y < rows; ++y) std::memcpy(dst + y * dst_pitch, src + y * src_pitch, row_bytes);
}

// DXT (blocos sem folga entre linhas) -> A8R8G8B8, para GPU sem BCn.
inline void decode_dxt_to_bgra(const uint8_t* blocks, uint8_t* dst, size_t dst_pitch, uint32_t w, uint32_t h,
                               uint32_t fmt) {
    std::vector<uint8_t> rgba(static_cast<size_t>(w) * h * 4u);
    const auto e = fmt == kDXT1 ? dfd::rt::DxtFormat::DXT1
                 : fmt == kDXT3 ? dfd::rt::DxtFormat::DXT3 : dfd::rt::DxtFormat::DXT5;
    dfd::rt::decode_dxt_to_rgba8_mt(blocks, rgba.data(), w, h, e, 2);
    for (uint32_t y = 0; y < h; ++y) {
        const uint8_t* s = rgba.data() + static_cast<size_t>(y) * w * 4u;
        uint8_t* d = dst + y * dst_pitch;
        for (uint32_t x = 0; x < w; ++x, s += 4, d += 4) {
            d[0] = s[2]; d[1] = s[1]; d[2] = s[0]; d[3] = s[3];
        }
    }
}

struct DdsInfo {
    uint32_t w = 0, h = 0, mips = 1;
    uint32_t fmt = kA8R8G8B8;     // formato da textura criada
    bool convert = false;         // RGB sem formato D3D9 igual: cada pixel vira A8R8G8B8 pelas mascaras
    uint32_t src_bytes = 4;       // bytes por pixel no arquivo, com convert
    uint32_t mask_r = 0, mask_g = 0, mask_b = 0, mask_a = 0;

    // Tamanho de um nivel no arquivo (as linhas do DDS vem coladas).
    uint32_t src_row(uint32_t mw, uint32_t mh, uint32_t& rows) const {
        const uint32_t row = row_size(fmt, mw, mh, rows);
        return convert ? std::max(1u, mw) * src_bytes : row;
    }
};

inline bool parse_dds(const uint8_t* src, size_t size, DdsInfo& out) {
    if (!src || size < 128 || std::memcmp(src, "DDS ", 4) != 0) return false;
    auto u32 = [src](size_t off) { uint32_t v; std::memcpy(&v, src + off, 4); return v; };
    out = DdsInfo{};
    out.h = std::max(1u, u32(12));
    out.w = std::max(1u, u32(16));
    out.mips = std::max(1u, u32(28));
    const uint32_t flags = u32(80), fourcc = u32(84), bits = u32(88);
    if (flags & 0x4u) { // DDPF_FOURCC
        out.fmt = fourcc;
        return true;
    }
    out.mask_r = u32(92); out.mask_g = u32(96); out.mask_b = u32(100);
    out.mask_a = (flags & 0x1u) ? u32(104) : 0u; // DDPF_ALPHAPIXELS
    if (bits == 8) {
        out.fmt = (flags & 0x2u) ? kA8 : kL8; // DDPF_ALPHA
        return true;
    }
    if (bits == 16) {
        if (flags & 0x20000u) out.fmt = (flags & 0x1u) ? kA8L8 : kL16; // DDPF_LUMINANCE
        else if (out.mask_a == 0x8000u) out.fmt = kA1R5G5B5;
        else if (out.mask_a == 0xF000u) out.fmt = kA4R4G4B4;
        else out.fmt = kR5G6B5;
        return true;
    }
    out.fmt = kA8R8G8B8;
    // 24 bits nao existe como textura, e 32 bits sem alfa ou com outra ordem de cores nao e A8R8G8B8. Sem mascaras no
    // cabecalho, vale a ordem padrao (azul no primeiro byte).
    if (!(out.mask_r | out.mask_g | out.mask_b)) {
        out.mask_r = 0xFF0000u; out.mask_g = 0xFF00u; out.mask_b = 0xFFu;
        if (bits == 32) out.mask_a = 0xFF000000u;
    }
    out.src_bytes = bits == 24 ? 3u : 4u;
    out.convert = bits == 24 || out.mask_r != 0xFF0000u || out.mask_g != 0xFF00u || out.mask_b != 0xFFu ||
                  out.mask_a != 0xFF000000u;
    return true;
}

inline uint8_t channel(uint32_t px, uint32_t mask) {
    if (!mask) return 0;
    const uint32_t shift = static_cast<uint32_t>(__builtin_ctz(mask));
    const uint64_t max = mask >> shift;
    return static_cast<uint8_t>((static_cast<uint64_t>((px & mask) >> shift) * 255u + max / 2u) / max);
}

// Um nivel do DDS para o ponteiro travado do host. emu_dxt = a textura do host e A8R8G8B8 no lugar do DXT.
inline void upload_level(const DdsInfo& d, const uint8_t* src, uint8_t* dst, size_t dst_pitch, uint32_t w, uint32_t h,
                         bool emu_dxt) {
    uint32_t rows = 0;
    const uint32_t src_row = d.src_row(w, h, rows);
    if (emu_dxt) {
        decode_dxt_to_bgra(src, dst, dst_pitch, w, h, d.fmt);
    } else if (d.convert) {
        for (uint32_t y = 0; y < rows; ++y) {
            const uint8_t* s = src + static_cast<size_t>(y) * src_row;
            uint8_t* o = dst + y * dst_pitch;
            for (uint32_t x = 0; x < w; ++x, s += d.src_bytes, o += 4) {
                uint32_t px = 0;
                std::memcpy(&px, s, d.src_bytes);
                o[0] = channel(px, d.mask_b);
                o[1] = channel(px, d.mask_g);
                o[2] = channel(px, d.mask_r);
                o[3] = d.mask_a ? channel(px, d.mask_a) : 0xFFu;
            }
        }
    } else {
        copy_rows(dst, dst_pitch, src, src_row, src_row, rows);
    }
}

// Regiao travada pelo guest: o shadow guarda so ela, com o passo informado ao jogo.
struct LockRegion {
    uint32_t w = 0, h = 0;          // em pixels
    uint32_t rows = 0, row_bytes = 0;
    uint32_t pitch = 0;             // passo no shadow
    uint32_t host_pitch = 0;
    bool emu_dxt = false;

    uint32_t shadow_size() const { return pitch * rows; }

    void to_shadow(uint8_t* shadow, const uint8_t* host) const {
        if (!emu_dxt) copy_rows(shadow, pitch, host, host_pitch, row_bytes, rows);
    }
    // host aponta para o canto da regiao (como o LockRect devolve), e nao para o inicio do nivel.
    void to_host(uint8_t* host, const uint8_t* shadow) const {
        if (emu_dxt) decode_dxt_to_bgra(shadow, host, host_pitch, w, h, fmt);
        else copy_rows(host, host_pitch, shadow, pitch, row_bytes, rows);
    }
    uint32_t fmt = 0;
};

// level_w/level_h: o nivel inteiro. rect: {left, top, right, bottom} ou nullptr. host_pitch = 0 sem textura no host.
inline LockRegion make_region(uint32_t fmt, uint32_t level_w, uint32_t level_h, const int32_t* rect,
                              uint32_t host_pitch, bool emu_dxt) {
    LockRegion r;
    r.fmt = fmt;
    r.emu_dxt = emu_dxt;
    r.w = std::max(1u, level_w);
    r.h = std::max(1u, level_h);
    if (rect) {
        const int32_t l = std::clamp<int32_t>(rect[0], 0, static_cast<int32_t>(r.w));
        const int32_t t = std::clamp<int32_t>(rect[1], 0, static_cast<int32_t>(r.h));
        const int32_t rr = std::clamp<int32_t>(rect[2], l, static_cast<int32_t>(r.w));
        const int32_t b = std::clamp<int32_t>(rect[3], t, static_cast<int32_t>(r.h));
        r.w = std::max(1, rr - l);
        r.h = std::max(1, b - t);
    }
    r.row_bytes = row_size(fmt, r.w, r.h, r.rows);
    if (emu_dxt || !host_pitch) {
        r.pitch = r.row_bytes;
        r.host_pitch = host_pitch ? host_pitch : r.w * 4u;
    } else {
        r.pitch = r.host_pitch = host_pitch;
        r.row_bytes = std::min(r.row_bytes, host_pitch);
    }
    return r;
}

} // namespace ds1::tex
