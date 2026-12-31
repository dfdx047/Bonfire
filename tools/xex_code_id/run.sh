#!/usr/bin/env bash
# Compila e roda o teste do X9 no PC, com os valores que estao em SoulsGame.kt.
set -euo pipefail
R="$(cd "$(dirname "$0")/../.." && pwd)"; T="$R/external/rexglue-sdk/thirdparty"; O="$R/build/xex_code_id"; mkdir -p "$O"
M="$T/libmspack/libmspack/mspack"
gcc -O2 -w -c "$M/lzxd.c" -I"$M" -o "$O/lzxd.o"
g++ -std=c++20 -O2 -w "$R/tools/xex_code_id/test.cpp" "$R/src/xex_image.cpp" "$O/lzxd.o" -I"$R/src" -I"$T" -I"$M" -o "$O/test"
mapfile -t ids < <(sed -n '/val knownXexCodeId/,/^        }/s/.*"\([0-9A-F]\{16\}\)".*/\1/p' "$R/app/src/main/java/com/dfdx047/bonfire/data/SoulsGame.kt")
"$O/test" "$R/assets/ds1/default.xex" "${ids[0]}" "$R/assets/ds2/Default.xex" "${ids[1]}"
