#!/usr/bin/env python3
"""Medicao do DS1 e do DS2 de Xbox 360 e do DS1 PC no aparelho, com build de debug.

Uso: python3 tools/bench_game.py <serial> <ds1|ds2|ds1_pc> <nome> [--save PASTA] [--secs 60] [--rounds 1] [--set 'cvar=valor']
                                 [--env 'VAR=valor'] [--keep] [--cold [PASTA]] [--settle 20]

--cold guarda o cache de shaders e pipelines do aparelho, abre o jogo sem ele (ou so com os arquivos da PASTA no lugar) e devolve
o original no fim. Com --settle 0 a medicao pega os engasgos da entrada no mundo.

Repoe o save, abre o jogo pelo adb, chega ao mundo pelo comando, espera assentar e mede. Cada rodada escreve uma linha em
build/lab/bench/jogos.tsv e uma captura <nome>_rN.png. Tempo por quadro: 360 pelo VdSwap (bench-start do AutoPilot), DS1 PC pelo
SurfaceFlinger (--latency). O "chegou ao mundo" vem do estado do jogo (gstate), e nao da imagem: o tools/bench.sh le a tela e
so reconhece os menus em ingles no Mi A3.
"""
import hashlib
import argparse, io, os, re, subprocess, sys, tarfile, time

APP = "com.dfdx047.bonfire"
EXT = f"/sdcard/Android/data/{APP}/files"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "build/lab/bench")
SAVES = {
    "ds1": os.path.join(ROOT, "build/lab/save-ds1-2026-12-01/B13EBABEBABEBABE"),  # patio do Undead Asylum
    "ds2": os.path.join(ROOT, "build/lab/saves-2026-12-17-backup/mia3/ds2/B13EBABEBABEBABE"),   # contem 465307E4/
    "ds1_pc": os.path.join(ROOT, "build/lab/saves-2026-12-17-backup/mia3/games/ds1_pc/saves"),  # contem NBGI/
}

p = argparse.ArgumentParser()
p.add_argument("serial"); p.add_argument("game", choices=["ds1", "ds2", "ds1_pc"]); p.add_argument("name")
p.add_argument("--save"); p.add_argument("--secs", type=int, default=60); p.add_argument("--rounds", type=int, default=1)
p.add_argument("--set", action="append", default=[]); p.add_argument("--env", default="")
p.add_argument("--data", help="ds1/ds2: pasta dos arquivos do jogo, se nao for a do app")
p.add_argument("--keep", action="store_true"); p.add_argument("--timeout", type=int, default=330)
p.add_argument("--max-temp", type=float, default=34.8)
p.add_argument("--cold", nargs="?", const="", default=None); p.add_argument("--settle", type=int, default=20)
p.add_argument("--keep-gpu-loss", action="store_true", help="nao apaga o aviso de GPU parada (testa a sessao segura)")
a = p.parse_args()
os.makedirs(OUT, exist_ok=True)
X360 = a.game != "ds1_pc"


def adb(*args, data=None, binary=False, check=False):
    r = subprocess.run(["adb", "-s", a.serial, *args], input=data, capture_output=True, check=check,
                       **({} if data is not None else {}))
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")


def sh(cmd):
    return adb("shell", cmd)


def log(msg):
    print(f"[{time.strftime('%T')}] {msg}", flush=True)


def cmd(c):
    sh(f"am broadcast -a {APP}.CMD -p {APP} --es cmd '{c}' >/dev/null")


def press(button, wait):
    if X360:
        cmd(f"press {button} 150")
    else:
        # Pelo proprio toque longo: o evento curto do 'input' pode cair entre duas leituras do XInput.
        key = {"A": "BUTTON_A", "START": "BUTTON_START"}[button]
        sh(f"input gamepad keyevent --longpress KEYCODE_{key}")
    time.sleep(wait)


def as_app(script):
    """Comando de shell com o usuario do app, ou com o shell onde o run-as nao enxerga a pasta (Mi A3)."""
    ok = sh(f"run-as {APP} ls {EXT} >/dev/null 2>&1 && echo ok").strip() == "ok"
    return f"run-as {APP} sh -c '{script}'" if ok else f"sh -c '{script}'"


def app_write(script, data):
    """Grava na pasta do app com o usuario do app (o adb push deixa dono shell e o jogo recebe EACCES). No Mi A3 o
    run-as nao enxerga /sdcard/Android/data, mas la o dono e sempre o do app, ate para o que o shell grava."""
    adb("exec-in", as_app(script), data=data)


def put_save():
    src = a.save or SAVES[a.game]
    dst = f"{EXT}/{a.game}/B13EBABEBABEBABE" if X360 else pc_root() + "/saves"
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w") as t:
        for name in sorted(os.listdir(src)):
            t.add(os.path.join(src, name), arcname=name)
    app_write(f"mkdir -p {dst} && cd {dst} && tar xf -", buf.getvalue())
    if as_app("").startswith("sh "):
        # Gravado pelo shell (Odin 3, Poco): sem isto o jogo le o save mas nao escreve nele, e para em "Falha ao salvar o jogo".
        sh(f"find {dst} -type d -exec chmod 777 {{}} +; find {dst} -type f -exec chmod 666 {{}} +")
    if not X360:
        # Ate a v0.6.2 o jogo le o save da raiz; a v0.6.3 o leva de la para saves/ ao abrir. Na raiz serve para as duas.
        app_write(f"cd {dst} && mv -f NBGI/DarkSouls/DRAKS0005.sl2 ../DRAKS0005.sl2 && rm -f ../saves_copias/*pasta-saves*", b"")
        dst = pc_root()
    want = sorted(hashlib.md5(open(os.path.join(d, f), "rb").read()).hexdigest() for d, _, fs in os.walk(src) for f in fs)
    for _ in range(20):
        found = re.findall(r"^[0-9a-f]{32}", sh(as_app(f"find {dst} -type f" + ("" if X360 else " -name DRAKS0005.sl2") + " -exec md5sum {} +")), re.M)
        if set(want) <= set(found):
            break
        time.sleep(0.5)
    else:
        sys.exit(f"save nao chegou inteiro em {dst}")
    log(f"save reposto de {os.path.relpath(src, ROOT)}")


def pc_root():
    exe = sh(f"find {EXT}/games/ds1_pc -maxdepth 3 -iname DARKSOULS.exe | head -1").strip()
    if not exe:
        sys.exit("DARKSOULS.exe nao esta no aparelho")
    return os.path.dirname(exe)


def pid():
    return sh(f"pidof {APP}:game").strip()


def guest_state():
    cmd(f"gstate {a.game[2]}")
    time.sleep(0.6)
    lines = [l for l in sh(f"tail -n 6 {EXT}/logs/app.log").splitlines() if "gstate:" in l]
    return lines[-1].split("gstate:")[1].strip() if lines else ""


def perf_lines(n=1):
    f = f"{a.game}_last.log"
    tag = "dbz3: perf fps" if X360 else "DS1-PERF"
    return sh(f"grep -a '{tag}' {EXT}/logs/{f} | tail -n {n}").splitlines()


def in_world():
    if X360:
        s = guest_state()
        return " res=1 " in s, s[:60]
    if int(sh(f"stat -c %Y {EXT}/logs/{a.game}_last.log 2>/dev/null").strip() or 0) < started:
        return False, "sem log desta sessao"
    l = perf_lines(3)
    d = [(float(m.group(1)), int(m.group(2)), int(m.group(3))) for x in l
         for m in [re.search(r"fps=([\d.]+).*draws=(\d+) clears=(\d+)", x)] if m]
    # Por quadro: titulo e menus tem menos de 200 desenhos e 2 ou 3 limpezas; o mundo, de 250 para cima e 8 ou 9.
    per = [(n / max(f, 1), c / max(f, 1)) for f, n, c in d]
    return len(per) == 3 and min(x for x, _ in per) > 200 and min(c for _, c in per) > 5, " ".join(f"{x:.0f}" for x, _ in per)


def layer():
    names = [l.strip() for l in sh("dumpsys SurfaceFlinger --list").splitlines() if APP in l]
    best = [l for l in names if "SurfaceView" in l and "(BLAST)" in l] or [l for l in names if "SurfaceView" in l]
    best = [re.sub(r"^RequestedLayerState\{(.*?) parentId=.*$", r"\1", l) for l in best]
    return best[-1] if best else None


def sf_frames(secs):
    """Instantes de apresentacao (ns) da camada do jogo; o anel guarda uns 128 quadros, entao le a cada 1 s."""
    name = layer()
    seen = set()
    end = time.time() + secs
    while time.time() < end:
        for l in sh(f"dumpsys SurfaceFlinger --latency '{name}'").splitlines()[1:]:
            f = l.split()
            if len(f) == 3 and f[1] not in ("0", "9223372036854775807"):
                seen.add(int(f[1]))
        time.sleep(1)
    t = sorted(seen)
    return [(y - x) / 1e6 for x, y in zip(t, t[1:])]


def summary(name, ft, perf, extra):
    total = sum(ft) / 1000
    s = sorted(ft)
    q = lambda k: s[min(len(s) - 1, int(k * len(s)))]
    worst = s[-max(1, len(s) // 100):]
    num = lambda rx: [float(m.group(1)) for l in perf for m in [re.search(rx, l)] if m]
    avg = lambda v: f"{sum(v) / len(v):.1f}" if v else "-"
    cols = [name, a.game, f"{total:.1f}s", f"fps={len(ft) / total:.1f}", f"1%low={1000 / (sum(worst) / len(worst)):.1f}",
            f"p50={q(.5):.1f}", f"p95={q(.95):.1f}", f"p99={q(.99):.1f}", f"max={s[-1]:.0f}",
            f">50ms={sum(x > 50 for x in ft)}"]
    if X360:
        cols += [f"imagens_novas={avg(num(r'imagens_novas=([0-9.]+)'))}", f"gpu_ms={avg(num(r'gpu_ms avg=([0-9.]+)'))}", f"falhos={avg(num(r'pipelines_falhos=([0-9]+)'))}"]
    else:
        cols += [f"fps_jogo={avg(num(r'fps=([0-9.]+)'))}", f"cpu_ms={avg(num(r'work.=([0-9.]+)'))}",
                 f"present_ms={avg(num(r'present=([0-9.]+)'))}"]
    line = "\t".join(cols + extra)
    print(line, flush=True)
    with open(os.path.join(OUT, "jogos.tsv"), "a") as f:
        f.write(line + "\n")


KGSL = "/sys/class/kgsl/kgsl-3d0/gpuclk"
KGSLCTL = "/data/local/tmp/kgslctl"  # tools/kgslctl.c; so nos Adreno


def measure(name):
    process = pid()
    clock = subprocess.Popen(["adb", "-s", a.serial, "shell",
                              f"i=0; while [ $i -lt {a.secs // 2} ] && [ -r {KGSL} ]; do cat {KGSL}; sleep 2; i=$((i+1)); done"],
                             stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, stdin=subprocess.DEVNULL)
    top = subprocess.Popen(["adb", "-s", a.serial, "shell", f"top -H -b -d {max(8, a.secs - 12)} -n 2 -p {process} -o TID,%CPU,CMD"],
                           stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    if X360:
        cmd("bench-start"); shown = sf_frames(a.secs); cmd(f"bench-stop {name}"); time.sleep(1.5)
        ft = [float(x) for x in sh(f"cat {EXT}/logs/bench_{name}.txt; rm -f {EXT}/logs/bench_{name}.txt").split()]
    else:
        ft = shown = sf_frames(a.secs)
    rows = [r.split(None, 2) for r in top.communicate(timeout=30)[0].decode("utf-8", "replace").split("TID")[-1].splitlines()[1:]]
    rows = sorted((r for r in rows if len(r) == 3 and re.fullmatch(r"[\d.]+", r[1])), key=lambda r: -float(r[1]))
    mhz = sorted(int(x) // 1000000 for x in clock.communicate(timeout=30)[0].split())
    mhz = f"{mhz[0]}/{sum(mhz) // len(mhz)}/{mhz[-1]}" if mhz else "-"
    cpu = ",".join(f"{r[2].strip()[:15]}={r[1]}" for r in rows[:6])
    with open(os.path.join(OUT, name + ".png"), "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", binary=True))
    mem = sh(f"grep -E 'VmRSS|VmSwap' /proc/{process}/status; grep MemAvailable /proc/meminfo")
    mb = [str(int(x) // 1024) for x in re.findall(r"(\d+) kB", mem)]
    temp = re.search(r"temperature: (\d+)", sh("dumpsys battery"))
    if not ft or pid() != process:
        keep_evidence(name)
    if not ft:
        sys.exit(f"{name}: sem quadros")
    summary(name, ft, perf_lines(a.secs // (5 if X360 else 1)),
            [f"fps_tela={1000 * len(shown) / sum(shown):.1f}" if shown else "fps_tela=-",  # quadro substituido na fila nao aparece
             f"rss/swap/livre={'/'.join(mb)}", f"bat={int(temp.group(1)) / 10 if temp else '-'}", f"gpu_mhz={mhz}", f"cpu:{cpu}"])


def keep_evidence(name):
    """O jogo morreu ou nao mostrou quadros: log da sessao e aviso de GPU parada, antes que a proxima rodada os apague."""
    last = f"{a.game}_last.log"
    with open(os.path.join(OUT, name + "_morte.log"), "wb") as f:
        f.write(adb("exec-out", f"cat {EXT}/gpu_lost_*.txt {EXT}/logs/{last} 2>/dev/null; logcat -d -b crash -t 200", binary=True))


def governor():
    """O "turbo" da v0.6.2 sobra ligado no aparelho quando o jogo morre e contamina a rodada seguinte."""
    sh(f"[ -x {KGSLCTL} ] && {KGSLCTL} 1")


def battery():
    m = re.search(r"temperature: (\d+)", sh("dumpsys battery"))
    return int(m.group(1)) / 10 if m else 0


def cache_back():
    """O cache guardado por uma rodada --cold, desta vez ou de uma que caiu no meio."""
    c = f"{EXT}/{a.game}/cache"
    sh(as_app(f"[ -d {c}/shaders.keep ] && rm -rf {c}/shaders && mv {c}/shaders.keep {c}/shaders"))


sh(f"am force-stop {APP}"); time.sleep(1)
if not a.keep_gpu_loss:
    sh(f"rm -f {EXT}/gpu_lost_*.txt")  # senao a rodada abre no perfil conservador (R4)
governor()
cache_back()
t = time.time()
if battery() > a.max_temp:
    sh("input keyevent 223")  # tela apagada esfria mais rapido
    while battery() > a.max_temp and time.time() - t < 900:  # regra da medicao: comecar com a bateria abaixo de 35 C
        time.sleep(15)
# Com a tela apagada ou bloqueada o Android pausa a Activity e o jogo nem chega a carregar.
sh("input keyevent 224; wm dismiss-keyguard"); time.sleep(2)
if "mWakefulness=Awake" not in sh("dumpsys power | grep mWakefulness="):
    sys.exit("a tela nao acendeu")
if time.time() - t > 15:
    log(f"esfriou por {time.time() - t:.0f} s, bateria a {battery()} C")
put_save()
if a.cold is not None:
    c = f"{EXT}/{a.game}/cache"
    sh(as_app(f"mv {c}/shaders {c}/shaders.keep; mkdir -p {c}/shaders/shareable"))
    if sh(f"ls {c}/shaders").split() != ["shareable"] or sh(f"ls {c}/shaders/shareable").split():
        sys.exit("o cache nao saiu do lugar")
    for f in sorted(os.listdir(a.cold)) if a.cold else []:
        data = open(os.path.join(a.cold, f), "rb").read()
        app_write(f"cat > {c}/shaders/shareable/{f}", data)
        for _ in range(20):
            if hashlib.md5(data).hexdigest() in sh(f"md5sum {c}/shaders/shareable/{f}"):
                break
            time.sleep(0.5)
        else:
            sys.exit(f"{f} nao chegou inteiro")
started = int(sh("date +%s").strip())  # relogio do aparelho, que pode estar errado
if X360:
    cv = "\n".join(["dbz3_perf_logging = true"] + ([f"game_data_root = {a.data}"] if a.data else []) + a.set) + "\n"
    app_write(f"cat > {EXT}/cvars.txt", cv.encode())
    for _ in range(10):  # o exec-in volta antes de o aparelho terminar de gravar
        if sh(f"cat {EXT}/cvars.txt").strip() == cv.strip():
            break
        time.sleep(0.5)
    else:
        sys.exit("cvars.txt nao foi gravado")
    sh(f"am start -n {APP}/.game.GameActivity -e {APP}.GAME {a.game}")
else:
    sh(f"am start -n {APP}/.game.PcGameActivity -e {APP}.GAME ds1_pc" + (f" -e {APP}.ENV '{a.env}'" if a.env else ""))
t0 = time.time()
log("jogo aberto")
time.sleep(20)
step = 0
while True:
    ok, why = in_world()
    if ok:
        break
    if time.time() - t0 > a.timeout or not pid():
        with open(os.path.join(OUT, a.name + "_falha.png"), "wb") as f:
            f.write(adb("exec-out", "screencap", "-p", binary=True))
        keep_evidence(a.name)
        sys.exit(f"nao entrou no jogo ({why}); ver {a.name}_falha.png")
    press("START" if step % 4 == 0 else "A", 4)
    step += 1
log(f"no mundo em {time.time() - t0:.0f} s ({why}); assentando {a.settle} s")
time.sleep(a.settle)
for r in range(1, a.rounds + 1):
    measure(f"{a.name}_r{r}")
with open(os.path.join(OUT, a.name + ".log"), "wb") as f:  # para conferir ou recalcular depois
    f.write(adb("exec-out", f"cat {EXT}/logs/" + (f"{a.game}_last.log" if X360 else "ds1_pc_last.log"), binary=True))
if not a.keep:
    sh(f"am force-stop {APP}")
    governor()
if a.cold is not None and not a.keep:
    cache_back()
if X360:
    sh(f"rm -f {EXT}/cvars.txt")
