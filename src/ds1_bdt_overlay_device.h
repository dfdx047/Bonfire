// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#pragma once

#include <algorithm>
#include <cctype>
#include <cstdint>
#include <cstring>
#include <filesystem>
#include <memory>
#include <span>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

#include <fcntl.h>
#include <unistd.h>

#include <rex/filesystem.h>
#include <rex/filesystem/device.h>
#include <rex/filesystem/devices/host_path_device.h>
#include <rex/filesystem/entry.h>
#include <rex/filesystem/file.h>
#include <rex/filesystem/vfs.h>
#include <rex/logging.h>
#include <rex/math.h>
#include <rex/string.h>
#include <rex/system/xtypes.h>

namespace souls::ds1_overlay {

namespace fs = std::filesystem;
using namespace rex::filesystem;
using rex::X_STATUS;

inline uint32_t ReadBe32(const uint8_t* p) {
  return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) |
         (uint32_t(p[2]) << 8) | uint32_t(p[3]);
}

inline uint64_t ReadBe64(const uint8_t* p) {
  return (uint64_t(ReadBe32(p)) << 32) | uint64_t(ReadBe32(p + 4));
}

inline void WriteBe32(uint8_t* p, uint32_t v) {
  p[0] = uint8_t(v >> 24);
  p[1] = uint8_t(v >> 16);
  p[2] = uint8_t(v >> 8);
  p[3] = uint8_t(v);
}

inline void WriteBe64(uint8_t* p, uint64_t v) {
  WriteBe32(p, uint32_t(v >> 32));
  WriteBe32(p + 4, uint32_t(v));
}

inline uint32_t FromSoftPathHash(const std::string& path) {
  uint32_t h = 0;
  for (unsigned char c : path) {
    if (c == '\\') c = '/';
    if (c >= 'A' && c <= 'Z') c = static_cast<unsigned char>(c - 'A' + 'a');
    h = h * 37u + c;
  }
  return h;
}

inline uint64_t AlignUp(uint64_t v, uint64_t a) {
  return (v + a - 1) / a * a;
}

inline ssize_t PreadFull(int fd, uint8_t* dst, size_t n, uint64_t off) {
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

struct OverlayFileData {
  std::string rel;
  std::string host_path;
  std::vector<uint8_t> mem;
  uint64_t size = 0;
  bool in_memory = false;
  // Trecho dentro do .bdt de um pacote: descritor aberto pelo dispositivo.
  int pack_fd = -1;
  uint64_t pack_off = 0;
};

struct Placement {
  uint64_t voff = 0;
  uint64_t size = 0;
  size_t file_idx = 0;
};

struct VirtualArchiveState {
  std::vector<uint8_t> bhd_bytes;
  uint64_t real_bdt_size = 0;
  uint64_t virt_bdt_size = 0;
  std::vector<OverlayFileData> files;
  std::vector<Placement> placed;
  Entry* base_bdt_entry = nullptr;
};

class VirtualBhdFile final : public File {
 public:
  VirtualBhdFile(uint32_t access, Entry* entry, const std::vector<uint8_t>* data)
      : File(access, entry), data_(data) {}
  void Destroy() override { delete this; }

  X_STATUS ReadSync(std::span<uint8_t> buffer, size_t byte_offset,
                    size_t* out_bytes_read) override {
    if (!(file_access_ & (FileAccess::kGenericRead | FileAccess::kFileReadData))) {
      return X_STATUS_ACCESS_DENIED;
    }
    if (byte_offset >= data_->size()) {
      if (out_bytes_read) *out_bytes_read = 0;
      return X_STATUS_END_OF_FILE;
    }
    const size_t n = std::min(buffer.size(), data_->size() - byte_offset);
    if (n > 0) std::memcpy(buffer.data(), data_->data() + byte_offset, n);
    if (out_bytes_read) *out_bytes_read = n;
    return X_STATUS_SUCCESS;
  }

  X_STATUS WriteSync(std::span<const uint8_t>, size_t, size_t*) override {
    return X_STATUS_ACCESS_DENIED;
  }

 private:
  const std::vector<uint8_t>* data_;
};

class VirtualBdtFile final : public File {
 public:
  VirtualBdtFile(uint32_t access, Entry* entry, const VirtualArchiveState* state, File* base_file)
      : File(access, entry), state_(state), base_file_(base_file) {}

  ~VirtualBdtFile() override {
    if (base_file_) {
      base_file_->Destroy();
      base_file_ = nullptr;
    }
  }

  void Destroy() override { delete this; }

  X_STATUS ReadSync(std::span<uint8_t> buffer, size_t byte_offset,
                    size_t* out_bytes_read) override {
    if (!(file_access_ & (FileAccess::kGenericRead | FileAccess::kFileReadData))) {
      return X_STATUS_ACCESS_DENIED;
    }
    if (byte_offset >= state_->virt_bdt_size) {
      if (out_bytes_read) *out_bytes_read = 0;
      return X_STATUS_END_OF_FILE;
    }

    const size_t want =
        static_cast<size_t>(std::min<uint64_t>(buffer.size(), state_->virt_bdt_size - byte_offset));
    size_t done = 0;
    uint64_t pos = byte_offset;

    if (pos < state_->real_bdt_size) {
      const size_t real_want =
          static_cast<size_t>(std::min<uint64_t>(want, state_->real_bdt_size - pos));
      size_t real_read = 0;
      const X_STATUS st = base_file_->ReadSync(buffer.subspan(0, real_want), pos, &real_read);
      if (XFAILED(st)) return st;
      done += real_read;
      pos += real_read;
      if (real_read < real_want) {
        if (out_bytes_read) *out_bytes_read = done;
        return X_STATUS_SUCCESS;
      }
    }

    const uint64_t end = byte_offset + want;
    while (pos < end) {
      auto it = std::upper_bound(
          state_->placed.begin(), state_->placed.end(), pos,
          [](uint64_t v, const Placement& p) { return v < p.voff + p.size; });
      if (it == state_->placed.end()) {
        const size_t tail = static_cast<size_t>(end - pos);
        std::memset(buffer.data() + done, 0, tail);
        done += tail;
        pos = end;
        break;
      }
      if (pos < it->voff) {
        const size_t gap = static_cast<size_t>(std::min(end, it->voff) - pos);
        std::memset(buffer.data() + done, 0, gap);
        done += gap;
        pos += gap;
        continue;
      }
      const size_t chunk = static_cast<size_t>(std::min(end, it->voff + it->size) - pos);
      const auto& f = state_->files[it->file_idx];
      const uint64_t foff = pos - it->voff;
      if (f.in_memory) {
        std::memcpy(buffer.data() + done, f.mem.data() + foff, chunk);
      } else if (f.pack_fd >= 0) {
        const ssize_t r = PreadFull(f.pack_fd, buffer.data() + done, chunk, f.pack_off + foff);
        if (r < 0) return X_STATUS_END_OF_FILE;
        if (static_cast<size_t>(r) < chunk) {
          std::memset(buffer.data() + done + r, 0, chunk - static_cast<size_t>(r));
        }
      } else {
        const int fd = ::open(f.host_path.c_str(), O_RDONLY | O_CLOEXEC);
        if (fd < 0) return X_STATUS_NO_SUCH_FILE;
        const ssize_t r = PreadFull(fd, buffer.data() + done, chunk, foff);
        ::close(fd);
        if (r < 0) return X_STATUS_END_OF_FILE;
        if (static_cast<size_t>(r) < chunk) {
          std::memset(buffer.data() + done + r, 0, chunk - static_cast<size_t>(r));
        }
      }
      done += chunk;
      pos += chunk;
    }

    if (out_bytes_read) *out_bytes_read = done;
    return X_STATUS_SUCCESS;
  }

  X_STATUS WriteSync(std::span<const uint8_t>, size_t, size_t*) override {
    return X_STATUS_ACCESS_DENIED;
  }

 private:
  const VirtualArchiveState* state_;
  File* base_file_ = nullptr;
};

class VirtualArchiveEntry final : public Entry {
 public:
  VirtualArchiveEntry(Device* device, const std::string_view name, uint64_t size,
                      const VirtualArchiveState* state, bool is_bhd)
      : Entry(device, nullptr, name), state_(state), is_bhd_(is_bhd) {
    attributes_ = kFileAttributeNormal | kFileAttributeReadOnly;
    size_ = static_cast<size_t>(size);
    allocation_size_ = rex::round_up(size_, device->bytes_per_sector());
  }

  X_STATUS Open(uint32_t desired_access, File** out_file) override {
    if (desired_access & (FileAccess::kFileWriteData | FileAccess::kFileAppendData)) {
      return X_STATUS_ACCESS_DENIED;
    }
    if (is_bhd_) {
      *out_file = new VirtualBhdFile(desired_access, this, &state_->bhd_bytes);
    } else {
      // Aberto ja aqui, e nao na primeira leitura: o jogo le de varias threads.
      File* base = nullptr;
      const X_STATUS st = state_->base_bdt_entry->Open(
          FileAccess::kGenericRead | FileAccess::kFileReadData, &base);
      if (XFAILED(st) || !base) return st != X_STATUS_SUCCESS ? st : X_STATUS_NO_SUCH_FILE;
      *out_file = new VirtualBdtFile(desired_access, this, state_, base);
    }
    return X_STATUS_SUCCESS;
  }

 private:
  const VirtualArchiveState* state_;
  bool is_bhd_;
};

/**
 * Camada de tradução e dublagem do Dark Souls 1 (Xbox 360) sobre dvdbnd0 e dvdbnd1.
 *
 * Reescreve o índice BHD5 em memória e aponta as entradas trocadas para depois do fim do BDT real, sem tocar no disco
 * (funciona com pasta extraída e com ISO). Aceita duas origens em `overlay_dir`:
 *  - arquivos soltos com o caminho do jogo (msg/ENGLISH/menu.msgbnd.dcx);
 *  - pacotes que trazem os dvdbndN inteiros. Os que circulam foram feitos sobre outra revisão do jogo e trocam também
 *    parâmetros, eventos, IA e mapas, o que quebra a progressão (chefe que não dá a chave, fogueira sem "subir de nível").
 *    Deles só entram os textos e os bancos de som com as mesmas amostras do original. O resto continua vindo do disco.
 */
class Ds1BdtOverlayDevice final : public Device {
 public:
  Ds1BdtOverlayDevice(const std::string_view mount_path, VirtualFileSystem* vfs,
                      fs::path overlay_dir, fs::path builtin_dir = {})
      : Device(mount_path),
        vfs_(vfs),
        overlay_dir_(std::move(overlay_dir)),
        builtin_dir_(std::move(builtin_dir)),
        name_("DS1PtbrOverlay") {}

  ~Ds1BdtOverlayDevice() override {
    for (auto& a : archives_) {
      a.bhd_entry.reset();
      a.bdt_entry.reset();
      if (a.pack_fd >= 0) ::close(a.pack_fd);
    }
  }

  size_t patched_count() const { return patched_count_; }

  bool Initialize() override {
    std::error_code ec;
    if (!fs::is_directory(overlay_dir_, ec)) return false;

    for (int n = 0; n < kArchives; ++n) {
      if (!LoadBase(n)) {
        if (n == 1) return false;
        REXLOG_WARN("souls(ds1): dvdbnd{} nao aceita a camada de traducao", n);
      }
    }
    for (int n = 0; n < kArchives; ++n) AddFromPack(n);
    AddLooseFiles(overlay_dir_);
    // Pacote só de dublagem: os textos embutidos no app continuam valendo.
    if (text_count_ == 0 && !builtin_dir_.empty() && fs::is_directory(builtin_dir_, ec)) {
      AddLooseFiles(builtin_dir_);
    }
    MountMovies();

    for (int n = 0; n < kArchives; ++n) {
      auto& a = archives_[n];
      if (a.state.placed.empty()) continue;
      const std::string base = "dvdbnd" + std::to_string(n);
      a.bhd_entry = std::make_unique<VirtualArchiveEntry>(
          this, base + ".bhd5", a.state.bhd_bytes.size(), &a.state, true);
      a.bdt_entry = std::make_unique<VirtualArchiveEntry>(
          this, base + ".bdt", a.state.virt_bdt_size, &a.state, false);
    }
    return patched_count_ != 0 || movies_ != nullptr;
  }

  void Dump(rex::string::StringBuffer* string_buffer) override {
    for (auto& a : archives_) {
      if (a.bhd_entry) a.bhd_entry->Dump(string_buffer, 0);
      if (a.bdt_entry) a.bdt_entry->Dump(string_buffer, 0);
    }
  }

  Entry* ResolvePath(const std::string_view path) override {
    std::string_view clean = path;
    while (!clean.empty() && (clean.front() == '\\' || clean.front() == '/')) {
      clean.remove_prefix(1);
    }
    if (clean.empty()) return nullptr;
    for (int n = 0; n < kArchives; ++n) {
      const std::string base = "dvdbnd" + std::to_string(n);
      if (rex::string::utf8_equal_case(clean, base + ".bhd5")) return archives_[n].bhd_entry.get();
      if (rex::string::utf8_equal_case(clean, base + ".bdt")) return archives_[n].bdt_entry.get();
    }
    if (movies_ && IsMoviePath(clean)) return movies_->ResolvePath(path);
    return nullptr;
  }

  bool is_read_only() const override { return true; }
  const std::string& name() const override { return name_; }
  uint32_t attributes() const override { return 0; }
  uint32_t component_name_max_length() const override { return 255; }
  uint32_t total_allocation_units() const override { return 128 * 1024; }
  uint32_t available_allocation_units() const override { return 128 * 1024; }
  uint32_t sectors_per_allocation_unit() const override { return 1; }
  uint32_t bytes_per_sector() const override { return 0x200; }

 private:
  static constexpr int kArchives = 2;
  // hash("x.fsb") - hash("x.fev"): o caminho é o mesmo e só muda a extensão.
  static constexpr uint32_t kFevToFsb = 0x1F2;

  struct IndexEntry {
    uint32_t at = 0;
    uint32_t size = 0;
    uint64_t offset = 0;
  };
  using Index = std::unordered_map<uint32_t, std::vector<IndexEntry>>;

  struct Archive {
    VirtualArchiveState state;
    Index index;
    uint64_t cursor = 0;
    int pack_fd = -1;
    std::unique_ptr<VirtualArchiveEntry> bhd_entry;
    std::unique_ptr<VirtualArchiveEntry> bdt_entry;
  };

  static std::string Lower(std::string v) {
    for (char& c : v) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return v;
  }

  static fs::path FindFile(const fs::path& dir, const char* name) {
    std::error_code ec;
    fs::directory_iterator it(dir, ec), end;
    for (; !ec && it != end; it.increment(ec)) {
      std::error_code fec;
      if (it->is_regular_file(fec) && Lower(it->path().filename().string()) == name) {
        return it->path();
      }
    }
    return {};
  }

  static bool IsMoviePath(std::string_view path) {
    return path.size() > 3 && rex::string::utf8_equal_case(path.substr(0, 3), "mov");
  }

  // Índice BHD5 de Xbox 360 (big-endian). Recusa o que não fecha com o tamanho do BDT.
  static bool ParseIndex(const std::vector<uint8_t>& bhd, uint64_t bdt_size, Index* out) {
    if (bhd.size() < 24 || std::memcmp(bhd.data(), "BHD5", 4) != 0 || bhd[4] != 0x00) return false;
    const uint32_t buckets = ReadBe32(bhd.data() + 16);
    const uint32_t boff = ReadBe32(bhd.data() + 20);
    if (ReadBe32(bhd.data() + 12) != bhd.size() || buckets == 0 ||
        uint64_t(boff) + uint64_t(buckets) * 8ull > bhd.size()) {
      return false;
    }
    for (uint32_t b = 0; b < buckets; ++b) {
      const uint32_t cnt = ReadBe32(bhd.data() + boff + b * 8u);
      const uint32_t eoff = ReadBe32(bhd.data() + boff + b * 8u + 4u);
      if (uint64_t(eoff) + uint64_t(cnt) * 16ull > bhd.size()) return false;
      for (uint32_t i = 0; i < cnt; ++i) {
        const uint32_t at = eoff + i * 16u;
        const uint32_t hash = ReadBe32(bhd.data() + at);
        const uint32_t sz = ReadBe32(bhd.data() + at + 4u);
        const uint64_t off = ReadBe64(bhd.data() + at + 8u);
        if (hash % buckets != b || off > bdt_size || sz > bdt_size - off) return false;
        (*out)[hash].push_back(IndexEntry{at, sz, off});
      }
    }
    return true;
  }

  bool LoadBase(int n) {
    auto& a = archives_[n];
    const std::string base = "game:\\dvdbnd" + std::to_string(n);
    Entry* bhd = vfs_->ResolvePath(base + ".bhd5");
    Entry* bdt = vfs_->ResolvePath(base + ".bdt");
    if (!bhd || !bdt || bhd->size() < 24 || bhd->size() > (64ull << 20)) return false;
    std::vector<uint8_t> bytes(bhd->size());
    File* f = nullptr;
    if (XFAILED(bhd->Open(FileAccess::kGenericRead | FileAccess::kFileReadData, &f)) || !f) {
      return false;
    }
    size_t got = 0;
    const X_STATUS st = f->ReadSync(bytes, 0, &got);
    f->Destroy();
    if (XFAILED(st) || got != bytes.size()) return false;
    Index index;
    if (!ParseIndex(bytes, bdt->size(), &index)) return false;
    a.state.bhd_bytes = std::move(bytes);
    a.state.real_bdt_size = bdt->size();
    a.state.virt_bdt_size = bdt->size();
    a.state.base_bdt_entry = bdt;
    a.cursor = AlignUp(bdt->size(), 16);
    a.index = std::move(index);
    return true;
  }

  // Aponta todas as entradas do original com esse hash para o arquivo novo.
  bool Replace(int n, uint32_t hash, OverlayFileData&& data) {
    auto& a = archives_[n];
    const auto found = a.index.find(hash);
    if (found == a.index.end()) return false;
    // Não passa de 4 GB: nenhum dvdbnd do console passa, e não se sabe se o jogo aceitaria.
    if (data.size == 0 || a.cursor + data.size > 0xFFFFFFFFull) return false;
    const uint64_t voff = a.cursor;
    const uint64_t size = data.size;
    a.state.placed.push_back(Placement{voff, size, a.state.files.size()});
    a.state.files.push_back(std::move(data));
    a.state.virt_bdt_size = voff + size;
    a.cursor = AlignUp(a.state.virt_bdt_size, 16);
    for (const auto& e : found->second) {
      WriteBe32(a.state.bhd_bytes.data() + e.at + 4u, static_cast<uint32_t>(size));
      WriteBe64(a.state.bhd_bytes.data() + e.at + 8u, voff);
      ++patched_count_;
    }
    return true;
  }

  static std::unordered_map<uint32_t, std::string> TextHashes() {
    std::unordered_map<uint32_t, std::string> out;
    for (const char* lang : {"ENGLISH", "FRENCH", "GERMAN", "ITALIAN", "JAPANESE", "SPANISH",
                             "KOREAN", "TCHINESE"}) {
      for (const char* file : {"item", "menu"}) {
        std::string path = std::string("/msg/") + lang + "/" + file + ".msgbnd.dcx";
        const uint32_t hash = FromSoftPathHash(path);
        out.emplace(hash, std::move(path));
      }
    }
    return out;
  }

  // Nomes das amostras de um banco FSB4, na ordem. Vazio se o cabeçalho não fecha.
  template <typename Reader>
  static std::vector<std::string> FsbSamples(uint32_t size, const Reader& read) {
    uint8_t head[48];
    if (size < sizeof(head) || !read(head, sizeof(head), 0) || std::memcmp(head, "FSB4", 4) != 0) {
      return {};
    }
    const auto le32 = [](const uint8_t* p) {
      return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
    };
    const uint32_t count = le32(head + 4), headers = le32(head + 8);
    if (count == 0 || count > 65536 || headers > size - sizeof(head) || headers > (32u << 20)) return {};
    std::vector<uint8_t> table(headers);
    if (!read(table.data(), headers, sizeof(head))) return {};
    std::vector<std::string> names;
    size_t at = 0;
    for (uint32_t i = 0; i < count; ++i) {
      if (at + 80 > table.size()) return {};
      const size_t len = size_t(table[at]) | (size_t(table[at + 1]) << 8);
      if (len < 80) return {};
      const char* text = reinterpret_cast<const char*>(table.data() + at + 2);
      names.emplace_back(text, strnlen(text, 30));
      at += len;
    }
    return names;
  }

  void AddFromPack(int n) {
    auto& a = archives_[n];
    if (a.index.empty()) return;
    const std::string base = "dvdbnd" + std::to_string(n);
    const fs::path bhd_path = FindFile(overlay_dir_, (base + ".bhd5").c_str());
    const fs::path bdt_path = FindFile(overlay_dir_, (base + ".bdt").c_str());
    if (bhd_path.empty() || bdt_path.empty()) return;

    std::error_code ec;
    const uint64_t bhd_size = fs::file_size(bhd_path, ec);
    if (ec || bhd_size < 24 || bhd_size > (64ull << 20)) return;
    const uint64_t bdt_size = fs::file_size(bdt_path, ec);
    if (ec) return;
    std::vector<uint8_t> bhd(bhd_size);
    {
      const int fd = ::open(bhd_path.c_str(), O_RDONLY | O_CLOEXEC);
      if (fd < 0) return;
      const ssize_t r = PreadFull(fd, bhd.data(), bhd.size(), 0);
      ::close(fd);
      if (r != static_cast<ssize_t>(bhd.size())) return;
    }
    Index pack;
    if (!ParseIndex(bhd, bdt_size, &pack)) {
      REXLOG_WARN("souls(ds1): {}.bhd5 do pacote nao confere com o .bdt; ignorado", base);
      return;
    }
    a.pack_fd = ::open(bdt_path.c_str(), O_RDONLY | O_CLOEXEC);
    if (a.pack_fd < 0) return;

    File* original = nullptr;
    if (XFAILED(a.state.base_bdt_entry->Open(FileAccess::kGenericRead | FileAccess::kFileReadData,
                                             &original)) ||
        !original) {
      return;
    }
    const auto read_original = [&](uint8_t* dst, size_t len, uint64_t off) {
      size_t got = 0;
      return !XFAILED(original->ReadSync(std::span<uint8_t>(dst, len), off, &got)) && got == len;
    };
    const auto read_pack = [&](uint8_t* dst, size_t len, uint64_t off) {
      return PreadFull(a.pack_fd, dst, len, off) == static_cast<ssize_t>(len);
    };
    const auto use = [&](uint32_t hash, const IndexEntry& e) {
      OverlayFileData d;
      d.size = e.size;
      d.pack_fd = a.pack_fd;
      d.pack_off = e.offset;
      return Replace(n, hash, std::move(d));
    };

    size_t texts = 0, banks = 0;
    for (const auto& [hash, path] : TextHashes()) {
      const auto it = pack.find(hash);
      uint8_t magic[4];
      if (it == pack.end() || it->second[0].size < 16 ||
          !read_pack(magic, 4, it->second[0].offset) || std::memcmp(magic, "DCX", 4) != 0) {
        continue;
      }
      if (use(hash, it->second[0])) ++texts;
    }
    for (const auto& [hash, entries] : pack) {
      // Um banco de som são dois arquivos: o .fev descreve o .fsb. Só entram juntos.
      const auto fsb = pack.find(hash + kFevToFsb);
      const auto old_fev = a.index.find(hash);
      const auto old_fsb = a.index.find(hash + kFevToFsb);
      if (fsb == pack.end() || old_fev == a.index.end() || old_fsb == a.index.end()) continue;
      uint8_t magic[4];
      if (entries[0].size < 16 || !read_pack(magic, 4, entries[0].offset) ||
          std::memcmp(magic, "FEV1", 4) != 0) {
        continue;
      }
      const IndexEntry& nb = fsb->second[0];
      const IndexEntry& ob = old_fsb->second[0];
      const auto fresh = FsbSamples(nb.size, [&](uint8_t* d, size_t l, uint64_t o) {
        return read_pack(d, l, nb.offset + o);
      });
      const auto known = FsbSamples(ob.size, [&](uint8_t* d, size_t l, uint64_t o) {
        return read_original(d, l, ob.offset + o);
      });
      if (fresh.empty() || fresh != known) continue;
      // Sem espaço para os dois, nenhum entra.
      if (a.cursor + uint64_t(entries[0].size) + nb.size + 32 > 0xFFFFFFFFull) continue;
      if (use(hash, entries[0]) && use(hash + kFevToFsb, nb)) ++banks;
    }
    original->Destroy();
    text_count_ += texts;
    REXLOG_INFO(
        "souls(ds1): pacote {}: {} textos e {} bancos de som aproveitados de {} entradas; o resto vem do disco",
        base, texts, banks, pack.size());
  }

  void AddLooseFiles(const fs::path& dir) {
    std::error_code ec;
    fs::recursive_directory_iterator it(dir, fs::directory_options::skip_permission_denied, ec),
        end;
    for (; !ec && it != end; it.increment(ec)) {
      std::error_code fec;
      if (!it->is_regular_file(fec)) continue;
      const fs::path p = it->path();
      const std::string fname = p.filename().string();
      if (fname.empty() || fname[0] == '.') continue;
      const std::string rel = fs::relative(p, dir, fec).generic_string();
      if (fec || rel.empty()) continue;
      const uint64_t fsz = fs::file_size(p, fec);
      if (fec || fsz == 0 || fsz >= 0xFFFFFFFFull) continue;
      const uint32_t h = FromSoftPathHash("/" + rel);
      for (int n = 0; n < kArchives; ++n) {
        if (archives_[n].index.find(h) == archives_[n].index.end()) continue;
        OverlayFileData of;
        of.rel = rel;
        of.host_path = p.string();
        of.size = fsz;
        if (fsz <= (4ull << 20)) {
          const int fd = ::open(of.host_path.c_str(), O_RDONLY | O_CLOEXEC);
          if (fd >= 0) {
            of.mem.resize(static_cast<size_t>(fsz));
            const ssize_t r = PreadFull(fd, of.mem.data(), of.mem.size(), 0);
            ::close(fd);
            if (r == static_cast<ssize_t>(fsz)) {
              of.in_memory = true;
            } else {
              of.mem.clear();
            }
          }
        }
        if (Replace(n, h, std::move(of)) && Lower(rel).starts_with("msg/")) ++text_count_;
      }
    }
  }

  // Filmes dublados (moveu/, movna/): arquivos soltos no disco, trocados inteiros.
  void MountMovies() {
    std::error_code ec;
    fs::directory_iterator it(overlay_dir_, ec), end;
    bool any = false;
    for (; !ec && it != end; it.increment(ec)) {
      std::error_code fec;
      if (it->is_directory(fec) && IsMoviePath(it->path().filename().string())) any = true;
    }
    if (!any) return;
    auto device = std::make_unique<HostPathDevice>(mount_path(), overlay_dir_, /*read_only=*/true);
    if (device->Initialize()) movies_ = std::move(device);
  }

  VirtualFileSystem* vfs_;
  fs::path overlay_dir_;
  fs::path builtin_dir_;
  std::string name_;
  Archive archives_[kArchives];
  std::unique_ptr<HostPathDevice> movies_;
  size_t patched_count_ = 0;
  size_t text_count_ = 0;
};

}  // namespace souls::ds1_overlay
