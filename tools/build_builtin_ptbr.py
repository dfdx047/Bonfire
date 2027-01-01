#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

"""Gera os arquivos de tradução PT-BR embutida para Dark Souls 1 (Xbox 360 e PC PTDE).

Base: tradução + dublagem PT-BR testada em build/lab/ptbr_ds1/
  - DS1 Xbox 360: extrai /msg/ENGLISH/{menu,item}.msgbnd.dcx do dvdbnd1.{bhd5,bdt} PT-BR
    para app/src/main/assets/ptbr/ds1/msg/ENGLISH/
  - DS1 PC PTDE: lê /msg/ENGLISH/{menu,item}.msgbnd.dcx originais de pc_source/,
    aplica todas as strings traduzidas da base PT-BR (casando por fid do FMG e string ID),
    preservando as strings exclusivas de configuração de PC, e reconstrói FMG/BND3/DCX
    em little-endian para app/src/main/assets/ptbr/ds1_pc/msg/ENGLISH/
"""

import os
import struct
import subprocess
import sys
import zlib

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.join(REPO, "pc", "tools"))
import ds1_bdt_extract as pc  # noqa: E402

PTBR_X360_DIR = os.path.join(
    REPO,
    "build",
    "lab",
    "ptbr_ds1",
    "Dark Souls Prepare To Die - X360 Tradução + Dublagem v1.3 [CentralDeTraducoes.net.br]",
    "Tradução e Dublagem Dark Souls Prepare To Die - X360 [CentralDeTraducoes.net.br]",
)
PC_GAME_DIR = os.path.join(REPO, "pc_source")
OUT_DS1 = os.path.join(REPO, "app", "src", "main", "assets", "ptbr", "ds1", "msg", "ENGLISH")
OUT_DS1_PC = os.path.join(REPO, "app", "src", "main", "assets", "ptbr", "ds1_pc", "msg", "ENGLISH")
OUT_DS1_PC_ROOT = os.path.join(REPO, "app", "src", "main", "assets", "ptbr", "ds1_pc")

MSG_FILES = ("menu.msgbnd.dcx", "item.msgbnd.dcx")


def parse_x360_bhd5(path):
    with open(path, "rb") as f:
        d = f.read()
    magic, endian_byte = d[:4], d[4]
    if magic != b"BHD5" or endian_byte != 0x00:
        raise ValueError(f"{path}: esperado BHD5 big-endian (0x00), obtido {magic!r} 0x{endian_byte:02X}")
    size, buckets, boff = struct.unpack_from(">III", d, 12)
    if size != len(d):
        raise ValueError(f"{path}: tamanho {size} != {len(d)}")
    entries = {}
    for b in range(buckets):
        cnt, eoff = struct.unpack_from(">ii", d, boff + b * 8)
        for i in range(cnt):
            h, sz, off = struct.unpack_from(">IIQ", d, eoff + i * 16)
            entries[h] = (sz, off)
    return entries


def parse_fmg(fmg_bytes):
    """Lê um FMG (little ou big-endian) -> (big_endian, groups, strings_map)."""
    if len(fmg_bytes) < 0x1C:
        raise ValueError("FMG curto")
    be = fmg_bytes[0x09] != 0
    bo = ">" if be else "<"
    groups_cnt, str_cnt, str_off = struct.unpack_from(bo + "iii", fmg_bytes, 0x0C)
    groups = []
    strings = {}
    for g in range(groups_cnt):
        idx, first, last = struct.unpack_from(bo + "iii", fmg_bytes, 0x1C + g * 12)
        groups.append((idx, first, last))
        for k in range(last - first + 1):
            sid = first + k
            so = struct.unpack_from(bo + "i", fmg_bytes, str_off + (idx + k) * 4)[0]
            if so == 0:
                strings[sid] = None
            else:
                e = so
                while fmg_bytes[e : e + 2] != b"\x00\x00":
                    e += 2
                strings[sid] = fmg_bytes[so:e].decode("utf-16-be" if be else "utf-16-le")
    return be, groups, strings


def rebuild_fmg_le(groups, strings):
    """Reconstrói um FMG little-endian limpo e compacto a partir dos grupos e strings."""
    header_size = 0x1C
    group_table_size = len(groups) * 12
    str_count = sum(last - first + 1 for _idx, first, last in groups)
    str_off = header_size + group_table_size
    data_start = str_off + str_count * 4
    # Alinha início dos dados de texto a 4 bytes
    pad0 = (-data_start) % 4
    data_buf = bytearray(b"\x00" * pad0)
    offsets = []

    # Reutiliza offsets de strings idênticas para manter o arquivo compacto (como o original da FromSoft)
    pool = {}
    cur_idx = 0
    rebuilt_groups = []
    for _old_idx, first, last in groups:
        rebuilt_groups.append((cur_idx, first, last))
        for sid in range(first, last + 1):
            txt = strings.get(sid)
            if txt is None:
                offsets.append(0)
            else:
                if txt in pool:
                    offsets.append(pool[txt])
                else:
                    off = data_start + len(data_buf)
                    encoded = txt.encode("utf-16-le") + b"\x00\x00"
                    data_buf += encoded
                    data_buf += b"\x00" * ((-len(data_buf)) % 4)
                    pool[txt] = off
                    offsets.append(off)
            cur_idx += 1

    total_size = data_start + len(data_buf)
    out = bytearray(data_start)
    out[0:4] = b"\x00\x00\x01\x00"
    struct.pack_into("<I", out, 0x04, total_size)
    out[0x08] = 0x01
    out[0x09] = 0x00  # little-endian
    struct.pack_into("<iii", out, 0x0C, len(rebuilt_groups), str_count, str_off)
    for g, (idx, first, last) in enumerate(rebuilt_groups):
        struct.pack_into("<iii", out, 0x1C + g * 12, idx, first, last)
    for i, off in enumerate(offsets):
        struct.pack_into("<i", out, str_off + i * 4, off)
    out.extend(data_buf)
    assert len(out) == total_size
    return bytes(out)


def parse_bnd3_any(raw):
    if raw[:4] != b"BND3":
        raise ValueError("Não é BND3")
    fmt = raw[0x0C]
    be = raw[0x0D] != 0
    bo = ">" if be else "<"
    esize = 24 if (fmt & 0x20) else 20
    count, _ = struct.unpack_from(bo + "iI", raw, 0x10)
    by_fid = {}
    for i in range(count):
        at = 0x20 + i * esize
        _fl, size, off, fid, name_off = struct.unpack_from(bo + "IIIiI", raw, at)
        name = raw[name_off : raw.index(b"\0", name_off)].decode("shift_jis", "replace")
        by_fid[fid] = (name, raw[off : off + size])
    return by_fid


def build_ds1_xbox():
    bhd_path = os.path.join(PTBR_X360_DIR, "dvdbnd1.bhd5")
    bdt_path = os.path.join(PTBR_X360_DIR, "dvdbnd1.bdt")
    entries = parse_x360_bhd5(bhd_path)
    os.makedirs(OUT_DS1, exist_ok=True)
    with open(bdt_path, "rb") as bdt:
        for fname in MSG_FILES:
            gpath = f"/msg/ENGLISH/{fname}"
            h = pc.path_hash(gpath)
            if h not in entries:
                raise KeyError(f"{gpath} não encontrado em {bhd_path}")
            sz, off = entries[h]
            bdt.seek(off)
            blob = bdt.read(sz)
            raw = pc.dcx_decompress(blob)
            if raw[:4] != b"BND3" or raw[0x0D] == 0:
                raise ValueError(f"{gpath} Xbox inesperado (magic={raw[:4]!r}, be={raw[0x0D]})")
            out_path = os.path.join(OUT_DS1, fname)
            with open(out_path, "wb") as out:
                out.write(blob)
            print(f"[ds1 xbox] gravado {out_path} ({len(blob)} bytes)")


def build_ds1_pc():
    bhd_path = os.path.join(PTBR_X360_DIR, "dvdbnd1.bhd5")
    bdt_path = os.path.join(PTBR_X360_DIR, "dvdbnd1.bdt")
    x_entries = parse_x360_bhd5(bhd_path)
    os.makedirs(OUT_DS1_PC, exist_ok=True)

    with open(bdt_path, "rb") as xbdt:
        for fname in MSG_FILES:
            gpath = f"/msg/ENGLISH/{fname}"
            sz, off = x_entries[pc.path_hash(gpath)]
            xbdt.seek(off)
            x_raw = pc.dcx_decompress(xbdt.read(sz))
            x_by_fid = parse_bnd3_any(x_raw)

            _, _, _, _, pc_blob = pc.read_game_file(PC_GAME_DIR, gpath)
            pc_raw = pc.dcx_decompress(pc_blob)
            pc_bnd = pc.Bnd3(pc_raw)

            replaced_total = 0
            kept_pc_only = 0
            for entry in pc_bnd.files:
                fid = entry["id"]
                _be, groups, pc_strs = parse_fmg(entry["data"])
                if fid in x_by_fid:
                    _xname, xfmg = x_by_fid[fid]
                    _xbe, _xgroups, x_strs = parse_fmg(xfmg)
                    for sid, val in list(pc_strs.items()):
                        if sid in x_strs and x_strs[sid] is not None:
                            # Corrige '?' de copyright (130003) na tradução Xbox se o original tiver ©
                            new_val = x_strs[sid]
                            if val is not None and new_val.startswith("?2011") and "©" in val:
                                new_val = new_val.replace("?2011", "©2011")
                            if new_val != val:
                                replaced_total += 1
                            pc_strs[sid] = new_val
                        elif val is not None:
                            kept_pc_only += 1
                entry["data"] = rebuild_fmg_le(groups, pc_strs)

            rebuilt_raw = pc_bnd.build()
            rebuilt_dcx = pc.dcx_compress(rebuilt_raw)

            # Ida-e-volta de validação
            chk_bnd = pc.Bnd3(pc.dcx_decompress(rebuilt_dcx))
            assert len(chk_bnd.files) == len(pc_bnd.files)
            for e_orig, e_chk in zip(pc_bnd.files, chk_bnd.files):
                assert e_orig["id"] == e_chk["id"]
                _, _, s_orig = parse_fmg(e_orig["data"])
                _, _, s_chk = parse_fmg(e_chk["data"])
                assert s_orig == s_chk

            out_path = os.path.join(OUT_DS1_PC, fname)
            with open(out_path, "wb") as out:
                out.write(rebuilt_dcx)
            print(
                f"[ds1_pc] gravado {out_path} ({len(rebuilt_dcx)} bytes, "
                f"traduzidas={replaced_total}, mantidas_pc={kept_pc_only})"
            )


def verify():
    # Confere Xbox DS1
    for fname in MSG_FILES:
        p = os.path.join(OUT_DS1, fname)
        raw = pc.dcx_decompress(open(p, "rb").read())
        by_fid = parse_bnd3_any(raw)
        all_strs = {}
        for _n, fdata in by_fid.values():
            all_strs.update(parse_fmg(fdata)[2])
        if fname.startswith("menu"):
            assert all_strs[130001] == "NOVO JOGO", all_strs.get(130001)
            assert all_strs[130002] == "CARREGAR JOGO", all_strs.get(130002)
        else:
            item_names = parse_fmg(by_fid[10][1])[2]
            assert item_names[200] == "Frasco de Estus", item_names.get(200)
    print("[verify] DS1 Xbox PT-BR OK")

    # Confere PC DS1 via ds1_bdt_extract.py verify-overlay
    res = subprocess.run(
        [sys.executable, os.path.join(REPO, "pc", "tools", "ds1_bdt_extract.py"),
         "--game-dir", PC_GAME_DIR, "verify-overlay", OUT_DS1_PC_ROOT, "--id", "130001"],
        capture_output=True, text=True, check=True,
    )
    print(res.stdout.strip())
    assert "NOVO JOGO" in res.stdout, res.stdout
    print("[verify] DS1 PC PT-BR OK")


if __name__ == "__main__":
    build_ds1_xbox()
    build_ds1_pc()
    verify()
