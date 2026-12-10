#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds libVkLayer_bonfire_mali.so (and the device test, devtest) with the NDK r29 for arm64 Android.
# Output: build/lab/ds3/mali/layer/ (git-ignored). usage: tools/ds3/mali_layer/build.sh
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../.." && pwd)
out="$root/build/lab/ds3/mali/layer"
NDK=${NDK:-$HOME/Android/Sdk/ndk/29.0.14206865}
bin="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
export TMPDIR="$root/build/tmp"
mkdir -p "$out" "$TMPDIR"
# BC decoders (tools/ds3/mali_layer/shaders: Granite's, MIT) as SPIR-V words included by the layer.
glslc="$NDK/shader-tools/linux-x86_64/glslc"
mkdir -p "$out/spv"
for s in s3tc rgtc_r8 rgtc_rg8 bc6 bc7; do
    "$glslc" --target-env=vulkan1.1 -O -mfmt=num -o "$out/spv/$s.spv.inc" "$here/shaders/$s.comp"
done
"$bin/aarch64-linux-android29-clang++" -std=c++17 -I"$out/spv" -O2 -fPIC -shared -fvisibility=hidden -Wall -Wextra \
    -Wno-missing-field-initializers -Wno-unused-parameter -static-libstdc++ \
    -Wl,-soname,libVkLayer_bonfire_mali.so -Wl,--no-undefined -Wl,--exclude-libs,ALL \
    -o "$out/libVkLayer_bonfire_mali.so" "$here/bonfire_mali_layer.cpp" -llog -ldl
"$bin/llvm-strip" --strip-unneeded "$out/libVkLayer_bonfire_mali.so"
cp "$here/VkLayer_bonfire_mali.json" "$out/"
# Device test (compute shader through a pushed set with a null image; see test/devtest.c).
"$NDK/shader-tools/linux-x86_64/glslc" --target-env=vulkan1.3 -mfmt=num -o "$out/devtest.spv.inc" "$here/test/devtest.comp"
"$NDK/shader-tools/linux-x86_64/glslc" --target-env=vulkan1.3 -mfmt=num -o "$out/devtest_bc.spv.inc" "$here/test/devtest_bc.comp"
"$bin/aarch64-linux-android29-clang" -std=c11 -O1 -Wall -I"$out" -o "$out/devtest" "$here/test/devtest.c" -ldl
"$NDK/shader-tools/linux-x86_64/glslc" --target-env=vulkan1.3 -mfmt=num -o "$out/recttest_frag.spv.inc" "$here/test/recttest.frag"
"$bin/aarch64-linux-android29-clang" -std=c11 -O1 -Wall -I"$out" -o "$out/recttest" "$here/test/recttest.c" -ldl
echo "built: $out"
