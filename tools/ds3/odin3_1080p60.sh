#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

# Configura o DS3 Recomp (com.lazaer.ds3, v0.2, APK debuggable) para 1080p60 num aparelho Adreno 8xx (medido no AYN Odin 3,
# Adreno 830, Turnip Gen8 V39): cena 960x540 + GSR 2 até a saída 1080p, unlock de 60 FPS, os dois ganhos que o
# ds3-recomp só liga no Adreno 7xx e a simplificação de malha (LOD gen) com personagens. Medições: reports/11.
#
# Uso: tools/ds3/odin3_1080p60.sh [serial-adb]        (o app precisa ter sido aberto uma vez, para criar bbport.ini)
#      tools/ds3/odin3_1080p60.sh [serial-adb] --undo (volta ao padrão do app: tira as chaves e o bionic-local.sh)
#
# Só usa run-as e "cat >" (sem sed -i nem adb push sobre arquivos do app). Fecha o jogo antes de mexer.
set -euo pipefail
S=${1:-192.168.1.247:5555}
UNDO=${2:-}
P=com.lazaer.ds3
a() { adb -s "$S" "$@"; }
a shell "run-as $P test -f files/bbport/bbport.ini" || { echo "bbport.ini não existe: abra o app uma vez" >&2; exit 1; }
a shell "am force-stop $P"
KEYS='^(ds3_scene_res|ctrl_fps_unlock|fps_limit|ctrl_gsr2_res)='
if [ "$UNDO" = --undo ]; then
    a shell "run-as $P sh -c 'grep -vE \"$KEYS\" files/bbport/bbport.ini > files/bbport/.ini.tmp; echo fps_limit=60 >> files/bbport/.ini.tmp; cat files/bbport/.ini.tmp > files/bbport/bbport.ini; rm -f files/bbport/.ini.tmp files/bbport/bionic-local.sh'"
    echo "padrão do app restaurado em $S"; exit 0
fi
# bbport.ini: cena 960x540 (variante do catálogo ds3-scene), GSR 2 cheio até a saída, unlock + limite 60
a shell "run-as $P sh -c 'grep -vE \"$KEYS\" files/bbport/bbport.ini > files/bbport/.ini.tmp; printf \"%s\n\" ds3_scene_res=960x540 ctrl_fps_unlock=1 fps_limit=60 >> files/bbport/.ini.tmp; cat files/bbport/.ini.tmp > files/bbport/bbport.ini; rm files/bbport/.ini.tmp'"
# bionic-local.sh (lido por run-bionic.sh depois dos padrões; vence o preset)
a shell "run-as $P sh -c 'cat > files/bbport/bionic-local.sh'" <<'EOF'
# Bonfire: Adreno 8xx 1080p60 (tools/ds3/odin3_1080p60.sh, reports/11)
export DS3_COPY_DEST_IMAGE=1
export DS3_CLUSTER_CULL_MORE=1
export DS3_LOD_GEN=1
export DS3_LOD_GEN_PX=2.0
export DS3_LOD_GEN_MB=256
export DS3_LOD_CULL=1
export DS3_LOD_GEN_CHARACTERS=1
EOF
a shell "run-as $P sh -c 'grep -E \"$KEYS\" files/bbport/bbport.ini; cat files/bbport/bionic-local.sh'"
echo "pronto: abra o DS3 Recomp em $S"
