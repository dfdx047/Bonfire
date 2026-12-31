#!/usr/bin/env python3
"""X10: receita para compilar os pipelines antes de o jogo precisar deles, sem distribuir codigo do jogo.

Uso: python3 tools/shader_seed/build.py <ds1|ds2> <pasta do jogo> <saida.bin> <pasta com .xsh e .vk.xpso dos aparelhos>...

O jogo usa os shaders que estao no disco do usuario. Nos vertex shaders o D3D ainda preenche o formato dos vertices. A receita
diz, para cada shader visto nos aparelhos, em que arquivo e posicao ele esta e quais palavras o D3D preencheu; o aparelho monta
o shader a partir dos arquivos do usuario e confere o hash. Os pipelines sao so estados de desenho e hashes.

Um shader que nao esta no disco, ou em que o D3D mudou mais de 1/4 das palavras, fica de fora: a receita nunca carrega o codigo.

Os pipelines que o jogo usou em aparelhos com o driver da Arm (arquivo ".fbo.9_*") vem primeiro, e a receita diz quantos sao. So
esses sao adiantados em Mali: o compilador da Arm caiu num estado que so existe em Adreno e que o jogo nunca pede ali.

Formato (little-endian): "BSD2"; u32 fontes, shaders, pipelines, tamanho do registro de pipeline, versao da lista, pipelines da Arm;
  fonte: u16 tamanho + texto ("shader/x.bnd#3", entrada 3 do BND4, "shader/x.fxo", ou "dvdbnd1:HASH", entrada do arquivo .bhd5/.bdt);
  shader: u64 hash, u16 fonte, u8 tipo, u8 0, u32 posicao, u16 palavras, u16 remendos, e por remendo u16 indice + u32 valor;
  pipelines: os registros do .vk.xpso.
"""
import collections, glob, os, struct, sys, zlib

MAX_PATCH = 0.25
RECORD = 102


def inflate(d):
    if d[:4] != b"DCX\0":
        return d
    i = d.find(b"DCA\0")
    return zlib.decompressobj().decompress(d[i + struct.unpack_from(">I", d, i + 4)[0]:])


def sources(game, root):
    if game == "ds2":
        for f in sorted(glob.glob(os.path.join(root, "shader/**/*"), recursive=True)):
            if not os.path.isfile(f):
                continue
            name, d = os.path.relpath(f, root), open(f, "rb").read()
            if d[:4] != b"BND4":
                yield name, d
                continue
            for i in range(struct.unpack_from(">I", d, 12)[0]):
                _, _, _, size, _, full, pos, _, _ = struct.unpack_from(">9I", d, 0x40 + 0x24 * i)
                x = zlib.decompress(d[pos:pos + size]) if size != full else d[pos:pos + size]
                assert len(x) == full, (name, i)
                yield f"{name}#{i}", x
        return
    h = open(os.path.join(root, "dvdbnd1.bhd5"), "rb").read()
    with open(os.path.join(root, "dvdbnd1.bdt"), "rb") as bdt:
        count, at = struct.unpack_from(">II", h, 0x10)
        for i in range(count):
            n, o = struct.unpack_from(">II", h, at + 8 * i)
            for k in range(n):
                name, size, pos = struct.unpack_from(">IIQ", h, o + 16 * k)
                bdt.seek(pos)
                yield f"dvdbnd1:{name:08X}", inflate(bdt.read(size))


def read_shaders(path):
    b = open(path, "rb").read()
    at = 8
    while at + 12 <= len(b):
        h, c = struct.unpack_from("<QI", b, at)
        n = (c & 0x7FFFFFFF) * 4
        yield h, c >> 31, b[at + 12:at + 12 + n]
        at += 12 + n


def locate(code, archives):
    """O lugar em que o shader difere em menos palavras: (fonte, posicao, remendos)."""
    for i, (_, d) in enumerate(archives):
        p = d.find(code)
        if p >= 0:
            return i, p, []
    # Um trecho sem remendos: as instrucoes de ALU nao mudam.
    best = None
    for size in (48, 24):
        for start in range(0, max(1, len(code) - size), 12):
            piece = code[start:start + size]
            if len(set(piece)) < 8:
                continue
            for i, (_, d) in enumerate(archives):
                p = d.find(piece)
                while p >= 0:
                    a = p - start
                    if a >= 0 and a + len(code) <= len(d):
                        patch = [(w // 4, code[w:w + 4]) for w in range(0, len(code), 4) if d[a + w:a + w + 4] != code[w:w + 4]]
                        if best is None or len(patch) < len(best[2]):
                            best = i, a, patch
                    p = d.find(piece, p + 1)
            if best and len(best[2]) <= 0.1 * len(code) / 4:
                return best
        if best:
            return best
    return best


def main():
    game, root, out, *folders = sys.argv[1:]
    title = {"ds1": "4E4D083A", "ds2": "465307E4"}[game]
    archives = [(n, d) for n, d in sources(game, root) if b"\x10\x2a\x11" in d]
    shaders, pipelines, arm, version = {}, collections.OrderedDict(), set(), None
    for folder in folders:
        for f in sorted(glob.glob(os.path.join(folder, f"*{title}*.xsh"))):
            for h, t, code in read_shaders(f):
                shaders[h] = (t, code)
        for f in sorted(glob.glob(os.path.join(folder, f"*{title}*.vk.xpso"))):
            b = open(f, "rb").read()
            version = version or b[8:12]
            assert b[8:12] == version, f"{f}: lista de outra versao do renderizador"
            for at in range(12, len(b) - RECORD + 1, RECORD):
                pipelines[b[at:at + RECORD]] = None
                if ".fbo.9_" in f:
                    arm.add(b[at:at + RECORD])
    found, missing, heavy, used = {}, [], [], {}
    for h, (t, code) in shaders.items():
        r = locate(code, archives)
        if r is None:
            missing.append(h)
        elif len(r[2]) > MAX_PATCH * len(code) / 4:
            heavy.append((h, len(r[2]), len(code) // 4))
        else:
            found[h] = (t, len(code) // 4, *r)
    kept = [p for p in pipelines
            if struct.unpack_from("<Q", p, 8)[0] in found and struct.unpack_from("<Q", p, 24)[0] in (0, *found)]
    kept.sort(key=lambda p: p not in arm)  # estavel: a ordem de uso continua dentro de cada parte
    arm_count = sum(p in arm for p in kept)
    needed = {x for p in kept for x in (struct.unpack_from("<Q", p, 8)[0], struct.unpack_from("<Q", p, 24)[0]) if x}
    found = {h: v for h, v in found.items() if h in needed}
    for _, _, src, _, _ in found.values():
        used.setdefault(src, len(used))
    with open(out, "wb") as f:
        f.write(b"BSD2" + struct.pack("<IIII", len(used), len(found), len(kept), RECORD) + version + struct.pack("<I", arm_count))
        for src in used:
            name = archives[src][0].encode()
            f.write(struct.pack("<H", len(name)) + name)
        for h, (t, words, src, at, patch) in found.items():
            f.write(struct.pack("<QHBBIHH", h, used[src], t, 0, at, words, len(patch)))
            for i, value in patch:
                f.write(struct.pack("<H", i) + value)
        f.write(b"".join(kept))
    words = sum(v[1] for v in found.values())
    patched = sum(len(v[4]) for v in found.values())
    print(f"{out}: {os.path.getsize(out)} bytes, {len(used)} arquivos do jogo, {len(found)} shaders "
          f"({patched} de {words} palavras preenchidas pelo D3D), {len(kept)} de {len(pipelines)} pipelines ({arm_count} da Arm); "
          f"fora: {len(missing)} shaders que nao estao no disco, {len(heavy)} com remendo demais {heavy[:3]}")


if __name__ == "__main__":
    main()
