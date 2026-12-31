#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

# Compila libguest_memfile.so (arm64, API 30) com o NDK r29. Saída: build/lab/ds3/guest_memfile/libguest_memfile.so
set -euo pipefail
cd -- "$(dirname -- "$0")/../../.."
ndk=${BB_NDK:-$HOME/Android/Sdk/ndk/29.0.14206865}
out=build/lab/ds3/guest_memfile; mkdir -p "$out"
"$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android30-clang" -std=c11 -O2 -Wall -Wextra -Werror \
    -shared -fPIC -o "$out/libguest_memfile.so" tools/ds3/guest_memfile/guest_memfile.c -ldl
echo "$out/libguest_memfile.so"
