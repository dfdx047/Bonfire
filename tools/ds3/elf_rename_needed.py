#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Renomeia, no lugar, uma biblioteca na .dynstr de um ELF64 little-endian (DT_NEEDED e DT_SONAME).

O runtime do DS3 (ds3-recomp/Bloodborne-Android) foi ligado ao libc++_shared.so do NDK r29; o Bonfire empacota o
libc++_shared.so do NDK r28. Os dois nao cabem com o mesmo nome no APK. Este script troca o nome
"libc++_shared.so" por um nome mais curto ("libc++_bbrt.so") nas bibliotecas e executaveis do runtime e no proprio
libc++ do r29 (SONAME), sem patchelf: a string nova cabe no lugar da antiga e o resto e preenchido com NUL.

Uso: elf_rename_needed.py <arquivo> <nome-antigo> <nome-novo>
"""
import struct
import sys


def dynstr_range(data):
    if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
        raise SystemExit("nao e um ELF64 little-endian")
    shoff, = struct.unpack_from("<Q", data, 0x28)
    shentsize, shnum, shstrndx = struct.unpack_from("<HHH", data, 0x3A)
    sections = []
    for i in range(shnum):
        name, stype, flags, addr, off, size = struct.unpack_from("<IIQQQQ", data, shoff + i * shentsize)
        sections.append((name, stype, off, size))
    names_off = sections[shstrndx][2]
    for name, stype, off, size in sections:
        end = data.index(b"\0", names_off + name)
        if data[names_off + name:end] == b".dynstr":
            return off, size
    raise SystemExit("sem .dynstr")


def main():
    path, old, new = sys.argv[1], sys.argv[2].encode(), sys.argv[3].encode()
    if len(new) > len(old):
        raise SystemExit("o nome novo precisa caber no lugar do antigo")
    data = bytearray(open(path, "rb").read())
    off, size = dynstr_range(data)
    table = data[off:off + size]
    count = 0
    at = 0
    while True:
        at = table.find(old + b"\0", at)
        if at < 0:
            break
        if at == 0 or table[at - 1] == 0:  # so strings inteiras, nunca sufixos de outra
            table[at:at + len(old)] = new + b"\0" * (len(old) - len(new))
            count += 1
        at += len(old)
    data[off:off + size] = table
    open(path, "wb").write(data)
    print(f"{path}: {count} ocorrencia(s) de {old.decode()} -> {new.decode()}")


if __name__ == "__main__":
    main()
