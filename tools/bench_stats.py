#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

"""Resumo de uma medicao do tools/bench.sh (uma linha TSV, tambem impressa no terminal).

Entradas: <frames.txt> <jogo.log> <top> <nome> <cenario> <hora_inicio> <hora_fim> (relogio do aparelho).
- frames.txt: intervalo entre VdSwaps seguidos (ms), um por linha.
- FPS medio = frames / tempo; FPS minimo = pior janela de 1 s; 1% low = 1000 / media dos 1% frames
  mais lentos; p99 = percentil 99 do tempo de frame; picos = frames > 50 ms (perceptiveis a 30 FPS).
- GPU: media das linhas "dbz3: perf ... gpu_ms avg=" dentro da janela (precisa de dbz3_perf_logging).
- Audio: soma dos underruns das linhas "audio 1.00s" dentro da janela.
"""
import re
import sys

frames_path, log_path, top_path, name, scen, t0, t1 = sys.argv[1:8]
ft = [float(x) for x in open(frames_path) if x.strip()]
if not ft:
    sys.exit(f"{name}: sem frames")
total = sum(ft) / 1000.0
avg_fps = len(ft) / total
# Pior janela de 1 s (frames que terminam dentro de cada segundo).
wins, acc, cnt = [], 0.0, 0
for x in ft:
    acc += x
    cnt += 1
    if acc >= 1000.0:
        wins.append(cnt * 1000.0 / acc)
        acc, cnt = 0.0, 0
min_fps = min(wins) if wins else avg_fps
s = sorted(ft)
k = max(1, len(s) // 100)
low1 = 1000.0 / (sum(s[-k:]) / k)
p = lambda q: s[min(len(s) - 1, int(q * len(s)))]
spikes50 = sum(1 for x in ft if x > 50.0)
spikes40 = sum(1 for x in ft if x > 40.0)

sec = lambda t: sum(float(a) * b for a, b in zip(t.split(':'), (3600, 60, 1)))
a, b = sec(t0), sec(t1)
if b < a:
    b += 86400
gpu, gpu_max, under, cbs, draws = [], 0.0, 0, 0, []
for line in open(log_path, errors='ignore'):
    m = re.match(r'\[\S+ (\d+:\d+:[\d.]+)\]', line)
    if not m:
        continue
    t = sec(m[1])
    if t < a and a - t > 43200:
        t += 86400
    if not (a <= t <= b):
        continue
    g = re.search(r'gpu_ms avg=([\d.]+) max=([\d.]+)', line)
    if g:
        gpu.append(float(g[1]))
        gpu_max = max(gpu_max, float(g[2]))
    d = re.search(r' draws=(\d+)', line)
    if d and 'gpu_ms' in line:
        draws.append(int(d[1]))
    u = re.search(r'audio [\d.]+s \| c0: (\d+) callbacks do stream, \d+ tocados, \d+ entregues, (\d+) underruns', line)
    if u:
        cbs += int(u[1])
        under += int(u[2])
top = []
for line in open(top_path, errors='ignore'):
    f = line.split(None, 5)
    if len(f) >= 6 and float(f[1]) >= 8.0:
        top.append(f"{f[5].strip()[:14]}={float(f[1]):.0f}%@cpu{f[2]}")
gpu_s = f"{sum(gpu) / len(gpu):.1f}" if gpu else "-"
draws_s = f"{sum(draws) / len(draws):.0f}" if draws else "-"
row = [name, scen, f"{len(ft)}", f"{total:.1f}s", f"fps={avg_fps:.1f}", f"min={min_fps:.1f}", f"1%low={low1:.1f}",
       f"ft_avg={1000 / avg_fps:.1f}", f"p50={p(0.5):.1f}", f"p95={p(0.95):.1f}", f"p99={p(0.99):.1f}",
       f"max={s[-1]:.0f}", f">40ms={spikes40}", f">50ms={spikes50}", f"gpu_ms={gpu_s}", f"gpu_max={gpu_max:.0f}",
       f"draws={draws_s}", f"underruns={under}/{cbs}cb", "cpu:" + ",".join(top[:6])]
print("\t".join(row))
