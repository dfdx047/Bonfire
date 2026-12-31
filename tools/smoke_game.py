#!/usr/bin/env python3
"""Teste de fumaca de um port no aparelho, com build de debug: responde "ainda funciona?", nao "ficou mais rapido?".

Uso: python3 tools/smoke_game.py <serial> <ds1|ds2|ds1_pc> <nome> [--min 10] [--ciclos 5] [--so etapa,etapa] [--data PASTA] [--save PASTA]

Etapas, nesta ordem (cada boot repoe o save do tools/bench_game.py):
  frio      abre sem cache de shaders e entra no mundo (so 360)
  driver    guarda o driver alternativo ativo, abre com o do sistema e devolve o driver (pula se nao houver alternativo)
  quente    abre com o cache normal; as etapas seguintes usam esta sessao
  tela      N ciclos de tela apagada e de tela inicial; o jogo tem de voltar a mostrar quadros
  parado    M minutos sem tocar em nada
  andando   M minutos girando em volta do ponto do save

Passa quando o processo e o mesmo do comeco ao fim, sempre voltam quadros, nenhum pipeline falhou e a memoria nao cresce mais
de 300 MB entre o comeco e o fim de cada trecho longo. O resultado vai para build/lab/bench/fumaca.tsv.
"""
import argparse, os, re, subprocess, sys, time

APP = "com.dfdx047.bonfire"
EXT = f"/sdcard/Android/data/{APP}/files"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "build/lab/bench")
STEPS = ["frio", "driver", "quente", "tela", "parado", "andando"]

p = argparse.ArgumentParser()
p.add_argument("serial"); p.add_argument("game", choices=["ds1", "ds2", "ds1_pc"]); p.add_argument("name")
p.add_argument("--min", type=float, default=10); p.add_argument("--ciclos", type=int, default=5)
p.add_argument("--so", default=",".join(STEPS)); p.add_argument("--data"); p.add_argument("--save")
a = p.parse_args()
only = a.so.split(",")
if set(only) - set(STEPS):
    p.error(f"etapas: {', '.join(STEPS)}")
if {"tela", "parado", "andando"} & set(only) and "quente" not in only:
    p.error("tela, parado e andando precisam da etapa quente")
X360 = a.game != "ds1_pc"
results = []


def sh(cmd):
    return subprocess.run(["adb", "-s", a.serial, "shell", cmd], capture_output=True, text=True, errors="replace").stdout


def note(step, ok, detail):
    results.append(ok)
    line = "\t".join([a.name, a.game, step, "passou" if ok else "FALHOU", detail])
    print(line, flush=True)
    with open(os.path.join(OUT, "fumaca.tsv"), "a") as f:
        f.write(line + "\n")


def pid():
    return sh(f"pidof {APP}:game").strip()


def frames(secs=3):
    """Quadros que a camada do jogo mostrou em `secs`, pelo SurfaceFlinger."""
    names = [re.sub(r"^RequestedLayerState\{(.*?) parentId=.*$", r"\1", l.strip())
             for l in sh("dumpsys SurfaceFlinger --list").splitlines() if APP in l and "SurfaceView" in l]
    names = [n for n in names if "(BLAST)" in n] or names
    if not names:
        return 0
    sh(f"dumpsys SurfaceFlinger --latency-clear '{names[-1]}'")
    time.sleep(secs)
    rows = [l.split() for l in sh(f"dumpsys SurfaceFlinger --latency '{names[-1]}'").splitlines()[1:]]
    return len({r[1] for r in rows if len(r) == 3 and r[1] not in ("0", "9223372036854775807")})


def failed_pipelines():
    """Erros de criacao de pipeline no log da sessao: contador do SDK no 360, mensagens do DXVK no PC."""
    log = f"{EXT}/logs/{a.game}_last.log"
    if X360:
        found = re.findall(r"pipelines_falhos=(\d+)", sh(f"grep -a 'dbz3: perf fps' {log} | tail -n 1"))
        return int(found[0]) if found else 0
    return int(sh(f"grep -a -c -i 'Failed to compile pipeline\\|Failed to create .*pipeline' {log}").strip() or 0)


def rss():
    m = re.search(r"VmRSS:\s+(\d+)", sh(f"cat /proc/{pid() or 0}/status"))
    return int(m.group(1)) // 1024 if m else 0


def battery():
    m = re.search(r"temperature: (\d+)", sh("dumpsys battery"))
    return int(m.group(1)) / 10 if m else 0


def boot(step, *extra, keep=True):
    cmd = [sys.executable, os.path.join(ROOT, "tools/bench_game.py"), a.serial, a.game, f"fumaca_{a.name}_{step}", "--secs", "15",
           "--settle", "5", *(["--keep"] if keep else []), *extra]
    for k in ("data", "save"):
        if getattr(a, k):
            cmd += [f"--{k}", getattr(a, k)]
    r = subprocess.run(cmd, capture_output=True, text=True)
    lines = [l for l in (r.stdout + r.stderr).splitlines() if l.strip()]
    world = next((re.search(r"no mundo em (\d+) s", l).group(1) for l in lines if "no mundo em" in l), None)
    bad = failed_pipelines()
    note(step, r.returncode == 0 and (bool(pid()) or not keep) and bad == 0,
         f"mundo em {world} s, pipelines falhos {bad}" if world else (lines[-1][:160] if lines else "sem saida"))
    return r.returncode == 0


def long_run(step, move):
    first, start, end = pid(), rss(), time.time() + a.min * 60
    still = 0
    hot = 0
    while time.time() < end:
        if move:
            move()
        else:
            time.sleep(min(20, max(1, end - time.time())))
        hot = max(hot, battery())
        if pid() != first:
            return note(step, False, f"o processo caiu {a.min * 60 - (end - time.time()):.0f} s depois do comeco")
        still += frames() == 0
    grew, bad = rss() - start, failed_pipelines()
    note(step, still == 0 and bad == 0 and grew < 300,
         f"{a.min:g} min, vezes sem quadro {still}, memoria {start}{grew:+d} MB, pipelines falhos {bad}, bateria ate {hot} C")


def walk():
    """Uma volta curta: frente, direita, tras, esquerda. No PC, pelo direcional de toque (canto inferior esquerdo)."""
    if X360:
        for axis, v in ((1, 1), (0, 1), (1, -1), (0, -1)):
            sh(f"am broadcast -a {APP}.CMD -p {APP} --es cmd 'axis {axis} {v} 1500' >/dev/null")
            time.sleep(1.7)
        return
    w, h = sorted(map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1]), reverse=True)
    x, y, d = int(w * .14), int(h * .72), int(h * .14)
    for dx, dy in ((0, -d), (d, 0), (0, d), (-d, 0)):
        sh(f"input swipe {x} {y} {x + dx} {y + dy} 1500")


def screen():
    first, bad = pid(), []
    for i in range(1, a.ciclos + 1):
        sh("input keyevent 223"); time.sleep(3)
        sh("input keyevent 224; wm dismiss-keyguard"); time.sleep(3)
        if not frames():
            bad.append(f"tela {i}")
        sh("input keyevent 3"); time.sleep(3)
        sh(f"am start -n {APP}/.game.{'GameActivity' if X360 else 'PcGameActivity'} -e {APP}.GAME {a.game} >/dev/null")
        time.sleep(3)
        if not frames():
            bad.append(f"inicio {i}")
        if pid() != first:
            return note("tela", False, f"o processo mudou no ciclo {i}")
    note("tela", not bad, f"{a.ciclos} ciclos, sem quadro depois de: {', '.join(bad) or 'nenhum'}")


def without_driver():
    d = f"/data/data/{APP}/files/driver"
    if "ok" not in sh(f"run-as {APP} sh -c 'ls {d}/*.so >/dev/null 2>&1 && echo ok'"):
        return print("sem driver alternativo ativo (ou sem acesso a ele): etapa driver pulada")
    sh(f"am force-stop {APP}; run-as {APP} mv {d} {d}.fumaca")
    try:
        boot("driver")
    finally:
        sh(f"am force-stop {APP}; run-as {APP} sh -c 'rm -rf {d}; mv {d}.fumaca {d}'")
        if "ok" not in sh(f"run-as {APP} sh -c 'ls {d}/*.so >/dev/null 2>&1 && echo ok'"):
            sys.exit(f"ATENCAO: o driver nao voltou; esta em {d}.fumaca")


os.makedirs(OUT, exist_ok=True)
try:
    if "frio" in only and X360:
        boot("frio", "--cold", keep=False)  # sem --keep o bench_game.py devolve o cache no fim
    if "driver" in only:
        without_driver()
    if "quente" in only and boot("quente"):
        if "tela" in only:
            screen()
        if "parado" in only and pid():
            long_run("parado", None)
        if "andando" in only and pid():
            long_run("andando", walk)
finally:
    sh(f"am force-stop {APP}")
sys.exit(0 if results and all(results) else 1)
