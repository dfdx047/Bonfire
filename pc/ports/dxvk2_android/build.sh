#!/usr/bin/env bash
# Compila o DXVK 2.7.1 (so D3D9) para Android arm64 -> pc/build/dxvk2-mali/build/libdxvk_android.so
#
# Fonte: checkout do DXVK v2.7.1 (com submodulos) em external/dxvk2. Se nao existir, e clonado.
# Variaveis: ANDROID_NDK (padrao: NDK 28.2 do SDK), JOBS (padrao: nproc), DXVK2_CHECKOUT.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
PORT="$ROOT/pc/ports/dxvk2_android"
SRC="${DXVK2_CHECKOUT:-$ROOT/external/dxvk2}"
OUT="$ROOT/pc/build/dxvk2-mali"
NDK="${ANDROID_NDK:-$HOME/Android/Sdk/ndk/28.2.13676358}"
PIN="c3dd74be6baec53786d4e064a572185b70347a17"  # tag v2.7.1
export TMPDIR="$ROOT/build/tmp"
mkdir -p "$TMPDIR" "$OUT"

if [ ! -d "$SRC/.git" ]; then
  git clone --quiet https://github.com/doitsujin/dxvk.git "$SRC"
fi
if [ "$(git -C "$SRC" rev-parse HEAD)" != "$PIN" ]; then
  git -C "$SRC" fetch --quiet origin "$PIN" 2>/dev/null || true
  git -C "$SRC" checkout --quiet "$PIN"
fi
git -C "$SRC" submodule update --init --quiet include/vulkan include/spirv include/native/directx

python3 "$PORT/prepare.py" "$SRC" "$OUT/source"
python3 "$PORT/shaders.py" "$OUT/source"
cmake -S "$PORT" -B "$OUT/build" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DCMAKE_BUILD_TYPE=Release -DDXVK2_SOURCE="$OUT/source"
cmake --build "$OUT/build" -j"${JOBS:-$(nproc)}"
ls -la "$OUT/build/libdxvk_android.so"
