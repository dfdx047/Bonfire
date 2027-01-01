#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

# Aplica os patches do Bonfire ao SDK (external/rexglue-sdk) e ao SDL3 dele, preparados por tools/setup-sdk.sh.
#
# patches/sdk/0000-*.patch  = diferenca completa entre o commit fixado em tools/versions.env e o SDK da v0.6.2.
# patches/sdk/NNNN-*.patch  = um patch por correcao posterior, na ordem dos numeros.
# patches/sdl3/NNNN-*.patch = o mesmo, para thirdparty/sdl3.
# A serie antiga (patches/NNNN-*.patch, na raiz da pasta) fica so como historico e credito de origem: ela nao
# recompoe a arvore (0186, 0197, 0198, 0208, 0209 e 0216 nao aplicam em ordem sobre o commit fixado).
#
# Pode ser executado de novo quando houver patches novos: os ja aplicados sao saltados (.bonfire-patches).
# Regra: nunca alterar um patch ja publicado; uma correcao entra sempre num patch novo.
# tools/verify-sdk-patches.sh confere que a serie recompoe a arvore local.
#
# Uso (a partir da raiz do repositorio): bash tools/apply-sdk-patches.sh [pasta do SDK]
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK="${1:-$ROOT/external/rexglue-sdk}"

apply_series() {  # <pasta dos patches> <arvore>
  local dir="$1" tree="$2" stamp="$2/.bonfire-patches" patch name
  [ -d "$tree" ] || { echo "ERRO: arvore ausente: $tree. Rode primeiro: bash tools/setup-sdk.sh" >&2; exit 1; }
  touch "$stamp"
  for patch in "$dir"/[0-9][0-9][0-9][0-9]-*.patch; do
    [ -f "$patch" ] || continue
    name="$(basename "$patch")"
    if grep -qxF "$name" "$stamp"; then
      echo "ja aplicado: $name"
      continue
    fi
    # git apply e atomico: ou entra inteiro, ou nao muda nada.
    if ! (cd "$tree" && GIT_CEILING_DIRECTORIES="$(dirname "$tree")" git apply --whitespace=nowarn "$patch"); then
      echo "ERRO: $name nao aplica em $tree." >&2
      exit 1
    fi
    echo "$name" >> "$stamp"
    echo "aplicado:    $name"
  done
}

apply_series "$ROOT/patches/sdk" "$SDK"
if [ -f "$SDK/thirdparty/sdl3/CMakeLists.txt" ]; then
  apply_series "$ROOT/patches/sdl3" "$SDK/thirdparty/sdl3"
else
  echo "ERRO: thirdparty/sdl3 ausente. Rode primeiro: bash tools/setup-sdk.sh" >&2
  exit 1
fi
echo "Patches aplicados. Proximo passo: bash tools/codegen.sh (so na primeira vez ou com o default.xex novo)."
