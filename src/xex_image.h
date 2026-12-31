// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

// Decryption/decompression of a retail Xbox 360 XEX2 image into its raw PE payload
// (used by libsouls_meta.so to read XDBF achievements metadata and PNG icons without loading the runtime).
#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace souls {

struct XexImage {
  std::vector<uint8_t> pe;
  uint32_t title_id = 0;
  std::string error;
};

XexImage ReadXexImage(const uint8_t* xex, size_t size);

}  // namespace souls
