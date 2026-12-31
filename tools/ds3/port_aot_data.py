#!/usr/bin/env python3
"""Porta para outra versao do eboot os dados que o bb-recomp usa no DS3 1.00: catalogos de variantes e ganchos, guardas de
despacho, entradas extras e perfil PGO. port_aot_data.py BOOT_100 BOOT_NOVO RECOMP_DS3 SAIDA

RECOMP_DS3: pasta com variants/ e ds3/ (assets/recomp do ds3-recomp v0.2, GPL-3.0). Nada do jogo sai daqui: so enderecos."""
import os, re, struct, subprocess, sys
from version_map import Image, Map

old, new, src, out = Image(sys.argv[1]), Image(sys.argv[2]), sys.argv[3], sys.argv[4]
m = Map(old, new)
os.makedirs(out + "/variants", exist_ok=True)


def code(r):
    v = m.code(r)
    if v is None:
        sys.exit(f"{r:#x}: sem funcao irma na versao nova")
    return v


def aspect(im, site, value, ratio):
    """As duas instrucoes com endereco relativo do catalogo do aspecto (probe.c, DS3_ASPECT_*)."""
    rel = lambda to, end: struct.pack("<i", to - end).hex()
    return "c5fa1015" + rel(value, site + 8) + "c4c17a115654" + "c5f82e15" + rel(ratio, site + 22)


ASPECT, VALUE, RATIO = 0x15ad20d, 0x4c97b40, 0x4087ea0
new_value = (new_end := int(sys.argv[5], 16)) + 15 & ~7  # sobra da ultima pagina do segmento de dados, fora do .bss
assert not new.b[new_value:new_value + 8].strip(b"\0") and new_value >> 14 == (new_end - 1) >> 14
new_ratio = m.data(RATIO)[0]
for name in sorted(os.listdir(src + "/variants")):
    if not name.endswith(".txt"):
        continue
    lines = []
    for line in open(f"{src}/variants/{name}", encoding="utf-8"):
        w = line.split()
        if w and w[0] == "w":
            site, data = int(w[1], 16), w[2]
            at = code(site)
            if site == ASPECT:
                assert data == aspect(old, ASPECT, VALUE, RATIO), "o catalogo mudou: refazer a conta do aspecto"
                data = aspect(new, at, new_value, new_ratio)
            else:
                n = len(data) // 2
                assert old.b[site:site + n] == new.b[at:at + n], f"{site:#x}: codigo diferente na versao nova"
            line = f"w {at:x} {data}\n"
        elif w and w[0] == "hook":
            line = f"hook {code(int(w[1], 16)):x} {' '.join(w[2:])}\n"
        elif w and w[0] == "#":
            continue  # os comentarios citam enderecos da 1.00
        lines.append(line)
    open(f"{out}/variants/{name}", "w").write("# portado da 1.00 por tools/ds3/port_aot_data.py\n" + "".join(lines))

kept = lost = 0
with open(out + "/dispatch_guards.tsv", "w") as f:
    for line in open(src + "/ds3/dispatch_guards.tsv"):
        if line.startswith("#"):
            continue
        site, target, *rest = line.rstrip("\n").split("\t")
        s, t = m.code(int(site, 16)), m.code(int(target, 16))
        if s is None or t is None:
            lost += 1; continue
        kept += 1
        f.write("\t".join([f"{s:x}", f"{t:x}", *rest]) + "\n")
print(f"guardas: {kept} portadas, {lost} sem irma")
with open(out + "/extra_entries.txt", "w") as f:
    for line in open(src + "/ds3/extra_entries.txt"):
        g = re.match(r"\+?0x([0-9a-f]+)", line)
        if g:
            f.write(f"+{code(int(g[1], 16)):#x}\n")
txt = subprocess.run(["llvm-profdata", "merge", "-text", src + "/ds3/profile.profdata", "-o", "-"], capture_output=True, text=True, check=True).stdout
drop = 0; res = []
blocks = re.split(r"\n\n", txt)
for b in blocks:
    # comentarios e o ':ir' podem vir na frente do nome no primeiro bloco
    g = re.search(r"^(bbr_|bbrv\d+_)([0-9a-f]+)$", b, re.M)
    if not g:
        res.append(b); continue
    n = m.code(int(g[2], 16))
    if n is None:
        drop += 1
        continue
    res.append(b[:g.start()] + f"{g[1]}{n:x}" + b[g.end():])
open(out + "/profile.txt", "w").write("\n\n".join(res))
subprocess.run(["llvm-profdata", "merge", out + "/profile.txt", "-o", out + "/profile.profdata"], check=True)
os.remove(out + "/profile.txt")
print(f"perfil: {len(blocks)} funcoes, {drop} sem irma")
print(f"aspecto: valor {new_value:#x}, 16:9 {new_ratio:#x}")
