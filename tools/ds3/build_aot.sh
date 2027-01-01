#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# build_aot.sh 100|103 SAIDA: gera a libbbaot do DS3 a partir da sua propria copia do jogo, com a receita que vai no APK
# (-O2, perfil PGO, armv8.0, tso mono) e os ganchos de tools/ds3/variants. Insumos em build/lab/ds3 (nada do jogo no git):
#   aot-1.00|aot-1.03/.bbwork/data/boot-linked.bin (bb-recomp --keep-work), pkg/base/CUSA07439 | pkg/g103,
#   apk/x/assets/recomp (catalogos do ds3-recomp v0.2, GPL-3.0) | inputs-1.03 (port_aot_data.py)
set -eu
R=$(cd "$(dirname "$0")/../.." && pwd); B=$R/build/lab/ds3; v=$1; out=$2
case $v in
  100) boot=$B/aot-1.00/.bbwork/data/boot-linked.bin; game=$B/pkg/base/CUSA07439; data=$B/apk/x/assets/recomp/ds3; var=$B/apk/x/assets/recomp/variants;;
  103) boot=$B/aot-1.03/.bbwork/data/boot-linked.bin; game=$B/pkg/g103; data=$B/inputs-1.03; var=$B/inputs-1.03/variants;;
  *) echo "uso: $0 100|103 SAIDA" >&2; exit 2;;
esac
export TMPDIR=$R/build/tmp BB_SKIP_GAME_CHECK=1 BB_NDK=${BB_NDK:-$HOME/Android/Sdk/ndk/29.0.14206865}
export BBR_PGO_USE=$data/profile.profdata BBR_DISPATCH_GUARDS=$data/dispatch_guards.tsv BBR_DISPATCH_GUARD_BASE=reuse
mkdir -p "$out"; cd "$out"
rm -rf variants; mkdir variants; cp "$var"/*.txt variants/
if [ "$v" = 100 ]; then cp "$R"/tools/ds3/variants/*.txt variants/; else
  # os mesmos ganchos no codigo irmao da 1.03 (tools/ds3/version_map.py)
  for f in "$R"/tools/ds3/variants/*.txt; do
    sed -e '/^#/d' -e 's/^hook 212fad3 /hook 2135f23 /' -e 's/^hook 2386a57 /hook 238d157 /' "$f" > "variants/$(basename "$f")"
  done
fi
nice "$R/external/ds3_src/rebuild-tool/out/recomp-build/bb-recomp" --boot "$boot" --game-dir "$game" --so libbbaot.so --stats compile.txt -O2 \
  --jobs "${JOBS:-14}" --variants variants --host armv8.0 --tso=mono --extra-entries "$data/extra_entries.txt" > bb-recomp.log 2>&1
rm -f ./*.o libbbaot.so.libbbcpu-stub.so
grep -E 'compile summary|hook slots|wall time' bb-recomp.log; ls -la libbbaot.so libbbaot.json
