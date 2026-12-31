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
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

#include <fcntl.h>
#include <unistd.h>

#include <rex/filesystem.h>
#include <rex/filesystem/device.h>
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
  VirtualBdtFile(uint32_t access, Entry* entry, const VirtualArchiveState* state)
      : File(access, entry), state_(state) {}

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
      if (!base_file_) {
        const X_STATUS st = state_->base_bdt_entry->Open(
            FileAccess::kGenericRead | FileAccess::kFileReadData, &base_file_);
        if (XFAILED(st) || !base_file_) {
          return st != X_STATUS_SUCCESS ? st : X_STATUS_NO_SUCH_FILE;
        }
      }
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
      *out_file = new VirtualBdtFile(desired_access, this, state_);
    }
    return X_STATUS_SUCCESS;
  }

 private:
  const VirtualArchiveState* state_;
  bool is_bhd_;
};

/**
 * Overlay virtual de dvdbnd1.{bhd5,bdt} para Dark Souls 1 (Xbox 360):
 * lê os arquivos soltos de tradução (ex.: msg/ENGLISH/menu.msgbnd.dcx) e
 * reescreve as entradas do BHD5 em memória apontando para offsets virtuais após
 * o fim do BDT real (funciona tanto com pasta extraída quanto com ISO direta).
 */
class Ds1BdtOverlayDevice final : public Device {
 public:
  Ds1BdtOverlayDevice(const std::string_view mount_path, VirtualFileSystem* vfs,
                      fs::path overlay_dir)
      : Device(mount_path),
        vfs_(vfs),
        overlay_dir_(std::move(overlay_dir)),
        name_("DS1PtbrOverlay") {}

  ~Ds1BdtOverlayDevice() override = default;

  size_t patched_count() const { return patched_count_; }

  bool Initialize() override {
    std::error_code ec;
    if (!fs::is_directory(overlay_dir_, ec)) {
      return false;
    }

    Entry* base_bhd = vfs_->ResolvePath("game:\\dvdbnd1.bhd5");
    Entry* base_bdt = vfs_->ResolvePath("game:\\dvdbnd1.bdt");
    if (!base_bhd || !base_bdt || base_bhd->size() < 24 || base_bhd->size() > (64ull << 20)) {
      return false;
    }

    state_.bhd_bytes.resize(base_bhd->size());
    {
      File* f = nullptr;
      if (XFAILED(base_bhd->Open(FileAccess::kGenericRead | FileAccess::kFileReadData, &f)) || !f) {
        return false;
      }
      size_t got = 0;
      const X_STATUS st = f->ReadSync(state_.bhd_bytes, 0, &got);
      f->Destroy();
      if (XFAILED(st) || got != state_.bhd_bytes.size()) return false;
    }

    state_.real_bdt_size = base_bdt->size();
    state_.base_bdt_entry = base_bdt;

    // Verifica BHD5 big-endian (Xbox 360: magic="BHD5", endian=0x00)
    auto& bhd = state_.bhd_bytes;
    if (std::memcmp(bhd.data(), "BHD5", 4) != 0 || bhd[4] != 0x00) {
      REXLOG_WARN("souls(ds1): dvdbnd1.bhd5 inesperado (endian=0x{:02X})", bhd[4]);
      return false;
    }
    const uint32_t file_size = ReadBe32(bhd.data() + 12);
    const uint32_t buckets = ReadBe32(bhd.data() + 16);
    const uint32_t boff = ReadBe32(bhd.data() + 20);
    if (file_size != bhd.size() || buckets == 0 ||
        uint64_t(boff) + uint64_t(buckets) * 8ull > bhd.size()) {
      return false;
    }

    std::unordered_map<uint32_t, std::vector<uint32_t>> idx;
    for (uint32_t b = 0; b < buckets; ++b) {
      const uint32_t cnt = ReadBe32(bhd.data() + boff + b * 8u);
      const uint32_t eoff = ReadBe32(bhd.data() + boff + b * 8u + 4u);
      if (uint64_t(eoff) + uint64_t(cnt) * 16ull > bhd.size()) return false;
      for (uint32_t i = 0; i < cnt; ++i) {
        const uint32_t at = eoff + i * 16u;
        const uint32_t hash = ReadBe32(bhd.data() + at);
        const uint32_t sz = ReadBe32(bhd.data() + at + 4u);
        const uint64_t off = ReadBe64(bhd.data() + at + 8u);
        if (hash % buckets != b || off + sz > state_.real_bdt_size) return false;
        idx[hash].push_back(at);
      }
    }

    uint64_t cursor = AlignUp(state_.real_bdt_size, 16);
    state_.virt_bdt_size = state_.real_bdt_size;

    fs::recursive_directory_iterator it(overlay_dir_, fs::directory_options::skip_permission_denied, ec),
        end;
    for (; !ec && it != end; it.increment(ec)) {
      if (!it->is_regular_file(ec)) continue;
      const fs::path p = it->path();
      const std::string fname = p.filename().string();
      if (fname.empty() || fname[0] == '.') continue;
      std::string rel = fs::relative(p, overlay_dir_, ec).generic_string();
      if (ec || rel.empty()) {
        ec.clear();
        continue;
      }
      const uint64_t fsz = fs::file_size(p, ec);
      if (ec || fsz == 0 || fsz >= 0xFFFFFFFFull) {
        ec.clear();
        continue;
      }
      const uint32_t h = FromSoftPathHash("/" + rel);
      auto found = idx.find(h);
      if (found == idx.end()) continue;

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
      const size_t file_idx = state_.files.size();
      state_.files.push_back(std::move(of));

      const uint64_t voff = cursor;
      state_.placed.push_back(Placement{voff, fsz, file_idx});
      state_.virt_bdt_size = voff + fsz;
      cursor = AlignUp(state_.virt_bdt_size, 16);

      for (uint32_t at : found->second) {
        WriteBe32(bhd.data() + at + 4u, static_cast<uint32_t>(fsz));
        WriteBe64(bhd.data() + at + 8u, voff);
        ++patched_count_;
      }
    }

    if (patched_count_ == 0) {
      return false;
    }

    bhd_entry_ = std::make_unique<VirtualArchiveEntry>(
        this, "dvdbnd1.bhd5", state_.bhd_bytes.size(), &state_, true);
    bdt_entry_ = std::make_unique<VirtualArchiveEntry>(
        this, "dvdbnd1.bdt", state_.virt_bdt_size, &state_, false);
    return true;
  }

  void Dump(rex::string::StringBuffer* string_buffer) override {
    if (bhd_entry_) bhd_entry_->Dump(string_buffer, 0);
    if (bdt_entry_) bdt_entry_->Dump(string_buffer, 0);
  }

  Entry* ResolvePath(const std::string_view path) override {
    std::string_view clean = path;
    while (!clean.empty() && (clean.front() == '\\' || clean.front() == '/')) {
      clean.remove_prefix(1);
    }
    if (clean.empty()) return nullptr;
    if (rex::string::utf8_equal_case(clean, "dvdbnd1.bhd5")) return bhd_entry_.get();
    if (rex::string::utf8_equal_case(clean, "dvdbnd1.bdt")) return bdt_entry_.get();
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
  VirtualFileSystem* vfs_;
  fs::path overlay_dir_;
  std::string name_;
  VirtualArchiveState state_;
  std::unique_ptr<VirtualArchiveEntry> bhd_entry_;
  std::unique_ptr<VirtualArchiveEntry> bdt_entry_;
  size_t patched_count_ = 0;
};

}  // namespace souls::ds1_overlay
