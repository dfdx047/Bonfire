#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

# A/B ao vivo de cvars com o jogo ja aberto no ponto de teste (tools/bench.sh ... com KEEP=1).
# Para cada variante "nome:cvar=valor[;cvar=valor]": muda as cvars pelo AutoPilot, espera 5 s,
# mede SECS segundos (padrao 30) e escreve a linha do resumo (build/lab/bench/ab.tsv).
# A ordem e repetida REP vezes (padrao 1) para ver o ruido.
#
# Uso: bash tools/ab.sh <serial> <prefixo> "base:" "mid1100:vulkan_mid_frame_submission_draws=1100" "big:!pin f0 GPU Commands"
# (um item comecado por ! e um comando do AutoPilot em vez de uma cvar)
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
D="$1"; P="$2"; shift 2
APP=com.dfdx047.bonfire
A="/sdcard/Android/data/$APP/files"
OUT="$ROOT/build/lab/bench"; mkdir -p "$OUT"
SECS="${SECS:-30}"
cmd() { adb -s "$D" shell am broadcast -a "$APP.CMD" -p "$APP" --es cmd "'$1'" > /dev/null; }
PID=$(adb -s "$D" shell pidof "$APP:game" | tr -d '\r')
[ -n "$PID" ] || { echo "o jogo nao esta aberto" >&2; exit 1; }
for r in $(seq 1 "${REP:-1}"); do
  for V in "$@"; do
    NAME="${V%%:*}"; SETS="${V#*:}"
    IFS=';' read -ra KV <<< "$SETS"
    for kv in "${KV[@]}"; do
      [ -z "$kv" ] && continue
      if [ "${kv:0:1}" = "!" ]; then cmd "${kv:1}"; else cmd "cvar $kv"; fi
    done
    sleep 5
    N="${P}_${NAME}_r$r"
    cmd "bench-start"
    DT0=$(adb -s "$D" shell date +%T | tr -d '\r')
    sleep $((SECS / 2 - 5))
    adb -s "$D" shell "top -H -b -d 10 -n 2 -p $PID -o TID,%CPU,CPU,PR,NI,CMD" 2>/dev/null \
      | awk '/TID/{n++;next} n==2' | sort -k2 -rn | head -14 > "$OUT/$N.top"
    sleep $((SECS - SECS / 2 - 5))
    cmd "bench-stop $N"
    DT1=$(adb -s "$D" shell date +%T | tr -d '\r')
    sleep 2
    adb -s "$D" pull "$A/logs/bench_$N.txt" "$OUT/$N.txt" > /dev/null 2>&1
    adb -s "$D" pull "$A/logs/ds1_last.log" "$OUT/$N.log" > /dev/null 2>&1
    adb -s "$D" shell "rm -f $A/logs/bench_$N.txt"
    python3 "$ROOT/tools/bench_stats.py" "$OUT/$N.txt" "$OUT/$N.log" "$OUT/$N.top" "$N" "$SETS" "$DT0" "$DT1" | tee -a "$OUT/ab.tsv"
  done
done
