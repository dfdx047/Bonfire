#!/usr/bin/env python3
"""Reproduz capturas .dfc no PC e compara a imagem, para pegar regressao do renderizador sem aparelho.

Uso:
  python3 tools/dfc_replay/run.py CAPTURA.dfc [--toml ds1.toml] [--set cvar=valor ...] [--out saida.png]
  python3 tools/dfc_replay/run.py --todas            compara cada captura do conjunto com a sua referencia
  python3 tools/dfc_replay/run.py --todas --aceitar  grava a imagem atual como referencia

O conjunto fica em build/lab/dfc/cap: <nome>.dfc, <nome>.toml (o arquivo de opcoes do aparelho, opcional) e <nome>.ref.png. Uma
captura tem dados do jogo: nunca vai para o git nem para o APK. A referencia e do proprio PC, porque cada GPU arredonda de um
jeito; ela so diz que a imagem mudou, e nao que esta certa. Olhe a imagem antes de aceitar.

Cada captura roda tambem sem VK_KHR_dynamic_rendering, que os drivers antigos da Qualcomm nao tem: o renderizador usa outro
caminho, e as duas imagens tem de ser iguais. Grave pelo menos 3 quadros: a luz do DS2 depende dos quadros anteriores.
"""
import argparse, glob, os, subprocess, sys
from PIL import Image, ImageChops, ImageStat

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SDK = os.path.join(ROOT, "external/rexglue-sdk")
LAB = os.path.join(ROOT, "build/lab/dfc")
CAP = os.path.join(LAB, "cap")
# Opcoes do aparelho que nao servem no PC: caminhos, janela, audio e driver Android.
SKIP = ("root", "log_", "adrenotools", "present_", "debug_overlay", "vibration", "deadzone", "volume", "language", "gpu_plugin",
        "async", "pc_", "souls_user", "souls_fps_limit", "ptbr", "drs_min", "zerofg")


# O nome do arquivo diz o jogo: <aparelho>_ds1.dfc.
TITLES = {"ds1": "4E4D083A", "ds2": "465307E4"}


def build():
    # As saidas do SDK vao para a pasta "out" ao lado do CMakeLists.txt dele. Uma pasta de atalhos poupa as do Android.
    link = os.path.join(LAB, "sdk")
    os.makedirs(link, exist_ok=True)
    for name in os.listdir(SDK):
        if name not in ("out", "CMakeLists.txt") and not name.startswith(".") and not os.path.lexists(os.path.join(link, name)):
            os.symlink(os.path.join(SDK, name), os.path.join(link, name))
    text = open(os.path.join(SDK, "CMakeLists.txt")).read()
    copy = os.path.join(link, "CMakeLists.txt")
    if not os.path.exists(copy) or open(copy).read() != text:
        open(copy, "w").write(text)
    env = dict(os.environ, TMPDIR=os.path.join(ROOT, "build/tmp"))
    os.makedirs(env["TMPDIR"], exist_ok=True)
    out = os.path.join(LAB, "b")
    with open(os.path.join(LAB, "build.log"), "w") as log:
        steps = [["ninja", "-C", out, "dfc_replay"]]
        if not os.path.exists(os.path.join(out, "build.ninja")):
            steps.insert(0, ["cmake", "-S", os.path.dirname(os.path.abspath(__file__)), "-B", out, "-G", "Ninja",
                             "-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_C_COMPILER=clang", "-DCMAKE_CXX_COMPILER=clang++",
                             "-DCMAKE_C_FLAGS=-march=x86-64-v2", "-DCMAKE_CXX_FLAGS=-march=x86-64-v2",
                             "-DREXGLUE_ENABLE_TRACY=OFF", f"-DREXSDK={link}"])
        for step in steps:
            if subprocess.run(step, stdout=log, stderr=log, env=env).returncode:
                sys.exit(f"nao compilou; ver {log.name}")
    return os.path.join(out, "dfc_replay")


def cvars(toml):
    out = []
    for line in open(toml) if toml and os.path.exists(toml) else []:
        key, eq, value = line.partition("=")
        if eq and not key.startswith("[") and not any(s in key for s in SKIP):
            out.append(f"{key.strip()}={value.strip().strip(chr(34))}")
    return out


def replay(tool, dfc, toml, extra, png):
    ppm = png + ".ppm"
    title = [f"titulo={t}" for name, t in TITLES.items() if name in os.path.basename(dfc)]
    r = subprocess.run([tool, dfc, ppm, *title, *cvars(toml), *extra], capture_output=True, text=True, timeout=300)
    text = (r.stdout + r.stderr).strip()
    if r.returncode or not os.path.exists(ppm):
        return text or f"saida {r.returncode}"
    Image.open(ppm).save(png)
    os.remove(ppm)
    print(text)
    return None


def compare(png, ref):
    a, b = Image.open(png).convert("RGB"), Image.open(ref).convert("RGB")
    if a.size != b.size:
        return False, f"tamanho {a.size} e nao {b.size}"
    diff = ImageChops.difference(a, b)
    gray = diff.convert("L").point(lambda v: 255 if v > 8 else 0)
    share = ImageStat.Stat(gray).mean[0] / 255 * 100
    return share < 0.05, f"{share:.3f}% dos pixels diferem em mais de 8/255, media {sum(ImageStat.Stat(diff).mean) / 3:.3f}"


p = argparse.ArgumentParser()
p.add_argument("dfc", nargs="?"); p.add_argument("--toml"); p.add_argument("--out"); p.add_argument("--set", action="append", default=[])
p.add_argument("--todas", action="store_true"); p.add_argument("--aceitar", action="store_true")
a = p.parse_args()
if bool(a.dfc) == a.todas:
    p.error("de uma captura ou --todas")
tool = build()
if a.dfc:
    base = os.path.splitext(os.path.abspath(a.dfc))[0]
    why = replay(tool, a.dfc, a.toml or base + ".toml", a.set, os.path.abspath(a.out or base + ".pc.png"))
    sys.exit(why)
bad = 0
for dfc in sorted(glob.glob(os.path.join(CAP, "*.dfc"))):
    base = os.path.splitext(dfc)[0]
    png, ref, name = base + ".pc.png", base + ".ref.png", os.path.basename(base)
    why = replay(tool, dfc, base + ".toml", a.set, png)
    if why:
        ok, why = False, why
    elif a.aceitar:
        os.replace(png, ref); ok, why = True, "referencia gravada"
    elif os.path.exists(ref):
        ok, why = compare(png, ref)
    else:
        ok, why = False, "sem referencia; olhe a imagem e use --aceitar"
    if ok:
        old = base + ".antigo.png"
        why2 = replay(tool, dfc, base + ".toml", a.set + ["vulkan_dynamic_rendering=false"], old)
        same, text = (False, why2) if why2 else compare(old, ref)
        if os.path.exists(old):
            os.remove(old)
        ok, why = same, f"{why}; sem dynamic rendering: {text}"
    bad += not ok
    print(f"{name}: {'igual' if ok else 'MUDOU'} ({why})")
sys.exit(1 if bad else 0)
