#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

# Configura o DS3 Recomp (com.lazaer.ds3, v0.2, APK debuggable) para um aparelho Adreno 6xx com pouca RAM (medido no
# Xiaomi Mi A3: Snapdragon 665, Adreno 610 + Turnip, 3,6 GB, zram de 3 GB). Medições e limites: reports/12, "Mi A3".
#
# O essencial é a memória do jogo num arquivo (BB_GUEST_MEMORY_DIR): com o memfd as páginas só iam para a zram, que
# enchia no carregamento do mundo, e o lmkd matava o jogo. O runtime do APK v0.2 não tem o patch
# patches/ds3/0004, então este script instala a libguest_memfile.so (tools/ds3/guest_memfile) e um invólucro do
# bb-probe que a carrega (run-bionic.sh tira o LD_PRELOAD antes do exec). O resto alivia a GPU (A610) e a RAM.
#
# Uso: tools/ds3/mia3_lowram.sh [serial-adb]         (o app precisa ter sido aberto uma vez, para criar bbport.ini)
#      tools/ds3/mia3_lowram.sh [serial-adb] --undo  (volta ao padrão do app: tira o invólucro, a lib e o bionic-local.sh)
#
# Só usa run-as e "cat >" (sem sed -i nem adb push sobre arquivos do app). Fecha o jogo antes de mexer.
set -euo pipefail
cd -- "$(dirname -- "$0")/../.."
S=${1:-192.168.1.136:5555}
UNDO=${2:-}
P=com.lazaer.ds3
B=/data/user/0/$P/files/bbport
a() { adb -s "$S" "$@"; }
a shell "run-as $P test -f files/bbport/bbport.ini" || { echo "bbport.ini não existe: abra o app uma vez" >&2; exit 1; }
a shell "am force-stop $P; run-as $P sh -c 'kill -9 \$(pidof bb-probe) 2>/dev/null; true'"
if [ "$UNDO" = --undo ]; then
    a shell "run-as $P sh -c 'cd files/bbport; rm -rf bionic-mia3 gmem; rm -f libguest_memfile.so bionic-local.sh'"
    echo "padrão do app restaurado em $S"; exit 0
fi
lib=build/lab/ds3/guest_memfile/libguest_memfile.so
[ -f "$lib" ] || tools/ds3/guest_memfile/build.sh >/dev/null
a shell "run-as $P sh -c 'cat > files/bbport/libguest_memfile.so; chmod 700 files/bbport/libguest_memfile.so'" < "$lib"
# Invólucro: bionic-mia3/ com bin/bb-probe que põe o LD_PRELOAD; o resto aponta para o runtime do app.
a shell "run-as $P sh -c 'cd files/bbport; rm -rf bionic-mia3; mkdir -p gmem bionic-mia3/bin;
    ln -s $B/bionic/lib bionic-mia3/lib; ln -s $B/bionic/bin/bb-prepare bionic-mia3/bin/bb-prepare;
    ln -s $B/bionic/bin/kgsl-chip-id bionic-mia3/bin/kgsl-chip-id'"
a shell "run-as $P sh -c 'cat > files/bbport/bionic-mia3/bin/bb-probe; chmod 700 files/bbport/bionic-mia3/bin/bb-probe'" <<EOF
#!/system/bin/sh
# Mi A3 (tools/ds3/mia3_lowram.sh): o bb-probe do app com a memória do jogo num arquivo (libguest_memfile.so).
# run-bionic.sh tira o LD_PRELOAD antes do exec; este invólucro o põe de volta só para o bb-probe.
LD_PRELOAD=$B/libguest_memfile.so exec $B/bionic/bin/bb-probe "\$@"
EOF
# bionic-local.sh (lido por run-bionic.sh depois dos padrões; vence o preset)
a shell "run-as $P sh -c 'cat > files/bbport/bionic-local.sh'" <<EOF
# Bonfire: Adreno 6xx com pouca RAM (tools/ds3/mia3_lowram.sh, reports/12 "Mi A3")
export BB_GUEST_MEMORY_DIR=$B/gmem
export BB_TEXTURE_QUALITY=quarter
export BB_GC_BUDGET_MB=1024
export BB_STAGING_KEEP_MB=64 BB_STAGING_KEEP_OTHER_MB=16 BB_STAGING_RING_MAX_MB=128 BB_STAGING_DEDICATED_MB=64 BB_STAGING_CHUNK_MB=16
export BB_LOAD_UPLOAD_MB_PER_FRAME=32 BB_LOAD_PACE_MB_S=64 BB_LOAD_PACE_BURST_MB=64
export BB_VRAM_COPY_CAP_MB=128 BB_HOT_PAGES_MB=64
export DS3_Q_SSAO=0 DS3_Q_SHADOW=1 DS3_Q_LIGHTING=1 DS3_Q_EFFECT=1 DS3_Q_REFLECTION=0 DS3_Q_SHADER=1 DS3_Q_WATER=1 DS3_Q_DECAL=1
export DS3_UPSCALER=off
bionic=\$base/bionic-mia3
EOF
a shell "run-as $P sh -c 'cat files/bbport/bionic-local.sh; ls -l files/bbport/bionic-mia3/bin'"
echo "pronto: abra o DS3 Recomp em $S (o log deve dizer \"Guest memory: backed by a file\")"
