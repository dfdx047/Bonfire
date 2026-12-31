#!/usr/bin/env python3
"""Traduz enderecos do eboot 1.00 do DS3 para outra versao do mesmo jogo (1.03).

version_map.py BOOT_VELHO BOOT_NOVO [enderecos hex...]   (boot-linked.bin do bb-prepare / bb-recomp --keep-work)

As funcoes (tabela .eh_frame) aparecem na mesma ordem nas duas versoes: as listas sao alinhadas pelo tamanho e pelos bytes, com
os deslocamentos relativos mascarados. Endereco de codigo = mesma posicao dentro da funcao irma. Endereco de dado = para onde
apontam, na versao nova, as mesmas instrucoes que apontavam para ele na velha (por votacao)."""
import struct, sys
from difflib import SequenceMatcher
import numpy as np


class Image:
    def __init__(self, path):
        b = open(path, "rb").read()
        assert b[:8] == b"BBPROBE5"
        h = struct.unpack_from("<12Q", b, 8)
        self.size, ns, nr, ni, mc = h[0], h[2], h[3], h[4], h[11]
        at = 8 + 96 + mc * 56
        bindings = struct.unpack_from("<Q", b, at)[0]
        at += 8 + bindings * 24 + ns * 24 + ni * 128 + nr * 32
        assert at + self.size == len(b), (at, self.size, len(b))
        self.d = np.frombuffer(b, np.uint8, offset=at)
        self.b = b[at:]
        # .eh_frame_hdr do eboot: 01 1b 03 3b, contagem, tabela (inicio, fde) relativa ao proprio cabecalho
        best = None; p = 0
        while (p := self.b.find(b"\x01\x1b\x03\x3b", p)) >= 0:
            n = struct.unpack_from("<I", self.b, p + 8)[0]
            if 1000 < n < 1 << 20 and (best is None or n > best[1]):
                best = (p, n)
            p += 1
        p, n = best
        t = np.frombuffer(self.b, "<i4", n * 2, p + 12).reshape(-1, 2).astype(np.int64) + p
        self.start = t[:, 0]
        fde = t[:, 1]
        self.len = np.array([struct.unpack_from("<I", self.b, f + 12)[0] for f in fde], np.int64)


def align(a, b):
    """Pares (indice velho, indice novo) de funcoes irmas do mesmo tamanho."""
    A, B = a.len.tolist(), b.len.tolist()
    pairs = []
    i = j = 0
    N = 12
    while i < len(A) and j < len(B):
        if A[i] == B[j]:
            pairs.append((i, j)); i += 1; j += 1
            continue
        # procura o proximo trecho de N tamanhos iguais
        W = 600
        sa, sb = A[i:i + W], B[j:j + W]
        found = None
        for blk in SequenceMatcher(None, sa, sb, autojunk=False).get_matching_blocks():
            if blk.size >= N:
                found = blk; break
        if not found:
            i += W // 2; j += W // 2
            continue
        # dentro do buraco, casa pelo tamanho com o SequenceMatcher
        for blk in SequenceMatcher(None, sa[:found.a], sb[:found.b], autojunk=False).get_matching_blocks():
            pairs += [(i + blk.a + k, j + blk.b + k) for k in range(blk.size)]
        i += found.a; j += found.b
    return pairs


class Map:
    def __init__(self, old, new):
        self.a, self.b = old, new
        self.pairs = align(old, new)
        ok = []
        for i, j in self.pairs:
            n = int(old.len[i]); x = old.d[old.start[i]:old.start[i] + n]; y = new.d[new.start[j]:new.start[j] + n]
            if n < 24 or (x == y).mean() > 0.55:
                ok.append((i, j))
        self.good = dict(ok)
        self.refs = None
        end = lambda im: im.b.find(b"\xff\x25", int(im.start[-1] + im.len[-1]))  # primeiro jmp [rip+x] depois da ultima funcao
        self.plt = end(new) - end(old)

    def func(self, rva):
        i = int(np.searchsorted(self.a.start, rva, "right")) - 1
        return i if i >= 0 and rva < self.a.start[i] + self.a.len[i] else None

    def code(self, rva):
        i = self.func(rva)
        if i is None:  # fora da tabela do eboot: atalhos de importacao (.plt, colados no fim do codigo) e os modulos .prx
            for d in (0, self.plt):
                x, y = self.a.b[rva:rva + 16], self.b.b[rva + d:rva + d + 16]
                if (x == y and rva >= 0x4CA0000 and not d) or (d and x[:2] == y[:2] == b"\xff\x25" and x[6:11] == y[6:11]):
                    return rva + d
            return None
        if i not in self.good:
            return None
        return int(self.b.start[self.good[i]] + rva - self.a.start[i])

    def build_refs(self):
        """Para todo byte p de funcao casada: o alvo de um disp32 em p, na velha e na nova."""
        idx = np.array(sorted(self.good.items()), np.int64)
        sa = self.a.start[idx[:, 0]]; sb = self.b.start[idx[:, 1]]; n = self.a.len[idx[:, 0]]
        keep = n >= 8; sa, sb, n = sa[keep], sb[keep], n[keep] - 4
        off = np.arange(n.sum()) - np.repeat(np.cumsum(n) - n, n)
        pa = (np.repeat(sa, n) + off); pb = (np.repeat(sb, n) + off)
        def disp(d, p):
            return (d[p].astype(np.uint32) | d[p + 1].astype(np.uint32) << 8 | d[p + 2].astype(np.uint32) << 16 | d[p + 3].astype(np.uint32) << 24).astype(np.int32).astype(np.int64)
        ta = pa + 4 + disp(self.a.d, pa); tb = pb + 4 + disp(self.b.d, pb)
        m = (ta >= 0x3000000) & (ta < self.a.size) & (tb >= 0x3000000) & (tb < self.b.size)
        o = np.argsort(ta[m], kind="stable")
        self.refs = ta[m][o], tb[m][o], pa[m][o]

    def data(self, rva):
        """(endereco novo, votos, total)"""
        if self.refs is None:
            self.build_refs()
        ta, tb, _ = self.refs
        votes = {}
        for k in (0, 1, 2, 4):  # bytes de imediato depois do disp32
            lo, hi = np.searchsorted(ta, rva - k), np.searchsorted(ta, rva - k, "right")
            for v in tb[lo:hi]:
                votes[int(v) + k] = votes.get(int(v) + k, 0) + 1
        if not votes:
            return None, 0, 0
        v, c = max(votes.items(), key=lambda t: t[1])
        return v, c, sum(votes.values())


if __name__ == "__main__":
    m = Map(Image(sys.argv[1]), Image(sys.argv[2]))
    print(f"funcoes: {len(m.a.start)} / {len(m.b.start)}; casadas {len(m.pairs)}, conferidas {len(m.good)}")
    for s in sys.argv[3:]:
        r = int(s, 16)
        c = m.code(r)
        print(f"{r:#x}", f"codigo -> {c:#x}" if c is not None else "dado -> %s (%d de %d votos)" % ((lambda t: (hex(t[0]) if t[0] else None, t[1], t[2]))(m.data(r))))
