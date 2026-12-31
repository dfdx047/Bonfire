#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

# Medicao reprodutivel do DS1 no aparelho (build de debug, com o AutoPilot).
#
# O que faz: repoe o save de teste (build/lab/save-ds1-2026-12-01, copia do save do aparelho),
# abre o jogo direto pelo adb com as cvars dadas (cvars.txt), passa os avisos, o titulo e o
# LOAD GAME, espera o jogo carregar (barra de vida no HUD), faz o cenario e mede N segundos:
# intervalo entre frames (VdSwap), CPU por thread (top), GPU (linhas "dbz3: perf") e audio
# (linhas "audio 1.00s"). No fim, fecha o jogo e repoe o cvars.txt vazio.
#
# Uso:
#   bash tools/bench.sh <serial> <nome> <cenario> [cvar = valor ...]
#   bash tools/bench.sh 192.168.1.136:5555 base_p1 p1
#   bash tools/bench.sh 192.168.1.136:5555 teste_p1 p1 'draw_resolution_percent = 40'
# Cenarios (ver docs no PROGRESS.md, "Pontos de teste"):
#   p1 = area inicial: fogueira do patio do Undead Asylum, parado, camera padrao.
#   p2 = area aberta: do mesmo ponto, camera a rodar devagar 360 graus (patio inteiro + ceu).
#   p3 = area pesada: anda ate ao salao do Asylum Demon e mede com o chefe em cena.
# Variaveis: SECS (padrao 60) = segundos medidos; KEEP=1 deixa o jogo aberto; NOSAVE=1 nao repoe o save.
# Resultado: build/lab/bench/<nome>.{txt,log,top,png} e uma linha em build/lab/bench/resumo.tsv.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
D="$1"; N="$2"; SC="$3"; shift 3
APP=com.dfdx047.bonfire
A="/sdcard/Android/data/$APP/files"
OUT="$ROOT/build/lab/bench"; mkdir -p "$OUT"
SAVE="$ROOT/build/lab/save-ds1-2026-12-01/B13EBABEBABEBABE"
SECS="${SECS:-60}"
log() { echo "[$(date +%T)] $*"; }
cmd() { adb -s "$D" shell am broadcast -a "$APP.CMD" -p "$APP" --es cmd "'$1'" > /dev/null; }
press() { cmd "press $1 ${3:-150}"; sleep "$2"; }
axis() { cmd "axis $1 $2 $3"; }
shot() { adb -s "$D" exec-out screencap -p > "$1"; }
screen() {  # o que esta na tela: ingame, loading, start (titulo "PRESS START"), menu (titulo com LOAD GAME) ou other
  shot "$OUT/.probe.png"
  python3 -W ignore - "$OUT/.probe.png" <<'PY'
import sys
from PIL import Image
im = Image.open(sys.argv[1]).convert('RGB')
def frac(box, cond):
    r = im.crop(box).resize((max(1, (box[2] - box[0]) // 3), max(1, (box[3] - box[1]) // 3)), Image.NEAREST)
    px = [r.getpixel((x, y)) for y in range(r.size[1]) for x in range(r.size[0])]
    return sum(1 for p in px if cond(p)) / len(px)
hp = sum(1 for x in range(330, 531, 20) if (lambda p: p[0] > 60 and p[0] > p[1] + 25)(im.getpixel((x, 80))))
mid = frac((600, 300, 1000, 430), lambda p: sum(p) > 600)
press = frac((650, 555, 905, 580), lambda p: sum(p) > 540)
hl = frac((665, 580, 895, 602), lambda p: p[0] > 70 and p[0] > p[2] + 40)
load = frac((240, 638, 360, 660), lambda p: sum(p) > 540)
if hp >= 8: print('ingame')
elif mid > 0.2 and hl > 0.2: print('menu')
elif mid > 0.2 and press > 0.05: print('start')
elif 0.04 < load < 0.5 and press < 0.5: print('loading')
else: print('other')
PY
}

adb -s "$D" shell am force-stop "$APP"
sleep 1
if [ "${NOSAVE:-0}" != 1 ]; then
  for f in "$SAVE"/4E4D083A/00000001/DRAKS0005/*; do
    adb -s "$D" push "$f" "$A/ds1/B13EBABEBABEBABE/4E4D083A/00000001/DRAKS0005/" > /dev/null 2>&1
  done
fi
CV="dbz3_perf_logging = true\n"
for l in "$@"; do CV="$CV$l\n"; done
adb -s "$D" shell "printf '$CV' > $A/cvars.txt"
adb -s "$D" logcat -c
log "abrir o jogo ($N, cenario $SC)"
adb -s "$D" shell am start -n "$APP/.game.GameActivity" -e "$APP.GAME" ds1 > /dev/null
sleep 20
# Avisos (autosave, "nao saiu pelo menu", "sem Xbox LIVE") e logos: A. Titulo: START. Menu do
# titulo: A (LOAD GAME ja selecionado). Lista de saves: A (slot 1). No carregamento so espera (um A
# ao chegar perto da fogueira faria descansar).
T0N=$(date +%s)
while :; do
  S=$(screen)
  [ "$S" = ingame ] && break
  [ $(( $(date +%s) - T0N )) -gt 300 ] && { cp "$OUT/.probe.png" "$OUT/${N}_falha.png"; log "nao entrou no jogo (ver ${N}_falha.png)"; exit 1; }
  case "$S" in
    start) press START 3 ;;
    loading) sleep 3 ;;
    *) press A 3 ;;
  esac
done
cmd "cvar dbz3_perf_logging=true"
log "no jogo; a assentar 15 s"
sleep 15

case "$SC" in
  p1) ;;
  p2) ;;  # a camera roda durante a medicao (abaixo)
  p3)
    # Da fogueira ate ao portao do salao (escadas em frente) e entrar: o demonio cai do teto.
    axis 1 -1 6500; sleep 7
    press A 1.5; sleep 6   # abrir o portao
    axis 1 -1 3000; sleep 8 ;;
  *) echo "cenario desconhecido: $SC" >&2; exit 1 ;;
esac

PID=$(adb -s "$D" shell pidof "$APP:game" | tr -d '\r')
log "medir $SECS s (pid $PID)"
cmd "bench-start"
T0=$(date +%s)
DT0=$(adb -s "$D" shell date +%T | tr -d '\r')
if [ "$SC" = p2 ]; then
  # Volta completa da camera em ~SECS s: impulsos curtos no analogico direito.
  ( E=$((T0 + SECS - 2)); while [ "$(date +%s)" -lt "$E" ]; do axis 2 0.35 900; sleep 1; done ) &
  ROT=$!
fi
sleep $((SECS / 2 - 5))
adb -s "$D" shell "top -H -b -d 10 -n 2 -p $PID -o TID,%CPU,CPU,PR,NI,CMD" 2>/dev/null \
  | awk '/TID/{n++;next} n==2' | sort -k2 -rn | head -14 > "$OUT/$N.top"
shot "$OUT/$N.png"
while [ "$(date +%s)" -lt $((T0 + SECS)) ]; do sleep 1; done
cmd "bench-stop $N"
DT1=$(adb -s "$D" shell date +%T | tr -d '\r')
[ -n "${ROT:-}" ] && wait "$ROT" || true
sleep 2
adb -s "$D" pull "$A/logs/bench_$N.txt" "$OUT/$N.txt" > /dev/null
adb -s "$D" pull "$A/logs/ds1_last.log" "$OUT/$N.log" > /dev/null
[ "${KEEP:-0}" = 1 ] || adb -s "$D" shell am force-stop "$APP"
adb -s "$D" shell "rm -f $A/cvars.txt $A/logs/bench_$N.txt"
python3 "$ROOT/tools/bench_stats.py" "$OUT/$N.txt" "$OUT/$N.log" "$OUT/$N.top" "$N" "$SC" "$DT0" "$DT1" | tee -a "$OUT/resumo.tsv"
