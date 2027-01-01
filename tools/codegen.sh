#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

# Gera o C++ recompilado para Dark Souls 1 (ds1), Dark Souls II (ds2) ou ambos (all).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
source "$ROOT/tools/versions.env"

TARGET="${1:-ds1}"
REXGLUE="${REXGLUE_BIN:-}"
if [[ -z "$REXGLUE" ]]; then
  for cand in \
    "$ROOT/external/rexglue-sdk/out/linux-amd64/rexglue" \
    "$ROOT/../ProjectSwordMan/external/rexglue-sdk/out/linux-amd64/rexglue" \
    "$ROOT/external/build-host/src/rexglue/rexglue" \
    "$ROOT/../rexglue-sdk/out/install/linux-amd64/bin/rexglue" \
    "$(command -v rexglue || true)"; do
    if [[ -n "$cand" && -x "$cand" ]]; then REXGLUE="$cand"; break; fi
  done
fi

if [[ -z "$REXGLUE" ]]; then
  echo "Erro: binario rexglue nao encontrado. Rode tools/setup-sdk.sh e compile o host primeiro." >&2
  exit 1
fi

run_one() {
  local id="$1" xex="$2" sha="$3" manifest="$4"
  if [[ ! -f "$ROOT/$xex" ]]; then
    echo "Erro: $xex nao encontrado." >&2
    exit 1
  fi
  local got
  got="$(sha1sum "$ROOT/$xex" | awk '{print $1}')"
  if [[ "$got" != "$sha" ]]; then
    echo "Erro: SHA-1 de $xex ($got) difere do fixado em versions.env ($sha)." >&2
    exit 1
  fi
  echo "=== Codegen $id ($REXGLUE) ==="
  (cd "$ROOT" && "$REXGLUE" codegen "$manifest" --scan_data_function_pointers --force)
}

case "$TARGET" in
  ds1) run_one ds1 "$DS1_XEX_PATH" "$DS1_XEX_SHA1" ds1_manifest.toml ;;
  ds2) run_one ds2 "$DS2_XEX_PATH" "$DS2_XEX_SHA1" ds2_manifest.toml ;;
  all)
    run_one ds1 "$DS1_XEX_PATH" "$DS1_XEX_SHA1" ds1_manifest.toml
    run_one ds2 "$DS2_XEX_PATH" "$DS2_XEX_SHA1" ds2_manifest.toml
    ;;
  *)
    echo "Uso: $0 [ds1|ds2|all]" >&2
    exit 1
    ;;
esac
