#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

"""Ferramentas para os arquivos dvdbnd*.bdt/.bhd5 do Dark Souls PTDE (PC).

Formato (confirmado em pc_source/dvdbnd0..3.bhd5):
  BHD5: "BHD5", 0xFF (little-endian), 1, tamanho do arquivo, numero de buckets, offset dos buckets
  bucket: {int32 quantidade, int32 offset das entradas}
  entrada (16 bytes): {uint32 hash do caminho, uint32 tamanho, uint64 offset no .bdt}
  hash FromSoftware: caminho em minusculas com '/', h = h*37 + c (32 bits); hash % buckets = bucket.
  No PTDE os textos ficam em /msg/<IDIOMA>/{menu,item}.msgbnd.dcx (DCX "DFLT" = zlib) e o jogo le o
  /msg do dvdbnd3 (alias "dvdbnd3:/msg" no EXE); o dvdbnd1 tem uma copia identica.

Uso:
  ds1_bdt_extract.py hash /msg/ENGLISH/menu.msgbnd.dcx
  ds1_bdt_extract.py extract /msg/ENGLISH/menu.msgbnd.dcx -o out.dcx [--archive 3] [--decompress]
  ds1_bdt_extract.py fmg-dump /msg/ENGLISH/menu.msgbnd.dcx [--grep "NEW GAME"]
  ds1_bdt_extract.py make-ptbr-test [--id 130001] [--text "Começar"] [--out build/lab/ds1pc_ptbr_test] [--raw]
  ds1_bdt_extract.py verify-overlay build/lab/ds1pc_ptbr_test
"""

import argparse
import os
import re
import struct
import sys
import zlib

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
DEFAULT_GAME_DIR = os.path.join(REPO, "pc_source")
DEFAULT_TEST_OUT = os.path.join(REPO, "build", "lab", "ds1pc_ptbr_test")
VIRT_ALIGN = 16


def path_hash(path):
    h = 0
    for c in path.replace("\\", "/").lower():
        h = (h * 37 + ord(c)) & 0xFFFFFFFF
    return h


def game_path(p):
    p = p.replace("\\", "/")
    return p if p.startswith("/") else "/" + p


def find_ci(directory, name):
    exact = os.path.join(directory, name)
    if os.path.isfile(exact):
        return exact
    for n in os.listdir(directory):
        if n.lower() == name.lower():
            return os.path.join(directory, n)
    return None


class Bhd5:
    def __init__(self, path):
        with open(path, "rb") as f:
            self.data = bytearray(f.read())
        d = self.data
        magic, endian = bytes(d[0:4]), d[4]
        size, buckets, bucket_off = struct.unpack_from("<III", d, 12)
        if magic != b"BHD5" or endian != 0xFF or size != len(d):
            raise ValueError("%s: cabecalho BHD5 inesperado" % path)
        self.buckets = buckets
        self.entries = []  # (hash, size, offset, pos_da_entrada)
        for b in range(buckets):
            cnt, off = struct.unpack_from("<ii", d, bucket_off + b * 8)
            for i in range(cnt):
                at = off + i * 16
                h, sz, of = struct.unpack_from("<IIQ", d, at)
                if h % buckets != b:
                    raise ValueError("%s: hash fora do bucket (formato inesperado)" % path)
                self.entries.append((h, sz, of, at))

    def lookup(self, h):
        return [e for e in self.entries if e[0] == h]


def load_archives(game_dir):
    out = []
    for n in range(4):
        bhd = find_ci(game_dir, "dvdbnd%d.bhd5" % n)
        bdt = find_ci(game_dir, "dvdbnd%d.bdt" % n)
        if bhd and bdt:
            out.append((n, Bhd5(bhd), bdt))
    return out


def read_game_file(game_dir, path, archive=None):
    gp = game_path(path)
    h = path_hash(gp)
    hits = []
    for n, bhd, bdt in load_archives(game_dir):
        for e in bhd.lookup(h):
            hits.append((n, e, bdt))
    if not hits:
        raise SystemExit("nao encontrado em nenhum .bhd5: %s (hash 0x%08X)" % (gp, h))
    if archive is not None:
        hits = [x for x in hits if x[0] == archive]
        if not hits:
            raise SystemExit("%s nao existe no dvdbnd%d" % (gp, archive))
    n, e, bdt = hits[-1]  # o de numero maior (o jogo monta /msg a partir do dvdbnd3)
    with open(bdt, "rb") as f:
        f.seek(e[2])
        data = f.read(e[1])
    return gp, h, hits, n, data


# ---------------------------------------------------------------- DCX / BND3 / FMG

def dcx_decompress(d):
    if d[:4] != b"DCX\0":
        return d
    if d[0x28:0x2C] != b"DFLT":
        raise ValueError("DCX com compressao %r nao suportada" % d[0x28:0x2C])
    usize, csize = struct.unpack_from(">II", d, 0x1C)
    raw = zlib.decompress(d[0x4C:0x4C + csize])
    if len(raw) != usize:
        raise ValueError("DCX: tamanho descomprimido %d != %d" % (len(raw), usize))
    return raw


def dcx_compress(raw):
    z = zlib.compress(raw, 9)
    hdr = b"DCX\0" + struct.pack(">IIIII", 0x10000, 0x18, 0x24, 0x24, 0x2C)
    hdr += b"DCS\0" + struct.pack(">II", len(raw), len(z))
    hdr += b"DCP\0DFLT" + struct.pack(">IIIIII", 0x20, 0x09000000, 0, 0, 0, 0x00010100)
    hdr += b"DCA\0" + struct.pack(">I", 8)
    assert len(hdr) == 0x4C
    return hdr + z


class Bnd3:
    def __init__(self, d):
        if d[:4] != b"BND3":
            raise ValueError("nao e BND3")
        self.head = bytes(d[:0x20])
        fmt = d[0x0C]
        if d[0x0D] != 0 or fmt not in (0x74, 0x54):
            raise ValueError("BND3 com formato 0x%02X/big-endian nao suportado" % fmt)
        self.esize = 24 if fmt & 0x20 else 20
        count, self.header_end = struct.unpack_from("<iI", d, 0x10)
        self.table = bytearray(d[0x20:self.header_end])
        self.files = []
        for i in range(count):
            at = 0x20 + i * self.esize
            _fl, size, off, fid, name_off = struct.unpack_from("<IIIiI", d, at)
            name = d[name_off:d.index(b"\0", name_off)].decode("shift_jis", "replace")
            self.files.append({"id": fid, "name": name, "data": bytes(d[off:off + size]), "off": off})

    def build(self):
        out = bytearray(self.head) + self.table
        assert len(out) == self.header_end
        order = sorted(range(len(self.files)), key=lambda i: self.files[i]["off"])
        for i in order:
            pad = (-len(out)) % 16
            out += b"\0" * pad
            f = self.files[i]
            off = len(out)
            out += f["data"]
            rel = i * self.esize
            struct.pack_into("<II", out, 0x20 + rel + 4, len(f["data"]), off)
            if self.esize == 24:
                struct.pack_into("<I", out, 0x20 + rel + 20, len(f["data"]))
        return bytes(out)


def fmg_strings(d):
    groups, strings, str_off = struct.unpack_from("<iii", d, 0x0C)
    for g in range(groups):
        idx, first, last = struct.unpack_from("<iii", d, 0x1C + g * 12)
        for k in range(last - first + 1):
            so = struct.unpack_from("<i", d, str_off + (idx + k) * 4)[0]
            if so == 0:
                yield first + k, None, str_off + (idx + k) * 4
                continue
            e = so
            while d[e:e + 2] != b"\0\0":
                e += 2
            yield first + k, d[so:e].decode("utf-16-le"), str_off + (idx + k) * 4


def fmg_replace(d, sid, text):
    d = bytearray(d)
    for i, s, slot in fmg_strings(d):
        if i == sid:
            off = len(d)
            d += text.encode("utf-16-le") + b"\0\0"
            d += b"\0" * ((-len(d)) % 4)
            struct.pack_into("<i", d, slot, off)
            struct.pack_into("<I", d, 0x04, len(d))
            return bytes(d), s
    return None, None


# ---------------------------------------------------------------- comandos

def cmd_hash(a):
    for p in a.paths:
        gp = game_path(p)
        print("0x%08X  %s" % (path_hash(gp), gp))


def cmd_extract(a):
    gp, h, hits, n, data = read_game_file(a.game_dir, a.path, a.archive)
    for hn, e, _ in hits:
        print("dvdbnd%d: hash=0x%08X tamanho=%d offset=0x%X" % (hn, e[0], e[1], e[2]))
    if a.decompress:
        data = dcx_decompress(data)
    out = a.output or os.path.basename(gp)
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    with open(out, "wb") as f:
        f.write(data)
    print("extraido de dvdbnd%d: %s (%d bytes)" % (n, out, len(data)))


def cmd_fmg_dump(a):
    if os.path.isfile(a.path):
        with open(a.path, "rb") as f:
            data = f.read()
    else:
        data = read_game_file(a.game_dir, a.path, a.archive)[4]
    bnd = Bnd3(dcx_decompress(data))
    rx = re.compile(a.grep, re.I) if a.grep else None
    for f in bnd.files:
        for sid, s, _ in fmg_strings(f["data"]):
            if s is None or (rx and not rx.search(s)):
                continue
            print("%3d %-40s %9d %r" % (f["id"], f["name"].split("\\")[-1], sid, s))


def cmd_make_test(a):
    src = "/msg/%s/menu.msgbnd.dcx" % a.lang
    gp, _h, _hits, n, data = read_game_file(a.game_dir, src, a.archive)
    bnd = Bnd3(dcx_decompress(data))
    changed = 0
    for f in bnd.files:
        new, old = fmg_replace(f["data"], a.id, a.text)
        if new is not None:
            print("%s (id %d): %r -> %r" % (f["name"].split("\\")[-1], a.id, old, a.text))
            f["data"] = new
            changed += 1
    if not changed:
        raise SystemExit("id %d nao existe em %s" % (a.id, src))
    raw = bnd.build()
    # Confere a ida e volta antes de gravar.
    check = Bnd3(raw)
    got = [s for f in check.files for i, s, _ in fmg_strings(f["data"]) if i == a.id]
    assert got and all(s == a.text for s in got), got
    rel = gp.lstrip("/")
    if a.raw:
        rel = rel[:-4]  # sem ".dcx": o runtime embrulha em DCX na carga
        payload = raw
    else:
        payload = dcx_compress(raw)
        assert dcx_decompress(payload) == raw
    out = os.path.join(a.out, rel)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "wb") as f:
        f.write(payload)
    print("base: dvdbnd%d %s; gerado %s (%d bytes, original %d)" % (n, gp, out, len(payload), len(data)))


def cmd_verify_overlay(a):
    """Simula o runtime: corrige o .bhd5 em memoria e le a faixa virtual do .bdt."""
    archives = load_archives(a.game_dir)
    files = []
    for root, _dirs, names in os.walk(a.overlay):
        for nm in names:
            if not nm.startswith("."):
                files.append(os.path.join(root, nm))
    ok = True
    for n, bhd, bdt in archives:
        cursor = -(-os.path.getsize(bdt) // VIRT_ALIGN) * VIRT_ALIGN
        for p in sorted(files):
            rel = os.path.relpath(p, a.overlay).replace(os.sep, "/")
            for cand in (rel, rel + ".dcx"):
                hits = bhd.lookup(path_hash("/" + cand))
                if hits:
                    with open(p, "rb") as f:
                        body = f.read()
                    if cand != rel and body[:4] != b"DCX\0":
                        body = dcx_compress(body)
                    for e in hits:
                        struct.pack_into("<IQ", bhd.data, e[3] + 4, len(body), cursor)
                    # O que o jogo veria: entrada corrigida -> faixa virtual -> conteudo do pacote.
                    h2, sz2, of2 = struct.unpack_from("<IIQ", bhd.data, hits[0][3])
                    good = (sz2 == len(body) and of2 == cursor)
                    raw = dcx_decompress(body)
                    print("dvdbnd%d %s -> 0x%08X %d bytes @0x%X %s" % (n, cand, h2, sz2, of2, "OK" if good else "FALHA"))
                    ok &= good
                    if raw[:4] == b"BND3":
                        for f in Bnd3(raw).files:
                            for sid, s, _ in fmg_strings(f["data"]):
                                if a.id is not None and sid == a.id:
                                    print("   id %d = %r" % (sid, s))
                    cursor = -(-(cursor + len(body)) // VIRT_ALIGN) * VIRT_ALIGN
                    break
    sys.exit(0 if ok else 1)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--game-dir", default=DEFAULT_GAME_DIR, help="pasta com dvdbnd*.bdt/.bhd5 (somente leitura)")
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("hash", help="hash FromSoftware de um caminho")
    p.add_argument("paths", nargs="+")
    p.set_defaults(fn=cmd_hash)

    p = sub.add_parser("extract", help="extrai um arquivo do .bdt pelo caminho")
    p.add_argument("path", help="ex.: /msg/ENGLISH/menu.msgbnd.dcx")
    p.add_argument("-o", "--output")
    p.add_argument("--archive", type=int, help="dvdbnd N (padrao: o de numero maior que tiver o arquivo)")
    p.add_argument("--decompress", action="store_true", help="tira o DCX")
    p.set_defaults(fn=cmd_extract)

    p = sub.add_parser("fmg-dump", help="lista os textos de um .msgbnd(.dcx) (caminho do jogo ou arquivo local)")
    p.add_argument("path")
    p.add_argument("--grep")
    p.add_argument("--archive", type=int)
    p.set_defaults(fn=cmd_fmg_dump)

    p = sub.add_parser("make-ptbr-test", help="gera menu.msgbnd com UMA string trocada para testar a sobreposicao")
    p.add_argument("--lang", default="ENGLISH")
    p.add_argument("--id", type=int, default=130001, help="id do texto (130001 = NEW GAME no menu do titulo)")
    p.add_argument("--text", default="Começar")
    p.add_argument("--out", default=DEFAULT_TEST_OUT)
    p.add_argument("--archive", type=int)
    p.add_argument("--raw", action="store_true", help="grava menu.msgbnd sem DCX (o runtime embrulha)")
    p.set_defaults(fn=cmd_make_test)

    p = sub.add_parser("verify-overlay", help="simula a sobreposicao do runtime sobre uma pasta de pacote")
    p.add_argument("overlay")
    p.add_argument("--id", type=int, default=130001)
    p.set_defaults(fn=cmd_verify_overlay)

    a = ap.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
