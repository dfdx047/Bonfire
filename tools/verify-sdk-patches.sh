#!/usr/bin/env bash
# Confere que patches/sdk + patches/sdl3, aplicados sobre o commit fixado, recompoem arquivo a arquivo o SDK local
# (HEAD e arvore de trabalho). Falha (codigo 1) e lista os arquivos se algo divergir.
# Trabalha em build/lab/sdk-verify, que e recriada a cada uso; nao toca em external/rexglue-sdk.
#
# Uso: bash tools/verify-sdk-patches.sh
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=versions.env
source "$ROOT/tools/versions.env"
SDK="$ROOT/external/rexglue-sdk"
W="$ROOT/build/lab/sdk-verify"
rm -rf "$W"
mkdir -p "$(dirname "$W")"
git clone -q --shared --no-checkout "$SDK" "$W"
git -C "$W" -c advice.detachedHead=false checkout -q "$SDK_COMMIT"
SDL_COMMIT="$(git -C "$W" rev-parse "$SDK_COMMIT:thirdparty/sdl3")"
rm -rf "$W/thirdparty/sdl3"
git clone -q --shared --no-checkout "$SDK/thirdparty/sdl3" "$W/thirdparty/sdl3"
git -C "$W/thirdparty/sdl3" -c advice.detachedHead=false checkout -q "$SDL_COMMIT"
bash "$ROOT/tools/apply-sdk-patches.sh" "$W" > /dev/null

fail=0
compare() {  # <nome> <arvore refeita> <arvore local>
  local name="$1" made="$2" local_tree="$3" f bad=0 n=0
  while IFS= read -r -d '' f; do
    case "$f" in .swordman-patches|.bonfire-patches) continue ;; esac
    [ -d "$local_tree/$f" ] && [ ! -L "$local_tree/$f" ] && continue   # submodulo
    n=$((n + 1))
    if ! cmp -s "$made/$f" "$local_tree/$f"; then echo "DIVERGE ($name): $f"; bad=1; fi
  done < <( { git -C "$local_tree" ls-files -z; git -C "$made" ls-files -z --cached --others --exclude-standard; } | sort -zu)
  [ "$bad" = 0 ] && echo "OK ($name): $n arquivos identicos" || fail=1
}
compare sdk "$W" "$SDK"
compare sdl3 "$W/thirdparty/sdl3" "$SDK/thirdparty/sdl3"
rm -rf "$W"
exit "$fail"
