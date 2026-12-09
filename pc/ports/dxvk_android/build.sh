#!/usr/bin/env bash
# Compila o dxvk-native 1.9.2b (D3D9, Vulkan 1.1) para Android arm64 -> pc/build/dxvk1/build/libdxvk_android.so
#
# E o DXVK validado no RG Cube (Mali-G57 sem maintenance5) e no Mi A3. O DXVK 2.7.1 (pc/ports/dxvk2_android)
# exige Vulkan 1.3 + VK_KHR_maintenance5 e nao roda nesses drivers. Receita original: codepdbh/nfsu2-recompiled (MIT).
# Variaveis: ANDROID_NDK (padrao: NDK 28.2 do SDK), JOBS (padrao: nproc), DXVK1_CHECKOUT.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
PORT="$ROOT/pc/ports/dxvk_android"
SRC="${DXVK1_CHECKOUT:-$ROOT/external/dxvk-native}"
OUT="$ROOT/pc/build/dxvk1"
NDK="${ANDROID_NDK:-$HOME/Android/Sdk/ndk/28.2.13676358}"
PIN="c8dc91fabd00cac11d697ccf07426e798393cd40"  # tag native-1.9.2b
export TMPDIR="$ROOT/build/tmp"
mkdir -p "$TMPDIR" "$OUT"

if [ ! -d "$SRC/.git" ]; then
  git clone --quiet --branch native-1.9.2b https://github.com/Joshua-Ashton/dxvk-native.git "$SRC"
fi
if [ "$(git -C "$SRC" rev-parse HEAD)" != "$PIN" ]; then
  git -C "$SRC" fetch --quiet origin "$PIN" 2>/dev/null || true
  git -C "$SRC" checkout --quiet "$PIN"
fi
git -C "$SRC" submodule update --init --quiet 2>/dev/null || true

python3 "$PORT/prepare.py" "$SRC" "$OUT/source"
python3 "$PORT/shaders.py" "$OUT/source"
cmake -S "$PORT" -B "$OUT/build" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DCMAKE_BUILD_TYPE=Release -DDXVK_SOURCE="$OUT/source"
cmake --build "$OUT/build" -j"${JOBS:-$(nproc)}"
ls -la "$OUT/build/libdxvk_android.so"
