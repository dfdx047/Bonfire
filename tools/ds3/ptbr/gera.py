#!/usr/bin/env python3
"""Junta as tabelas *.tsv desta pasta em ptbr.bin (zlib), lido por Ds3Translation.kt.

Cada linha das tabelas: 16 digitos hexadecimais (FNV-1a 64 do texto ingles em UTF-16LE), espaco, texto em portugues.
Nenhum texto original do jogo entra no arquivo. Uso: gera.py SAIDA
"""
import glob, os, re, sys, zlib

aqui = os.path.dirname(os.path.abspath(__file__))
linhas = {}
for nome in sorted(glob.glob(os.path.join(aqui, "*.tsv"))):
    for n, linha in enumerate(open(nome, encoding="utf-8"), 1):
        linha = linha.rstrip("\n")
        if not linha:
            continue
        if not re.match(r"[0-9a-f]{16} .", linha):
            sys.exit(f"{nome}:{n}: linha invalida")
        chave, texto = linha[:16], linha[17:]
        if chave in linhas and linhas[chave] != texto:
            print(f"aviso: {os.path.basename(nome)}:{n} troca '{linhas[chave][:50]}' por '{texto[:50]}'", file=sys.stderr)
        linhas[chave] = texto
dados = "".join(f"{k} {v}\n" for k, v in sorted(linhas.items())).encode("utf-8")
with open(sys.argv[1], "wb") as f:
    f.write(zlib.compress(dados, 9))
print(f"{len(linhas)} textos, {len(dados)} -> {os.path.getsize(sys.argv[1])} bytes")
