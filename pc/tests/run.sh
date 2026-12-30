#!/usr/bin/env bash
# Testes de PC do runtime do DS1 PC (sem o jogo). Uso: bash pc/tests/run.sh
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
dfd="${DFDRECOMP_ROOT:-$root/../DFDRecomp}"
out="$root/build/pc-tests"; mkdir -p "$out"
export TMPDIR="$root/build/tmp"; mkdir -p "$TMPDIR"
flags=(-std=c++20 -g -O1 -Wall -Wextra -fsanitize=address,undefined -fno-sanitize-recover=all
       -I "$root/pc/runtime" -I "$dfd/runtime/include")
c++ "${flags[@]}" "$root/pc/tests/texture_util_test.cpp" "$dfd/runtime/src/dxt_etc2.cpp" -pthread -o "$out/texture_util_test"
"$out/texture_util_test"
c++ "${flags[@]}" "$root/pc/tests/save_guard_test.cpp" "$root/pc/runtime/ds1_save_guard.cpp" "$root/pc/runtime/ds1_exe_check.cpp" \
    -pthread -o "$out/save_guard_test"
"$out/save_guard_test" "${DS1_PC_SOURCE:-$root/pc_source}"
