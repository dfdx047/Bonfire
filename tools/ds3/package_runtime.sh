#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Empacota o runtime do DS3 (ds3-recomp sobre Bloodborne-Android, GPL) para o APK do Bonfire, em
# app/build/generated/ds3-jniLibs/arm64-v8a/ (o Gradle chama este script; -Pds.buildDs3=true|false).
#
# O que entra (nada do jogo: o libbbaot.so e os dados ficam no aparelho do usuario):
#   libbbprobe.so    bb-probe, o processo do jogo (executavel: o Android 10+ so deixa um app com targetSdk >= 29
#                    executar arquivos do nativeLibraryDir, por isso o nome lib*.so e extractNativeLibs=true)
#   libbbprepare.so  bb-prepare, monta a imagem do jogo (data/boot-linked.bin) a partir do eboot.bin
#   libbbgpu.so, libbbcpu.so   renderer (shadPS4) e motor AOT
#   libc++_bbrt.so   o libc++_shared.so do NDK r29 com que o runtime foi ligado. O Bonfire usa o NDK r28 e leva o
#                    proprio libc++_shared.so: o do runtime ganha outro nome (tools/ds3/elf_rename_needed.py troca o
#                    NEEDED/SONAME no lugar), entao os dois convivem e DS1/DS1 PC/DS2 continuam com o r28.
#   libbbpresent.so  ponte de quadros (AHardwareBuffer -> ASurfaceControl), app/src/ds3/bbpresent (JNI do Bonfire)
#   libVkLayer_bonfire_mali.so  so se existir (camada Vulkan para Mali, outro trabalho; BONFIRE_MALI_LAYER=<.so> ou
#                    build/lab/ds3/mali/layer/). O Ds3 launcher a usa como BB_VULKAN_DRIVER no Mali.
#
# Variaveis: BB_FULL (arvore do runtime, padrao external/ds3_src/bb-full), NDK (padrao o do app, r28),
#            OUT (padrao app/build/generated/ds3-jniLibs), BONFIRE_MALI_LAYER (off desliga).
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
bb=${BB_FULL:-$root/external/ds3_src/bb-full}/out/bionic
ndk=${NDK:-$HOME/Android/Sdk/ndk/28.2.13676358}
out=${OUT:-$root/app/build/generated/ds3-jniLibs}/arm64-v8a
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export TMPDIR=${TMPDIR:-$root/build/tmp}
mkdir -p "$TMPDIR"
for f in bin/bb-probe bin/bb-prepare bin/ps4-pkg-tool lib/libbbgpu.so lib/libbbcpu.so lib/libc++_shared.so; do
    [ -f "$bb/$f" ] || { echo "runtime do DS3 ausente: $bb/$f (compile external/ds3_src/bb-full: tools/android/build_bionic.sh / build_pkg_tool.sh)" >&2; exit 1; }
done
# O APK da 0.6.2 levou um bb-probe compilado antes do patch 0004 (memoria do jogo em arquivo): fonte mais nova para aqui.
stale=$(find "${bb%/out/bionic}/src" -maxdepth 1 -name '*.c' -newer "$bb/bin/bb-probe" -printf '%f ')
[ -z "$stale" ] || { echo "bb-probe mais velho que a fonte ($stale): refaca com tools/android/build_bionic.sh" >&2; exit 1; }
rm -rf "$out"
mkdir -p "$out"
strip() { "$bin/llvm-strip" --strip-unneeded -o "$out/$2" "$bb/$1"; }
strip bin/bb-probe libbbprobe.so
strip bin/bb-prepare libbbprepare.so
cp "$bb/bin/ps4-pkg-tool" "$out/libpkgtool.so"
strip lib/libbbgpu.so libbbgpu.so
strip lib/libbbcpu.so libbbcpu.so
strip lib/libc++_shared.so libc++_bbrt.so
for f in libbbprobe.so libbbgpu.so libbbcpu.so libc++_bbrt.so; do
    python3 "$root/tools/ds3/elf_rename_needed.py" "$out/$f" libc++_shared.so libc++_bbrt.so >/dev/null
done
# Conferencia: nada do runtime pode pedir o libc++_shared.so (o do Bonfire, r28).
if "$bin/llvm-readelf" -d "$out"/libbb*.so "$out/libc++_bbrt.so" "$out/libpkgtool.so" | grep -q 'libc++_shared.so'; then
    echo "ainda ha NEEDED libc++_shared.so no runtime do DS3" >&2; exit 1
fi
# Ponte de quadros (minSdk 28 no original; as chamadas da API 29 sao resolvidas em tempo de execucao).
"$bin/aarch64-linux-android30-clang" -fuse-ld=lld -std=c11 -O2 \
    -Wall -Wextra -Werror -fPIC -shared -Wl,-soname,libbbpresent.so -Wl,-z,max-page-size=16384 \
    -I"$root/app/src/ds3/bbpresent" "$root/app/src/ds3/bbpresent/bbpresent.c" \
    -landroid -llog -lnativewindow -o "$out/libbbpresent.so"
"$bin/llvm-strip" --strip-unneeded "$out/libbbpresent.so"
# Camada Mali (obrigatoria em Release via BONFIRE_REQUIRE_MALI_LAYER=1; opcional em dev com BONFIRE_MALI_LAYER=off).
mali=${BONFIRE_MALI_LAYER:-$root/build/lab/ds3/mali/layer/libVkLayer_bonfire_mali.so}
if [ "$mali" != off ] && [ -f "$mali" ]; then
    cp "$mali" "$out/libVkLayer_bonfire_mali.so"
    echo "camada Mali incluida: $mali"
elif [ "${BONFIRE_REQUIRE_MALI_LAYER:-0}" = "1" ]; then
    echo "ERRO: camada Mali obrigatoria ausente: $mali" >&2
    exit 1
fi
# Codigo nativo AOT do DS3 (libbbaot.so + libbbaot.json): empacotado direto no APK (obrigatorio em Release).
# Gerado por tools/ds3/build_aot.sh (ARMv8.0-A universal, compativel com todos os SoCs ARM64).
aot_dir=${BONFIRE_DS3_AOT_DIR:-$root/build/lab/ds3/aot100-r1}
assets_out=${ASSETS_OUT:-$root/app/build/generated/ds3-assets}/ds3
rm -rf "$assets_out"
mkdir -p "$assets_out"
if [ "$aot_dir" != off ] && [ -f "$aot_dir/libbbaot.so" ] && [ -f "$aot_dir/libbbaot.json" ]; then
    cp "$aot_dir/libbbaot.so" "$out/libbbaot.so"
    cp "$aot_dir/libbbaot.json" "$assets_out/libbbaot.json"
    if "$bin/llvm-readelf" -d "$out/libbbaot.so" | grep -q 'libc++_shared.so'; then
        echo "ERRO: libbbaot.so tem NEEDED libc++_shared.so" >&2
        exit 1
    fi
    echo "AOT DS3 incluido: $aot_dir/libbbaot.so ($(stat -c%s "$out/libbbaot.so") bytes)"
elif [ "${BONFIRE_REQUIRE_DS3_AOT:-0}" = "1" ]; then
    echo "ERRO: AOT DS3 obrigatorio ausente em $aot_dir (libbbaot.so + libbbaot.json)" >&2
    exit 1
fi
# O mesmo para o eboot.bin da atualizacao 1.03 (tools/ds3/version_map.py e port_aot_data.py fazem as entradas dela).
aot103_dir=${BONFIRE_DS3_AOT103_DIR:-$root/build/lab/ds3/aot103-r1}
if [ "$aot103_dir" != off ] && [ -f "$aot103_dir/libbbaot.so" ] && [ -f "$aot103_dir/libbbaot.json" ]; then
    cp "$aot103_dir/libbbaot.so" "$out/libbbaot103.so"
    cp "$aot103_dir/libbbaot.json" "$assets_out/libbbaot103.json"
    if "$bin/llvm-readelf" -d "$out/libbbaot103.so" | grep -q 'libc++_shared.so'; then
        echo "ERRO: libbbaot103.so tem NEEDED libc++_shared.so" >&2
        exit 1
    fi
    echo "AOT DS3 1.03 incluido: $aot103_dir/libbbaot.so ($(stat -c%s "$out/libbbaot103.so") bytes)"
elif [ "${BONFIRE_REQUIRE_DS3_AOT:-0}" = "1" ]; then
    echo "ERRO: AOT da 1.03 obrigatorio ausente em $aot103_dir" >&2
    exit 1
fi
chmod 755 "$out"/*.so
du -ch "$out"/*.so | tail -n 1
