#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Bonfire: puts DS3 Recomp (com.lazaer.ds3) on the Poco X6 Pro (Mali-G615, Arm driver) with VkLayer_bonfire_mali.
# usage: poco_setup.sh install|setup|layer|run|log|undo   (SERIAL=... to change the phone)
#  install  adb install of the APK (MIUI shows "Instalar via USB": the owner must tap Instalar on the phone)
#  setup    after the app was opened once: game folder pref, storage permissions, AOT library (libbbaot.so/.json)
#  layer    copies the layer into files/bbport/mali/ and writes files/bbport/bionic-local.sh with
#           BB_VULKAN_DRIVER=<layer> (the runtime's direct-driver path; the layer sits above the system loader)
#  run      force-stop + start the app; log: saves files/bbport/logs/android-game.log under build/lab/ds3/mali/run/
#  undo     removes bionic-local.sh and the layer copy (the app, the dump and its data stay)
# Rules (Poco): app files only through run-as + cat >; never sed -i; never adb push onto app files.
set -eu
S=${SERIAL:-192.168.1.212:5555}
P=com.lazaer.ds3
root=$(cd "$(dirname "$0")/../../.." && pwd)
lab=$root/build/lab/ds3
a() { adb -s "$S" "$@"; }
ras() { a shell "run-as $P sh -c '$1'"; }
case ${1:-} in
install) a install "$lab/apk/ds3-recomp-v0.2.apk" ;;
setup)
    ras 'mkdir -p shared_prefs files/bbport/aot'
    a shell "run-as $P sh -c 'cat > shared_prefs/bloodborne.xml'" <<'EOF'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="game_dir">/storage/emulated/0/DS3/CUSA07439</string>
</map>
EOF
    a shell "pm grant $P android.permission.READ_EXTERNAL_STORAGE; pm grant $P android.permission.WRITE_EXTERNAL_STORAGE; appops set $P MANAGE_EXTERNAL_STORAGE allow" || true
    a shell mkdir -p /data/local/tmp/ds3aot
    a push "$lab/aot-pgo/libbbaot.so" "$lab/aot-pgo/libbbaot.json" /data/local/tmp/ds3aot/
    a shell "chmod 644 /data/local/tmp/ds3aot/*"
    ras 'cp /data/local/tmp/ds3aot/libbbaot.so /data/local/tmp/ds3aot/libbbaot.json files/bbport/aot/ && ls -la files/bbport/aot'
    a shell rm -rf /data/local/tmp/ds3aot ;;
layer)
    ras 'mkdir -p files/bbport/mali'
    a shell "run-as $P sh -c 'cat > files/bbport/mali/libVkLayer_bonfire_mali.so'" < "$lab/mali/layer/libVkLayer_bonfire_mali.so"
    ras 'chmod 755 files/bbport/mali/libVkLayer_bonfire_mali.so'
    printf '%s\n' '# Bonfire Mali milestone 1: the renderer loads VkLayer_bonfire_mali as its Vulkan "driver"' \
        'export BB_VULKAN_DRIVER="$base/mali/libVkLayer_bonfire_mali.so"' \
        | a shell "run-as $P sh -c 'cat > files/bbport/bionic-local.sh'"
    ras 'cat files/bbport/bionic-local.sh; ls -la files/bbport/mali' ;;
run)
    a shell "am force-stop $P; input keyevent WAKEUP; am start -n $P/.MainActivity >/dev/null" ;;
log)
    mkdir -p "$lab/mali/run"
    ras 'cat files/bbport/logs/android-game.log' > "$lab/mali/run/${2:-game}.log"
    echo "$lab/mali/run/${2:-game}.log" ;;
undo)
    ras 'rm -f files/bbport/bionic-local.sh; rm -rf files/bbport/mali' ;;
*) sed -n 3,12p "$0"; exit 2 ;;
esac
