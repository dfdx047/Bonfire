// X9: a identidade do codigo tem de ser a mesma num dump diferente da mesma revisao e mudar com um byte de codigo.
// Uso: tools/xex_code_id/run.sh (le os executaveis do desenvolvedor em assets/, que nao vao para o git).
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iterator>
#include <vector>

#include "xex_image.h"

namespace {
using Bytes = std::vector<uint8_t>;

uint32_t Be32(const uint8_t* p) { return uint32_t(p[0]) << 24 | uint32_t(p[1]) << 16 | uint32_t(p[2]) << 8 | p[3]; }

// O mesmo executavel gravado sem cifra e sem compressao, como fazem algumas ferramentas de dump.
Bytes Plain(const Bytes& xex, const Bytes& pe) {
  Bytes out(xex.begin(), xex.begin() + Be32(&xex[0x8]));
  for (uint32_t i = 0, n = Be32(&xex[0x14]); i < n; ++i) {
    const uint8_t* h = &xex[0x18 + i * 8];
    if (Be32(h) == 0x000003FF) std::memcpy(&out[Be32(h + 4)], "\0\0\0\x08\0\0\0\0", 8);
  }
  out.insert(out.end(), pe.begin(), pe.end());
  return out;
}

uint64_t Id(const Bytes& xex) { return souls::XexCodeId(souls::ReadXexImage(xex.data(), xex.size())); }

int Check(bool ok, const char* what) {
  std::printf("  %s: %s\n", ok ? "passou" : "FALHOU", what);
  return ok ? 0 : 1;
}
}  // namespace

int main(int argc, char** argv) {
  int bad = 0;
  for (int i = 1; i + 1 < argc; i += 2) {
    std::ifstream f(argv[i], std::ios::binary);
    const Bytes xex((std::istreambuf_iterator<char>(f)), {});
    const souls::XexImage image = souls::ReadXexImage(xex.data(), xex.size());
    char id[17];
    std::snprintf(id, sizeof(id), "%016llX", static_cast<unsigned long long>(souls::XexCodeId(image)));
    std::printf("%s: %s\n", argv[i], id);
    if (image.pe.empty()) return std::printf("  FALHOU: %s\n", image.error.c_str()), 1;
    bad += Check(!std::strcmp(id, argv[i + 1]), "igual ao que o app espera (SoulsGame.knownXexCodeId)");

    const Bytes plain = Plain(xex, image.pe);
    bad += Check(plain != xex && Id(plain) == souls::XexCodeId(image), "dump sem cifra nem compressao tem a mesma identidade");

    // Um byte no meio da primeira secao executavel.
    const Bytes& pe = image.pe;
    auto le32 = [&pe](size_t at) { return pe[at] | pe[at + 1] << 8 | pe[at + 2] << 16 | uint32_t(pe[at + 3]) << 24; };
    const size_t nt = le32(0x3C);
    size_t section = nt + 24 + (le32(nt + 20) & 0xFFFF);
    while (!(le32(section + 36) & 0x20000000u)) section += 40;
    Bytes other = pe;
    other[le32(section + 12) + le32(section + 8) / 2] ^= 1;
    bad += Check(Id(Plain(xex, other)) != souls::XexCodeId(image), "um byte de codigo diferente muda a identidade");
    bad += Check(Id(Bytes(xex.begin(), xex.begin() + xex.size() / 2)) == 0, "arquivo cortado nao tem identidade");
  }
  return bad ? 1 : 0;
}
