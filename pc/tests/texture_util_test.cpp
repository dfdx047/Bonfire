// Teste de PC das copias de textura (P3, P4, P5). Rodar: bash pc/tests/run.sh (compila com ASan/UBSan).
#include "ds1_texture_util.hpp"

#include <cstdio>
#include <cstdlib>

using namespace ds1::tex;

#define CHECK(c) do { if (!(c)) { std::printf("FALHOU %s:%d: %s\n", __FILE__, __LINE__, #c); std::exit(1); } } while (0)

static std::vector<uint8_t> dds_header(uint32_t w, uint32_t h, uint32_t mips, uint32_t flags, uint32_t fourcc, uint32_t bits,
                                       uint32_t r, uint32_t g, uint32_t b, uint32_t a) {
    std::vector<uint8_t> v(128);
    std::memcpy(v.data(), "DDS ", 4);
    auto put = [&](size_t off, uint32_t x) { std::memcpy(v.data() + off, &x, 4); };
    put(12, h); put(16, w); put(28, mips); put(80, flags); put(84, fourcc); put(88, bits);
    put(92, r); put(96, g); put(100, b); put(104, a);
    return v;
}

// Cubemap de 24 bits: as seis faces cabem no arquivo e cada uma sai com a sua cor.
static void cube24() {
    const uint32_t edge = 8, mips = 4;
    auto file = dds_header(edge, edge, mips, 0x40, 0, 24, 0xFF0000, 0xFF00, 0xFF, 0);
    for (uint32_t f = 0; f < 6; ++f)
        for (uint32_t m = 0, e = edge; m < mips; ++m, e = std::max(1u, e / 2))
            for (uint32_t i = 0; i < e * e; ++i) { file.push_back(10 + f); file.push_back(20 + f); file.push_back(30 + f); }
    DdsInfo d;
    CHECK(parse_dds(file.data(), file.size(), d));
    CHECK(d.fmt == kA8R8G8B8 && d.convert && d.src_bytes == 3);
    size_t off = 128;
    for (uint32_t f = 0; f < 6; ++f) {
        for (uint32_t m = 0, e = edge; m < mips; ++m, e = std::max(1u, e / 2)) {
            uint32_t rows = 0;
            const size_t need = size_t(d.src_row(e, e, rows)) * rows;
            CHECK(off + need <= file.size());
            const size_t pitch = e * 4 + 16; // passo do host com folga
            std::vector<uint8_t> out(pitch * e, 0xCD);
            upload_level(d, file.data() + off, out.data(), pitch, e, e, false);
            for (uint32_t y = 0; y < e; ++y) {
                for (uint32_t x = 0; x < e; ++x) {
                    const uint8_t* p = &out[y * pitch + x * 4];
                    CHECK(p[0] == 10 + f && p[1] == 20 + f && p[2] == 30 + f && p[3] == 255);
                }
                CHECK(out[y * pitch + e * 4] == 0xCD);
            }
            off += need;
        }
    }
    CHECK(off == file.size());
}

static void masks32() {
    DdsInfo d;
    auto h = dds_header(1, 1, 1, 0x41, 0, 32, 0xFF0000, 0xFF00, 0xFF, 0xFF000000);
    CHECK(parse_dds(h.data(), h.size(), d) && !d.convert && d.fmt == kA8R8G8B8);
    h = dds_header(1, 1, 1, 0x41, 0, 32, 0xFF, 0xFF00, 0xFF0000, 0xFF000000); // A8B8G8R8
    CHECK(parse_dds(h.data(), h.size(), d) && d.convert);
    const uint8_t px[4] = {1, 2, 3, 4};
    uint8_t out[4];
    upload_level(d, px, out, 4, 1, 1, false);
    CHECK(out[0] == 3 && out[1] == 2 && out[2] == 1 && out[3] == 4);
    h = dds_header(1, 1, 1, 0x40, 0, 32, 0xFF0000, 0xFF00, 0xFF, 0); // X8R8G8B8: alfa opaco
    CHECK(parse_dds(h.data(), h.size(), d) && d.convert);
    upload_level(d, px, out, 4, 1, 1, false);
    CHECK(out[0] == 1 && out[1] == 2 && out[2] == 3 && out[3] == 255);
    h = dds_header(1, 1, 1, 0x4, kDXT5, 0, 0, 0, 0, 0);
    CHECK(parse_dds(h.data(), h.size(), d) && !d.convert && d.fmt == kDXT5);
    h[0] = 'X';
    CHECK(!parse_dds(h.data(), h.size(), d));
}

// Retangulo (128,128)-(256,256) em 256x256: o host devolve o ponteiro do canto. O vetor do nivel tem o tamanho exato, e o
// ASan acusa um byte alem.
static void partial_lock() {
    const uint32_t w = 256, h = 256, pitch = w * 4;
    std::vector<uint8_t> level(size_t(pitch) * h, 0x11);
    const int32_t rc[4] = {128, 128, 256, 256};
    const auto r = make_region(kA8R8G8B8, w, h, rc, pitch, false);
    CHECK(r.w == 128 && r.h == 128 && r.rows == 128 && r.row_bytes == 512 && r.pitch == pitch);
    std::vector<uint8_t> shadow(r.shadow_size(), 0x22);
    r.to_host(level.data() + 128 * pitch + 128 * 4, shadow.data());
    for (uint32_t y = 0; y < h; ++y)
        for (uint32_t x = 0; x < w; ++x)
            CHECK(level[y * pitch + x * 4] == ((x >= 128 && y >= 128) ? 0x22 : 0x11));
    std::fill(shadow.begin(), shadow.end(), 0);
    r.to_shadow(shadow.data(), level.data() + 128 * pitch + 128 * 4);
    CHECK(shadow[0] == 0x22 && shadow[127 * pitch + 511] == 0x22 && shadow[512] == 0);

    const auto full = make_region(kDXT1, 256, 256, nullptr, 512, false);
    CHECK(full.rows == 64 && full.row_bytes == 512 && full.shadow_size() == 32768);
    const int32_t bad[4] = {-5, 300, 1000, 2};
    const auto c = make_region(kA8R8G8B8, w, h, bad, pitch, false);
    CHECK(c.w <= w && c.h >= 1);
}

// DXT emulado, inclusive niveis menores que um bloco e retangulo: bloco DXT1 todo vermelho.
static void emulated_dxt() {
    const uint8_t red[8] = {0x00, 0xF8, 0x00, 0xF8, 0, 0, 0, 0};
    for (uint32_t e : {16u, 8u, 4u, 2u, 1u}) {
        const auto r = make_region(kDXT1, e, e, nullptr, e * 4, true);
        std::vector<uint8_t> shadow(r.shadow_size());
        for (size_t i = 0; i < shadow.size(); i += 8) std::memcpy(&shadow[i], red, 8);
        std::vector<uint8_t> host(size_t(e) * e * 4, 0);
        r.to_host(host.data(), shadow.data());
        for (size_t i = 0; i < host.size(); i += 4)
            CHECK(host[i] == 0 && host[i + 1] == 0 && host[i + 2] == 255 && host[i + 3] == 255);
    }
    const int32_t rc[4] = {8, 8, 16, 16};
    const auto r = make_region(kDXT1, 16, 16, rc, 64, true);
    CHECK(r.rows == 2 && r.row_bytes == 16 && r.shadow_size() == 32);
    std::vector<uint8_t> shadow(32), host(64 * 16, 7);
    for (size_t i = 0; i < 32; i += 8) std::memcpy(&shadow[i], red, 8);
    r.to_host(host.data() + 8 * 64 + 32, shadow.data());
    CHECK(host[7 * 64 + 34] == 7 && host[8 * 64 + 28] == 7 && host[8 * 64 + 34] == 255 && host[15 * 64 + 62] == 255);
}

int main() {
    cube24();
    masks32();
    partial_lock();
    emulated_dxt();
    std::puts("texture_util_test: OK");
}
