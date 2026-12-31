#!/usr/bin/env python3
"""Mede o DS3 dentro do mundo num APK de depuracao: bench_ds3.py SERIAL NOME --game PASTA --save PASTA [--aot PASTA]
[--env K=V;..] [--set chave=valor] [--profile mali_low] [--secs 60] [--rounds 1] [--keep]. Um resultado por linha em build/lab/bench/ds3.tsv.

--save: pasta com CUSAxxxxx/DS30000 (vai para o usuario 1, com o usuario do app). --aot: libbbaot.so + .json no lugar do
embutido; sem a opcao, o embutido volta a valer. O mundo e reconhecido pelos desenhos por quadro do proprio log."""
import argparse, struct, io, os, re, subprocess, sys, tarfile, time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "build/lab/bench"); os.makedirs(OUT, exist_ok=True)
APP = "com.dfdx047.bonfire"
EXT = f"/sdcard/Android/data/{APP}/files"
BB = "files/ds3/bbport"  # interno, visto pelo run-as
p = argparse.ArgumentParser()
p.add_argument("serial"); p.add_argument("name"); p.add_argument("--game", required=True); p.add_argument("--save")
p.add_argument("--aot"); p.add_argument("--env", default=""); p.add_argument("--set", action="append", default=[])
p.add_argument("--secs", type=int, default=60); p.add_argument("--rounds", type=int, default=1)
p.add_argument("--keep", action="store_true"); p.add_argument("--timeout", type=int, default=420)
p.add_argument("--max-temp", type=float, default=34.0); p.add_argument("--settle", type=int, default=20)
p.add_argument("--profile", default="custom", help="mali_low em GPU Mali: o perfil que o app escolhe nela")
a = p.parse_args()
log = lambda m: print(f"[{time.strftime('%H:%M:%S')}] {m}", flush=True)


def adb(*c, data=None, binary=False):
    r = subprocess.run(["adb", "-s", a.serial, *c], input=data, stdin=None if data else subprocess.DEVNULL, capture_output=True, timeout=300)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")


sh = lambda c: adb("shell", c)
app = lambda c: sh(f"run-as {APP} sh -c '{c}'")
# No Mi A3 o run-as nao enxerga /sdcard/Android/data; o shell sim, e o dono continua sendo o app.
EXT_AS = f"run-as {APP} sh -c" if sh(f"run-as {APP} ls {EXT} >/dev/null 2>&1 && echo ok").strip() == "ok" else "sh -c"
ext = lambda c: sh(f"{EXT_AS} '{c}'")
put = lambda path, data: adb("exec-in", f"{EXT_AS if path.startswith(EXT) else f'run-as {APP} sh -c'} 'cat > {path}'", data=data)
battery = lambda: int(re.search(r"temperature: (\d+)", sh("dumpsys battery")).group(1)) / 10
pid = lambda: sh(f"pidof {APP}:ds3").split()
stats = lambda n: [l for l in ext(f"grep -a \"Frame stats:\" {EXT}/logs/ds3_last.log | tail -n {n}").splitlines() if "FPS" in l]
num = lambda rx, ls: [float(m.group(1)) for l in ls for m in [re.search(rx, l)] if m]
seq = 0


def press(button, frames=4):
    global seq
    seq += 1
    app(f"echo \"bd{int(started) % 100000}_{seq} press {button} {frames}\" >> {BB}/android-pad.queue")


sh(f"am force-stop {APP}")
if battery() > a.max_temp:
    sh("input keyevent 3")  # nao apaga a tela: o aparelho poderia se bloquear
    t = time.time()
    while battery() > a.max_temp and time.time() - t < 900:
        time.sleep(15)
sh("input keyevent 224; wm dismiss-keyguard"); time.sleep(2)
if "isKeyguardShowing=true" in sh("dumpsys window | grep isKeyguardShowing"):
    sys.exit("nao entrou no mundo: aparelho bloqueado, desbloqueie a tela")
cfg = {"profile": f'"{a.profile}"', "overlay_level": "1", "game_dir": f'"{a.game}"'}
if a.profile != "mali_low":  # este o app completa sozinho; com qualquer outra chave ele deixaria de completar
    cfg.update({"scene": '"640x360"', "fps_limit": "60", "fps_unlock": '"1"'})
cfg.update(s.split("=", 1) for s in a.set)
put(f"{EXT}/ds3_settings.toml", "".join(f"{k.strip()} = {v.strip()}\n" for k, v in cfg.items()).encode())
sh(f"appops set {APP} MANAGE_EXTERNAL_STORAGE allow")
app(f"mkdir -p {BB}/aot; rm -f {BB}/aot/libbbaot.so {BB}/aot/libbbaot.json {BB}/android-pad.queue"); ext(f"rm -f {EXT}/logs/ds3_last.log")
if a.aot:
    for f in ("libbbaot.so", "libbbaot.json"):
        data = open(os.path.join(a.aot, f), "rb").read()
        put(f"{BB}/aot/{f}", data)
        for _ in range(60):
            if app(f"stat -c %s {BB}/aot/{f}").strip() == str(len(data)):
                break
            time.sleep(0.5)
        else:
            sys.exit(f"{f} nao chegou inteiro")
def save_folder():
    """A pasta de save que o jogo declara no param.sfo (INSTALL_DIR_SAVEDATA); pode nao ser o TITLE_ID."""
    b = adb("exec-out", f"cat {a.game}/sce_sys/param.sfo", binary=True)
    keys, data, n = struct.unpack_from("<III", b, 8)
    v = {}
    for i in range(n):
        k, _, size, _, at = struct.unpack_from("<HHIII", b, 20 + 16 * i)
        v[b[keys + k:b.index(0, keys + k)].decode()] = b[data + at:data + at + size].rstrip(b"\0").decode("utf-8", "replace")
    return v.get("INSTALL_DIR_SAVEDATA") or v["TITLE_ID"]


if a.save:
    titles = [n for n in sorted(os.listdir(a.save)) if re.fullmatch(r"CUSA\d{5}", n)]
    assert len(titles) == 1, f"{a.save}: uma pasta CUSA, e so uma"
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w") as t:
        t.add(os.path.join(a.save, titles[0]), arcname=save_folder())
    adb("exec-in", f"{EXT_AS} 'mkdir -p {EXT}/user_data/ds3/savedata/1 && cd {EXT}/user_data/ds3/savedata/1 && tar xf -'", data=buf.getvalue())
started = time.time()
sh(f"am start -n {APP}/.ds3.Ds3GameActivity -e {APP}.ENV 'BB_FRAME_STATS=1;BB_GPU_PROFILE=1;{a.env}'")
log("jogo aberto")
time.sleep(20)
shot = lambda n: open(os.path.join(OUT, n + ".png"), "wb").write(adb("exec-out", "screencap", "-p", binary=True))
while True:
    d = num(r"([\d.]+) draws/frame", stats(4))
    if len(d) == 4 and min(d) > 300:
        break
    if time.time() - started > a.timeout or not pid():
        shot(a.name + "_falha")
        open(os.path.join(OUT, a.name + ".log"), "wb").write(adb("exec-out", f"{EXT_AS} 'cat {EXT}/logs/ds3_last.log'", binary=True))
        sys.exit(f"{a.name}: nao entrou no mundo (desenhos {d}); ver {a.name}_falha.png")
    press("cross"); time.sleep(5)
log(f"no mundo em {time.time() - started:.0f} s ({d}); assentando {a.settle} s")
time.sleep(a.settle)
for r in range(1, a.rounds + 1):
    # ciclos de CPU do processo inteiro e da thread que mais trabalha, entre dois instantes
    snap = lambda: {l.split(" ", 1)[0]: l for l in sh(f"cat /proc/{pid()[0]}/task/*/stat").splitlines() if ")" in l}
    ticks = lambda l: sum(map(int, l.rsplit(")", 1)[1].split()[11:13]))
    n0 = len(stats(100000)); s0 = snap(); t0 = time.time()
    time.sleep(a.secs)
    s1 = snap(); dt = time.time() - t0; ls = stats(100000)[n0:]
    use = sorted(((ticks(s1[t]) - ticks(s0[t])) / 100, re.search(r"\((.*)\)", s1[t]).group(1)) for t in s1 if t in s0)[::-1]
    fps = num(r"([\d.]+) FPS", ls); f = sum(fps) / max(1, len(fps)); total = sum(u for u, _ in use)
    row = [f"{a.name}_r{r}", f"fps={f:.2f}", f"pior_ms={max(num(r'worst frame ([\d.]+)', ls), default=0):.0f}",
           f"desenhos={sum(num(r'([\d.]+) draws/frame', ls)) / max(1, len(ls)):.0f}", f"us_por_desenho={sum(num(r'GPU thread ([\d.]+)', ls)) / max(1, len(ls)):.2f}",
           f"nucleos={total / dt:.2f}", f"cpu_ms_quadro={1000 * total / dt / max(f, 0.1):.1f}", f"bat={battery()}",
           "cpu:" + ",".join(f"{n}={1000 * u / dt / max(f, 0.1):.1f}ms" for u, n in use[:6])]
    print("\t".join(row), flush=True); open(os.path.join(OUT, "ds3.tsv"), "a").write("\t".join(row) + "\n")
    shot(f"{a.name}_r{r}")
open(os.path.join(OUT, a.name + ".log"), "wb").write(adb("exec-out", f"{EXT_AS} 'cat {EXT}/logs/ds3_last.log'", binary=True))
if not a.keep:
    sh(f"am force-stop {APP}")
    if a.aot:
        app(f"rm -f {BB}/aot/libbbaot.so {BB}/aot/libbbaot.json")
