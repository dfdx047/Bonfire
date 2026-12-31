#!/usr/bin/env python3
"""Confere que o commit do SDK compila, e nao so a arvore de trabalho (de onde saem os APKs).

Uso: python3 tools/check-sdk-commit.py [commit]     (precisa de um build do app ja feito, pelos comandos de compilacao)

Extrai o commit para build/tmp/sdk_commit e passa pelo clang (-fsyntax-only) cada .cpp alterado desde o commit fixado.
"""
import glob, json, os, re, shlex, shutil, subprocess, sys
from concurrent.futures import ThreadPoolExecutor

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SDK = os.path.join(ROOT, "external/rexglue-sdk")
OUT = os.path.join(ROOT, "build/tmp/sdk_commit")
BASE = "1ed315a"
commit = sys.argv[1] if len(sys.argv) > 1 else "HEAD"

shutil.rmtree(OUT, ignore_errors=True)
os.makedirs(OUT)
tar = subprocess.run(["git", "-C", SDK, "archive", commit, "include", "src"], capture_output=True, check=True).stdout
subprocess.run(["tar", "xf", "-", "-C", OUT], input=tar, check=True)
changed = subprocess.run(["git", "-C", SDK, "diff", "--name-only", BASE, commit, "--", "src"], capture_output=True, text=True,
                         check=True).stdout.split()
db = max(glob.glob(os.path.join(ROOT, "app/.cxx/*/*/arm64-v8a/compile_commands.json")), key=os.path.getmtime)
commands = {e["file"]: e for e in json.load(open(db))}


def check(f):
    e = commands.get(os.path.join(SDK, f))
    if not e:
        return None
    args, skip = [], False
    # O cabecalho pre-compilado foi feito com a arvore de trabalho.
    line = re.sub(r"-Xclang -include-pch -Xclang \S+|-Xclang -include -Xclang \S*cmake_pch\S*|-Winvalid-pch", "", e["command"])
    for a in shlex.split(line):
        if skip or a in ("-o", "-c"):
            skip = a == "-o"
            continue
        args.append(a.replace(SDK + "/include", OUT + "/include").replace(SDK + "/src", OUT + "/src"))
    r = subprocess.run(args + ["-fsyntax-only", "-w"], cwd=e["directory"], capture_output=True, text=True)
    return f, r.returncode, r.stderr


with ThreadPoolExecutor(max(1, (os.cpu_count() or 4) // 3)) as pool:
    results = [r for r in pool.map(check, [f for f in changed if f.endswith((".cpp", ".cc"))]) if r]
bad = [r for r in results if r[1]]
for f, _, err in bad:
    print(f"NAO COMPILA: {f}", *[l[-220:] for l in err.splitlines() if "error:" in l][:4], sep="\n  ")
print(f"{commit}: {len(results) - len(bad)} de {len(results)} arquivos compilam ({os.path.relpath(db, ROOT)})")
shutil.rmtree(OUT, ignore_errors=True)
sys.exit(bool(bad) or not results)
