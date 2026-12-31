#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

# Build libds1pc -> APK -> instala no RG Cube -> abre jogo -> LOAD GAME slot 1 -> screenshot + log
# Uso: pc/tools/rgcube_iter.sh [nome_screenshot] [--no-build]
set -e
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DEV="adb -s ${DEVICE:-RGCUBE13528869}"
SHOT=${1:-rgcube_iter}
LOG=/sdcard/Android/data/com.dfdx047.bonfire/files/logs/ds1_pc_last.log
cd "$ROOT"
if [ "$2" != "--no-build" ]; then
  # libds1pc.so e libdxvk_android.so sao compiladas e empacotadas pela flag do Gradle (sem app/src/main/jniLibs)
  ./gradlew :app:assembleDebug -Pds.buildDs1Pc=true -Pds.buildDs2=true --quiet
  mkdir -p APK/teste
  cp app/build/outputs/apk/debug/app-debug.apk APK/teste/DarkSoulsAndroid-PC-test.apk
  $DEV install -r APK/teste/DarkSoulsAndroid-PC-test.apk
fi
$DEV shell input keyevent KEYCODE_WAKEUP || true
$DEV shell am force-stop com.dfdx047.bonfire
sleep 1
$DEV shell am start -n com.dfdx047.bonfire/com.dfdx047.bonfire.game.PcGameActivity >/dev/null
# Espera Title (tex=412)
for t in $(seq 1 40); do
  $DEV shell "tail -n 3 $LOG" 2>/dev/null | grep -q "tex=412" && break; sleep 1
done
sleep 3
$DEV shell input swipe 390 48 390 48 150   # START
# Espera Main Menu (draws ~690)
for t in $(seq 1 25); do
  $DEV shell "tail -n 2 $LOG" 2>/dev/null | grep -qE "draws=(69|71)[0-9]" && break
  sleep 1
done
sleep 1
$DEV shell input swipe 660 600 660 600 180  # A -> LOAD GAME
sleep 2
$DEV shell input swipe 660 600 660 600 180  # A -> slot 1
# Espera mundo (tex >= 690)
for t in $(seq 1 40); do
  $DEV shell "tail -n 3 $LOG" 2>/dev/null | grep -qE "tex=(69[0-9]|7[0-9][0-9])" && break; sleep 1
done
sleep 8
mkdir -p logs
$DEV exec-out screencap -p > "logs/${SHOT}.png"
$DEV shell "cat $LOG" > "logs/${SHOT}.log" || true
echo "Screenshot: logs/${SHOT}.png  Log: logs/${SHOT}.log"
