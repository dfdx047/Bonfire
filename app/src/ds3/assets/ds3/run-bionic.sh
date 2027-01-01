#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

# Bonfire (com.dfdx047.bonfire, GPL-3.0): modified copy of DS3 Recomp v0.2's run-bionic.sh (ds3-recomp, GPL-3.0, over
# Bloodborne-Android, GPL-2.0-or-later). Changes, 2026-12-10: the runtime's programs and libraries are the app's native
# libraries (BB_PROBE_BIN, BB_PREPARE_BIN, BB_LIB_DIR: nativeLibraryDir, where an app targeting API 29+ may execute
# files), and FXD_FILES is the app's files/ds3. Everything else (presets, GPU classes, keys) is the release's.
# Runs inside the app's sandbox (started by MainActivity.java with /system/bin/sh): the game process,
# bb-probe with libbbgpu/libbbcpu (an Android NDK build), from the app's data directory. It uses the
# phone's own Vulkan driver, or an adrenotools-style one (files/drivers/<name>/: the app's bundled driver for
# the GPU, picked automatically, or one the player installed).
# The game files are prepared by bb-prepare, the mods overlay is built by the app (BB_APP0_DIR): no
# Python, no rootfs, no X server. libbbgpu presents through the app (BB_PRESENT_SOCKET).
# Only Android's own tools run here (toybox: sed, tail, cat, cp, mkdir, printf, rm, taskset).
# usage: run-bionic.sh [game|vulkan]   env from the app: BB_SCREEN_W/BB_SCREEN_H (the surface's size),
#        BB_GAME_DIR (the chosen game folder), BB_APP0_DIR (the folder to run from: the game with mods),
#        BB_ANDROID_INPUT=1
set -eu
# Bonfire: milliseconds since the script started, for the "Bonfire timing:" lines (the boot measurement of report 12).
bf_t0=$(date +%s%3N 2>/dev/null) || bf_t0=0
bf_ms() { echo $(( $(date +%s%3N 2>/dev/null || echo "$bf_t0") - bf_t0 )); }
# The app's files directory: FXD_FILES from the app (MainActivity: Context.getFilesDir()), else the folder above this
# script's own (files/bbport/run-bionic.sh), whatever the application ID.
case $0 in */*) rb_dir=${0%/*} ;; *) rb_dir=. ;; esac
files=${FXD_FILES:-$(cd "$rb_dir/.." && pwd)}
unset rb_dir
base="$files/bbport"
bionic="$base/bionic"
# Bonfire: the programs and libraries from the app's native library folder (Ds3Launcher.kt sets these).
bb_probe=${BB_PROBE_BIN:-$bionic/bin/bb-probe}
bb_prepare=${BB_PREPARE_BIN:-$bionic/bin/bb-prepare}
bionic_lib=${BB_LIB_DIR:-$bionic/lib}
export FXD_FILES="$files"
export PATH=/system/bin
export HOME="$files/home/bbport"
export TMPDIR="$files/tmp" XDG_RUNTIME_DIR="$files/tmp"
# DS3 port: $HOME/.local/share first. libbbgpu's static initialiser creates .local/share/shadPS4 (not recursively)
# before main: without it, bb-probe aborts, and the game query below (bb-probe --game-id) failed.
mkdir -p "$HOME" "$HOME/.local/share" "$TMPDIR" "$base/user" "$base/logs" "$base/logs/failed-shaders"

# ---- Settings: bbport.ini (the app's settings screen writes it) turned into BB_* variables ----
export BB_CONFIG="$base/bbport.ini"
[ -f "$BB_CONFIG" ] || cp "$base/bbport.default.ini" "$BB_CONFIG"
# DS3 port (0416b): a carriage return is dropped (a bbport.ini edited on Windows: "ctrl_lod_gen=0\r" must read as 0).
# Bonfire: bbport.ini is read once and setting() looks a key up in the shell itself. The sed | tail | tr pipeline cost
# ~20 ms a call on Android (three programs started) and the script makes about 40 calls; the result is the same: the
# last "key=" line wins and a carriage return is dropped.
bf_cr=$(printf '\r')
bf_ini=
if [ -f "$BB_CONFIG" ]; then
    while IFS= read -r bf_line || [ -n "$bf_line" ]; do bf_ini="$bf_ini${bf_line%"$bf_cr"}
"; done < "$BB_CONFIG"
fi
setting() {
    bf_v=
    bf_ifs=$IFS
    IFS='
'
    set -f
    for bf_l in $bf_ini; do case $bf_l in "$1="*) bf_v=${bf_l#"$1="} ;; esac; done
    set +f
    IFS=$bf_ifs
    print -r -- "$bf_v"
}
# The app's pad state file (PadBridge.java) and text requests (the character name: its touch keyboard).
export BB_ANDROID_INPUT=1
export BB_PAD_FILE="$base/android-pad.state" BB_PAD_QUIET=1
export BB_RUMBLE_FILE="$base/android-rumble.state"
export BB_IME_FILE="$base/ime.request"
# ---- Aspect ratio, output and scene size ----
# aspect_ratio (auto, 4:3, 16:10, 16:9, 21:9, 32:9; auto when missing, 16:9 when unknown) is the display's: the app
# sizes the game's surface to it and passes the surface's pixel size as BB_SCREEN_W/BB_SCREEN_H; auto is that
# surface's own ratio (any, e.g. 20:9; else display_size, else 16:9). output_res (WxH, any even size; native:
# the surface's size, else display_size fitted to the aspect ratio; 1080p when missing) is the size of the final
# frame and the UI; when its ratio is not the aspect ratio's, the height is kept and the width follows it.
# The preset sets the scene size relative to the output, FSR 3.1 upscales it to the output.
# Another ratio than 16:9 is shown by hooks in the game's code (libbbgpu: bbport_display.cpp, from the output's
# ratio in BB_OUTPUT_RES): the camera, the UI's viewport, the HUD's markers and groups; and the scene is
# drawn at the output's ratio by the resolution patch (any size: its immediates are written by the runtime).
upscaler=$(setting upscaler); preset=$(setting preset); output_setting=$(setting output_res)
aspect_setting=$(setting aspect_ratio); display_setting=$(setting display_size)
# Defaults when missing: aspect ratio auto, output 1080p (the height kept, the width follows the aspect ratio below).
[ -n "$aspect_setting" ] || aspect_setting=auto
[ -n "$output_setting" ] || output_setting=1920x1080
# size_ok WxH: size_w, size_h (positive, rounded down to even, at most 16384) or fails.
size_ok() {
    case $1 in *x*) ;; *) return 1 ;; esac
    size_w=${1%%x*}; size_h=${1#*x}
    case $size_w in ''|*[!0-9]*) return 1 ;; esac
    case $size_h in ''|*[!0-9]*) return 1 ;; esac
    [ ${#size_w} -le 5 ] && [ ${#size_h} -le 5 ] || return 1
    size_w=$((10#$size_w / 2 * 2)); size_h=$((10#$size_h / 2 * 2))
    [ "$size_w" -ge 2 ] && [ "$size_h" -ge 2 ] && [ "$size_w" -le 16384 ] && [ "$size_h" -le 16384 ]
}
screen_w=0; screen_h=0; display_w=0; display_h=0
if size_ok "${BB_SCREEN_W:-}x${BB_SCREEN_H:-}"; then screen_w=$size_w; screen_h=$size_h; fi
if size_ok "$display_setting"; then display_w=$size_w; display_h=$size_h; fi
case $aspect_setting in
    4:3) an=4; ad=3 ;; 16:10) an=16; ad=10 ;; 21:9) an=21; ad=9 ;; 32:9) an=32; ad=9 ;;
    auto)
        if [ "$screen_w" != 0 ]; then an=$screen_w; ad=$screen_h
        elif [ "$display_w" != 0 ]; then an=$display_w; ad=$display_h
        else an=16; ad=9; fi ;;
    *) aspect_setting=16:9; an=16; ad=9 ;;
esac
output_w=0
case $output_setting in
    native)
        if [ "$screen_w" != 0 ]; then output_w=$screen_w; output_h=$screen_h
        elif [ "$display_w" != 0 ]; then
            # The display fitted to the aspect ratio (the largest size of that ratio inside it).
            if [ $((display_w * ad)) -ge $((display_h * an)) ]; then
                output_h=$display_h; output_w=$((display_h * an / ad / 2 * 2))
            else
                output_w=$display_w; output_h=$((display_w * ad / an / 2 * 2))
            fi
        fi ;;
    *) if size_ok "$output_setting"; then output_w=$size_w; output_h=$size_h; fi ;;
esac
if [ "$output_w" = 0 ] || [ "$output_h" = 0 ]; then output_w=1280; output_h=720; fi
# Not the aspect ratio's ratio (more than 1% off): the height is kept.
if [ $(( (output_w * ad - output_h * an) * 100 )) -gt $((output_h * an)) ] ||
   [ $(( (output_h * an - output_w * ad) * 100 )) -gt $((output_h * an)) ]; then
    output_w=$(( (output_h * an + ad) / (2 * ad) * 2 ))
fi
output=${output_w}x${output_h}
echo "Display: aspect ratio $aspect_setting ($an:$ad), output $output (surface ${BB_SCREEN_W:-?}x${BB_SCREEN_H:-?}, display $display_setting)"
# FSR 4 (INT8 models) is not offered: on the Adreno 740 it took ~3 min to compile in Turnip, then ran
# at 2.4 FPS with a black scene. off, fsr3 and gsr2 as they are; none means GSR 2 (the default since
# 0.11.0); any other value means FSR 3.1.
case $upscaler in off|gsr2|fsr3) ;; '') upscaler=gsr2 ;; *) upscaler=fsr3 ;; esac
echo "Upscaler setting: $upscaler"
case $preset in 0|1|2|3|4|5) ;; *) preset=3 ;; esac
# The scene size: the output / the preset's scale (1, 1.5, 1.7, 2, 3, Potato 4), each side rounded to even, as
# patches.py (scaled_sizes) does; any size, any ratio.
scale10=10
if [ "$upscaler" != off ]; then
    case $preset in 1) scale10=15 ;; 2) scale10=17 ;; 3) scale10=20 ;; 4) scale10=30 ;; 5) scale10=40 ;; esac
fi
scene_w=$(( (output_w * 10 + scale10) / (2 * scale10) * 2 )); scene_h=$(( (output_h * 10 + scale10) / (2 * scale10) * 2 ))
[ "$scene_w" -ge 2 ] || scene_w=2
[ "$scene_h" -ge 2 ] || scene_h=2
render=${scene_w}x${scene_h}
# A scene of the game's own 1920x1080 (1080p Native, or 1080p without the upscaler) needs no resolution
# patch and no BB_RENDER_RES: the renderer then takes the game's targets as they are (with
# BB_RENDER_RES it tells the scene from the 1920x1080 UI by its size).
if [ "$render" = 1920x1080 ]; then render=; preset=0; fi
# A scene larger than 1080p (pixels) needs the larger graphics heaps (the patch's own 'above 1080p') and
# direct memory (the PC build uses 9152 MB; 5056 is enough up to 1080p): that is most of the phone's RAM.
dmem_mb=5056; big_scene=0
if [ $((scene_w * scene_h)) -gt $((1920 * 1080)) ]; then big_scene=1; dmem_mb=${BB_DMEM_MB_HIGH:-9152}; fi
echo "Scene ${render:-1920x1080} for $output at preset $preset$([ "$big_scene" = 1 ] && echo "; larger than 1080p: $dmem_mb MB direct memory")"
# The game in the chosen folder (bb-probe --game-id: its param.sfo's title id, BB_GAME overrides; src/runtime_game.c):
# bloodborne, ds3 or other. Bloodborne's pre-compiled patches (scene size, heaps, effects, frame rate, cheats) and its
# texture packs are for its executable only: another game runs at its own render size, without them. If the query
# fails, the game is taken for Bloodborne, as before it existed.
game_kind=bloodborne
echo "Bonfire timing: settings read at $(bf_ms) ms"
if [ "${1:-game}" = game ] && [ "${BB_GAME_KIND:-}" = ds3 ]; then
    # Bonfire: the app checked the folder's param.sfo (Ds3Runtime.checkGame: a Dark Souls III title id), so the query
    # (a whole bb-probe start) is not needed.
    game_kind=ds3
elif [ "${1:-game}" = game ] && [ -x "$bb_probe" ]; then
    game_kind=$(LD_LIBRARY_PATH="$bionic_lib" "$bb_probe" --game-id "${BB_GAME_DIR:-$base/game}" 2>/dev/null | tail -n 1) || game_kind=
    case $game_kind in bloodborne|ds3|other) ;; *) echo "Game: the game query failed: taken for Bloodborne"; game_kind=bloodborne ;; esac
fi
echo "Bonfire timing: game kind $game_kind at $(bf_ms) ms"
if [ "$game_kind" != bloodborne ]; then
    render=; preset=0; big_scene=0
    echo "Game: $game_kind: Bloodborne's patches, cheats and scene size are off; the game's own render size"
fi
# DS3 port: the raster size of the 3D scene of a game other than Bloodborne. Such a game keeps its own 1920x1080
# targets; libbbgpu draws the scene into reduced copies of them (vk_scene_resolution.cpp) and the game's UI and
# final frame stay 1920x1080. scene_res=WxH (even, at most 1920x1080) is that size; missing or native: the
# renderer's output size, as before (1280x720 for output_res=1280x720). The renderer reads BB_SCENE_RES.
unset BB_SCENE_RES
if [ "$game_kind" != bloodborne ]; then
    scene_setting=$(setting scene_res)
    case $scene_setting in
        ''|native) ;;
        *)
            if size_ok "$scene_setting" && [ "$size_w" -le 1920 ] && [ "$size_h" -le 1080 ]; then
                export BB_SCENE_RES=${size_w}x${size_h}
                echo "Scene: raster $BB_SCENE_RES (scene_res); the game's targets and UI stay 1920x1080"
            else
                echo "Scene: scene_res=$scene_setting is not WxH within 1920x1080: the output's size"
            fi ;;
    esac
fi
# DS3 port: compute shaders' texel loads of the scene read its reduced copies directly, converting their coordinates
# (BB_SCENE_PROXY_FETCH=1), instead of after a resolve of each copy to 1920x1080. For a game other than Bloodborne.
# scene_proxy_fetch=0 in bbport.ini: the resolves, as before, with the same shaders (2: no shader cache rebuild
# between the two); scene_proxy_fetch=off: shaders without the conversion either (the cache is rebuilt once).
unset BB_SCENE_PROXY_FETCH
if [ "$game_kind" != bloodborne ]; then
    case $(setting scene_proxy_fetch) in
        off) ;;
        0) export BB_SCENE_PROXY_FETCH=2 ;;
        *) export BB_SCENE_PROXY_FETCH=1 ;;
    esac
fi
# DS3 port (0279): no texture packs (Bloodborne's): the game's own graphics heaps.
large_heaps=0
export BB_FULLSCREEN=1 BB_UPSCALER=$upscaler BB_UPSCALE_PRESET=$preset
# FSR 3.1 frame generation (frame_generation=1): a frame between each two, with FSR 3.1 only.
[ "$(setting frame_generation)" = 1 ] && [ "$upscaler" = fsr3 ] && export BB_FRAME_GEN=1
# Lossless Scaling frame generation (DS3 port 0281; CTRL -> Frame generation, lsfg_multiplier 2-4): libbbgpu loads
# libbloodframe.so (Bloodframe: lsfg-vk by way of GameNative's Android fork, MIT) only while it is on, and it reads its
# shaders from the player's own Lossless.dll, which the app copies to bbport/Lossless.dll. Generated frames look right
# only when each is shown for one refresh: the app sets the display to FPS limit x multiplier (pickRefreshRate). It is
# LIVE: the CTRL menu rewrites bbport/lsfg.state (BB_LSFG_STATE_FILE) and libbbgpu follows it; here is its start, from
# bbport.ini. No MAKO-FG model (0279).
lsfg_requested=$(setting lsfg_multiplier)
case $lsfg_requested in 2|3|4) ;; *) lsfg_requested=0 ;; esac
lsfg=$lsfg_requested
[ "$lsfg" = 0 ] && lsfg=
unset BB_LSFG_DLL BB_LSFG_MULTIPLIER BB_LSFG_FLOW_SCALE BB_LSFG_PERFORMANCE BB_LSFG_FP16 BB_LSFG_MODEL
lsfg_dll=
[ -f "$base/Lossless.dll" ] && lsfg_dll=$base/Lossless.dll
[ -n "$lsfg_dll" ] && export BB_LSFG_DLL=$lsfg_dll
flow=$(setting lsfg_flow_scale)
case $flow in 0.25|0.[3-9]|0.[3-9]0|0.[3-9]5|1.00|1.0|1) ;; *) flow=0.75 ;; esac
performance=1; [ "$(setting lsfg_performance)" = 0 ] && performance=0
fp16=1; [ "$(setting lsfg_fp16)" = 0 ] && fp16=0
export BB_LSFG_STATE_FILE="$base/lsfg.state"
printf 'multiplier=%s\nflow=%s\nperformance=%s\nfp16=%s\nmodel=lsfg\n' "$lsfg_requested" "$flow" "$performance" "$fp16" \
    > "$BB_LSFG_STATE_FILE.tmp" && mv "$BB_LSFG_STATE_FILE.tmp" "$BB_LSFG_STATE_FILE"
if [ -n "$lsfg" ]; then
    if [ -z "$lsfg_dll" ]; then
        echo "Lossless Scaling frame generation: no Lossless.dll ($base/Lossless.dll; CTRL -> Frame generation): off"
        lsfg=
    elif [ ! -f "$bionic_lib/libbloodframe.so" ]; then
        echo "Lossless Scaling frame generation: $bionic_lib/libbloodframe.so is missing: off"
        lsfg=
    else
        unset BB_FRAME_GEN
        echo "Lossless Scaling frame generation (Bloodframe): x$lsfg, flow scale $flow, performance mode $performance, half precision $fp16, $lsfg_dll (live: $BB_LSFG_STATE_FILE)"
    fi
else
    echo "Lossless Scaling frame generation: off at start (CTRL -> Frame generation turns it on while you play)"
fi
# The GPU's check of indirect dispatch counts (vk_indirect_guard.h) is off; BB_INDIRECT_GUARD=1 in
# bionic-local.sh turns it on.
export BB_INDIRECT_GUARD=${BB_INDIRECT_GUARD:-0}
# The two-stage draw pipeline (bb:DrawRec) frees the GPU command thread: 31 -> 34 FPS on the Thor
# with all cores. BB_DRAW_PIPE=0 in bionic-local.sh turns it off.
export BB_DRAW_PIPE=${BB_DRAW_PIPE:-1}
export BB_WINDOW_SIZE=$output
export BB_OUTPUT_RES=$output BB_LIVE_RES=0
if [ -n "$render" ]; then export BB_RENDER_RES=$render; else unset BB_RENDER_RES; fi
# Unified memory v2 (on by default since the Thor long-route tests of 2026-10-19; Debug options -> Unified memory,
# bbport.ini unified_memory=0 or BB_UMA=0 turns it off): the game's buffers (index and vertex buffers;
# BB_UMA_CLASSES) live in dma-buf granules (BB_UMA_GRANULE_KB, 8192 here) the GPU binds through their own buffers,
# instead of the game's copy plus a GPU copy; textures and every other copy stay CPU snapshots
# (docs/ANDROID_UNIFIED_MEMORY_PLAN.md).
# libbbgpu probes the driver (coherence, sparse binding of shared memory...) and falls back to copies by itself,
# with one logged reason (Mali/PanVK always, a failed probe...). Writes by the game are caught by page protection
# (BB_WRITE_TRACKING); BB_UMA_VERIFY=N reports data that changed while the GPU used it. BB_UNIFIED=1 (v1: whole
# allocations through the layer memory module) stays for reference, only from the environment.
# BB_UMA_DMA_GPU=1: DMA fills and copies into shared granules go to the GPU again (default: the CPU, as copy mode).
if [ -z "${BB_UMA:-}" ] && [ "${BB_UNIFIED:-0}" != 1 ] && [ "$(setting unified_memory)" != 0 ]; then BB_UMA=1; fi
if [ "${BB_UMA:-0}" = 1 ]; then
    export BB_UMA=1 BB_GUEST_IN_PLACE=1 BB_LAYER_MEMORY=0 BB_WRITE_TRACKING=1 BB_CHUNK_UPLOADS=0
    # The granule size the Thor tests ran with (the library's own default is 2048 KiB).
    export BB_UMA_GRANULE_KB=${BB_UMA_GRANULE_KB:-8192}
    unset BB_UNIFIED
    for uma_var in BB_UMA_CLASSES BB_UMA_VERIFY BB_UMA_GRANULE_KB BB_UMA_DMA_GPU; do
        eval "uma_val=\${$uma_var:-}"
        [ -z "$uma_val" ] || export "$uma_var"
    done
    echo "Unified memory v2: requested (classes ${BB_UMA_CLASSES:-index,vertex}, granule ${BB_UMA_GRANULE_KB:-2048} KiB, verify ${BB_UMA_VERIFY:-0}; the driver is probed at start, falls back to copies with a logged reason)"
elif [ "${BB_UNIFIED:-0}" = 1 ]; then
    unset BB_UMA
    export BB_UNIFIED=1 BB_GUEST_IN_PLACE=1 BB_LAYER_MEMORY=1 BB_WRITE_TRACKING=1
    echo "Unified memory v1 (BB_UNIFIED=1): requested (the driver is probed at start; falls back to copies with a logged reason)"
else
    unset BB_UMA BB_UNIFIED BB_LAYER_MEMORY BB_WRITE_TRACKING
    export BB_GUEST_IN_PLACE=0
fi
export BB_DMEM_MB=$dmem_mb BB_PREUPLOAD=0 BB_UFFD=0
export BB_COPY_GPU_BUFFERS=1 BB_GPU_WRITE_TWINS=1 BB_GPU_WRITE_TWINS_MAX=65536
# GPU memory is the phone's system RAM, shared with the game's direct memory ($dmem_mb, taken right
# after launch) and Android: the texture collector works to a budget instead of the driver's heap
# (the app was killed for memory once the world loaded). Its start value is what is free now less
# the direct memory and a 1536 MB reserve for Android and the app, 3584..4096 MB (4096 when
# /proc/meminfo cannot be read; the game needs a 12 GB phone, where the formula fell to the old
# 1024 MB floor while the cache holds ~2.6 GB, so it evicted and reloaded all session, issue #52);
# BB_GC_BUDGET_MB in the environment or bionic-local.sh overrides it.
# libbbgpu then follows the free memory and swap while the game runs: it lowers the budget when the
# system runs short, and raises it back (never above this start) when it recovers (BB_GC_ADAPT=0:
# keep it fixed). Idle copies of game memory go after 20 s instead of 60 s.
meminfo_mb() {
    kb=$(sed -n "s/^$1: *\([0-9][0-9]*\) kB.*/\1/p" /proc/meminfo 2>/dev/null | tail -n 1)
    case $kb in ''|*[!0-9]*) echo 0 ;; *) echo $((kb / 1024)) ;; esac
}
if [ -z "${BB_GC_BUDGET_MB:-}" ]; then
    mem_total_mb=$(meminfo_mb MemTotal); mem_avail_mb=$(meminfo_mb MemAvailable)
    if [ "$mem_avail_mb" -gt 0 ]; then
        gc_budget_mb=$((mem_avail_mb - dmem_mb - 1536))
        [ "$gc_budget_mb" -ge 3584 ] || gc_budget_mb=3584
        [ "$gc_budget_mb" -le 4096 ] || gc_budget_mb=4096
    else
        gc_budget_mb=4096
    fi
    export BB_GC_BUDGET_MB=$gc_budget_mb
    echo "Texture budget: $gc_budget_mb MB (MemAvailable $mem_avail_mb MB of $mem_total_mb MB, direct memory $dmem_mb MB, reserve 1536 MB; live, BB_GC_ADAPT=0 keeps it)"
else
    export BB_GC_BUDGET_MB
    echo "Texture budget: $BB_GC_BUDGET_MB MB (set by the environment)"
fi
export BB_VRAM_IDLE_SECONDS=${BB_VRAM_IDLE_SECONDS:-20}
# VSync (vsync=1): the app shows every frame for at least one display refresh, in order (a FIFO in
# the app: libbbgpu says so in HELLO, bb_present_proto.h), which also holds the game to the refresh
# rate when there is no FPS limit; 0: the newest frame is shown, frames that finish within one
# refresh are skipped. Lossless Scaling needs the FIFO whatever this says: libbbgpu asks the app for it
# (BB_PRESENT_MODE) while frame generation runs, so BB_VSYNC is the setting alone. BB_VSYNC=0/1 in
# bionic-local.sh overrides.
if [ "$(setting vsync)" = 1 ]; then export BB_VSYNC=1; else export BB_VSYNC=0; fi
# Texture quality (texture_quality: full, half, quarter, auto; auto when missing): big mipmapped textures leave out
# their top levels (half: one, quarter: two), which saves memory and bandwidth. Auto is half on a phone with 12 GB of
# RAM or less, else full (libbbgpu resolves auto the same way when BB_TEXTURE_QUALITY is not set). BB_TEXTURE_QUALITY
# in bionic-local.sh overrides.
if [ -z "${BB_TEXTURE_QUALITY:-}" ]; then
    case $(setting texture_quality) in
        full|half|quarter) BB_TEXTURE_QUALITY=$(setting texture_quality) ;;
        *)
            mem_kb=$(sed -n 's/^MemTotal:[^0-9]*\([0-9]*\).*/\1/p' /proc/meminfo 2>/dev/null | head -n 1)
            # 12 GB phones report ~11.2 GiB, 16 GB ones ~15 GiB.
            if [ -n "$mem_kb" ] && [ "$mem_kb" -le $((12 * 1024 * 1024)) ]; then BB_TEXTURE_QUALITY=half; else BB_TEXTURE_QUALITY=full; fi ;;
    esac
fi
export BB_TEXTURE_QUALITY
# The game's language (language: a PS4 system language id, 1 English US when missing or unknown; the game reads
# it at start). BB_LANGUAGE in bionic-local.sh overrides.
if [ -z "${BB_LANGUAGE:-}" ]; then
    case $(setting language) in
        0|1|2|3|4|5|6|7|8|9|10|11|12|13|14|15|16|17|18|19|20) BB_LANGUAGE=$(setting language) ;;
        *) BB_LANGUAGE=1 ;;
    esac
fi
export BB_LANGUAGE
# CPU cores (thor_cpus, a taskset list such as 3-7): empty for all of them.
[ -z "${BB_THOR_CPUS:-}" ] && BB_THOR_CPUS=$(setting thor_cpus)

# ---- The GPU driver (bbport.ini gpu_driver) ----
# "system" is the phone's stock driver through its Vulkan loader (BB_VULKAN_DRIVER unset); an id is
# files/drivers/<name>/ made by DriverManager.java, whose driver.lib names the library (an
# adrenotools-style Turnip / PanVK for Android), loaded directly. Empty, "auto", or an id whose folder is
# gone: the automatic choice, the driver the app resolved for this GPU and named in BB_GPU_DRIVER (it installs
# the one bundled in the APK; AutoDriver.java; BB_GPU_DRIVER_WHY is its log line), else the stock driver.
gpu_driver=$(setting gpu_driver)
gpu_auto=0
case $gpu_driver in
    ''|auto) gpu_auto=1; gpu_driver= ;;
    .*|*/*|system) gpu_driver= ;;
    *) if [ ! -f "$files/drivers/$gpu_driver/driver.lib" ]; then
           echo "GPU driver $gpu_driver is gone: automatic choice"; gpu_auto=1; gpu_driver=
       fi ;;
esac
if [ "$gpu_auto" = 1 ]; then
    gpu_pick=${BB_GPU_DRIVER:-}
    case $gpu_pick in ''|.*|*/*|system) gpu_pick= ;; esac
    if [ -n "$gpu_pick" ] && [ -f "$files/drivers/$gpu_pick/driver.lib" ]; then
        gpu_driver=$gpu_pick
        echo "GPU driver: automatic -> $gpu_pick (${BB_GPU_DRIVER_WHY:-no reason given})"
    elif [ -n "${BB_GPU_DRIVER:-}" ] && [ "$BB_GPU_DRIVER" != system ]; then
        echo "GPU driver: automatic -> system (stock): the app's choice $BB_GPU_DRIVER is not installed"
    else
        echo "GPU driver: automatic -> system (stock): ${BB_GPU_DRIVER_WHY:-the app did not name a driver}"
    fi
fi
unset BB_GPU_DRIVER BB_GPU_DRIVER_WHY
unset BB_VULKAN_DRIVER
if [ -n "$gpu_driver" ]; then
    driver_lib=$(cat "$files/drivers/$gpu_driver/driver.lib" 2>/dev/null || true)
    case $driver_lib in
        ''|*/*|.*) echo "GPU driver $gpu_driver is not installed: system driver" ;;
        *)
            if [ -f "$files/drivers/$gpu_driver/$driver_lib" ]; then
                export BB_VULKAN_DRIVER="$files/drivers/$gpu_driver/$driver_lib"
                echo "GPU driver: $gpu_driver (installed from a zip)"
            else
                echo "GPU driver $gpu_driver has no library: system driver"
            fi ;;
    esac
fi
[ -n "${BB_VULKAN_DRIVER:-}" ] || echo 'GPU driver: system (stock)'

# ---- Sound and picture ----
# The mixer writes s16 stereo 48 kHz into the FIFO the app plays (AudioBridge.java), only when the app
# made it: a FIFO nobody reads would fill. libbbgpu connects to the app's socket to present.
[ -p "$base/audio.fifo" ] && export BB_AUDIO_FIFO="$base/audio.fifo"
export BB_PRESENT_SOCKET="$files/bbpresent.sock"
export BB_SCREEN_W="${BB_SCREEN_W:-1280}" BB_SCREEN_H="${BB_SCREEN_H:-720}"
# libbbgpu: SPIR-V of pipelines the driver rejects is written here (vk_shader_util.cpp).
export BB_FAILED_SHADER_DIR="$base/logs/failed-shaders"
# ---- Debug options (Debug options in the app menu; bbport.ini debug_* keys, a missing key is its default) ----
# Write-fault tracking: how the game's writes to GPU memory are tracked. Only the non-default values are
# exported; bionic-local.sh (below) and the environment can still override them.
dbg_prepare=on; dbg_drain=on; dbg_lock=on; dbg_stats=off; dbg_profile=off
if [ "$(setting debug_fault_prepare)" = 0 ]; then export BB_FAULT_PREPARE=0; dbg_prepare=off; fi
if [ "$(setting debug_fault_smart_drain)" = 0 ]; then export BB_FAULT_DRAIN=always; dbg_drain=off; fi
if [ "$(setting debug_fault_sleep_lock)" = 0 ]; then export BB_FAULT_SPINLOCK=1; dbg_lock=off; fi
# Free old GPU memory (FIFO; on by default, debug_vram_copy_queue=0 turns it off; copy mode, and the copies that
# unified memory v2 still makes: its shared blocks are never queued): BB_VRAM_COPY_QUEUE=1, with the cap (MB) of debug_vram_copy_cap_mb when it is a positive
# integer, else 512 (tested on the AYN Thor: copies held ~480 MiB, 33-39 FPS in Central Yharnam).
dbg_fifo=off
if [ "$(setting debug_vram_copy_queue)" != 0 ]; then
    fifo_cap="$(setting debug_vram_copy_cap_mb)"
    case "$fifo_cap" in
        ''|*[!0-9]*|0*) fifo_cap=512 ;;
    esac
    export BB_VRAM_COPY_QUEUE=1 BB_VRAM_COPY_CAP_MB="$fifo_cap"; dbg_fifo="on (cap $fifo_cap MB)"
else
    unset BB_VRAM_COPY_QUEUE BB_VRAM_COPY_CAP_MB
fi
# Diagnostics (off by default).
if [ "$(setting debug_frame_stats)" = 1 ]; then export BB_FRAME_STATS=1; dbg_stats=on; fi
if [ "$(setting debug_gpu_profile)" = 1 ]; then export BB_GPU_PROFILE=1; dbg_profile=on; fi
echo "Debug: fault prepare $dbg_prepare, smart drain $dbg_drain, sleeping lock $dbg_lock, FIFO VRAM copies $dbg_fifo, frame stats $dbg_stats, GPU profile $dbg_profile"
# ---- Online play: none (DS3 port, 0279: libbbnet20.so is not shipped). Every online variable is dropped, so the
# runtime never looks for the module (runtime_net.c needs BB_ONLINE=1). ----
online_vars="BB_ONLINE BB_NET_GEN BB_NET_BACKEND BB_NET_MODULE BB_NET_BANNER_FILE BB_NET_STATUS_FILE BB_NET_DEVICE_ID BB_USER_NAME BB_ONLINE_LOG BB_CA_BUNDLE BB_BBSC BB_COMMUNITY_SERVER BB_SHADNET_SERVER BB_SHADNET_WEBAPI BB_SHADNET_NPID BB_SHADNET_PASSWORD BB_SHADNET_TOKEN BB_THD_SERVER BB_THD_AUTH BB_THD_STUN BB_THD_RULESET BB_THD_ONLINE_ID BB_THD_TOKEN BB_THD_VERIFY_TLS BB_THD_P2P_ADDR BB_UPNP BB_P2P_PORT SHADPS4_HTTP_HOST_OVERRIDES_JSON SHADPS4_P2P_RELAY SHADPS4_P2P_RELAY_PORT"
# shellcheck disable=SC2086
unset $online_vars
# DS3 port (0190): the CTRL menu's choices for Dark Souls III. The app writes ctrl-settings.sh before each start
# from bbport.ini's ctrl_* keys: exports of DS3_FPS_UNLOCK, DS3_LOD_* and DS3_MOTION_BLUR_DIST_BIAS (nothing for a
# choice left at its default), (0197) DS3_MOTION_BLUR (0199: always, 0 or 1; its default below is 0), (0201) DS3_Q_*
# (the game's quality levels that differ from the PS4's: src/probe.c), (0262) DS3_AA_MODE (always; matched with
# DS3_Q_AA below), DS3_CTRL_LIVE
# (the file its detail choices reach the running game by, src/probe.c)
# and DS3_CTRL_SET (what it set, for the defaults' line below). Sourced before bionic-local.sh, so a test's value
# there wins; the DS3 defaults below fill only what neither set.
# DS3 port (0239): the next-start options Cluster culling, Temporal: sharp moving objects, GSR 2 resolution and CPU
# tuning are not in ctrl-settings.sh: this script reads their bbport.ini keys itself, after bionic-local.sh (the
# "CTRL options:" line below).
unset DS3_CTRL_SET DS3_CTRL_LIVE
if [ "$game_kind" = ds3 ] && [ -f "$base/ctrl-settings.sh" ]; then
    . "$base/ctrl-settings.sh"
fi
# Local overrides for this device (experiments, tuning): sourced last, not part of the runtime.
[ -f "$base/bionic-local.sh" ] && . "$base/bionic-local.sh"
# FPS limit (fps_limit: 30, 40, 45, 60 or 0 for none) and the game's frame rate. Hooks in the game's code
# (gpu/shim/bbport_frame_rate.cpp, installed when the game loads) give the game each frame's real time
# for its steps, at any limit including 30, and leave the limiting to the present thread (BB_FPS_LIMIT;
# vblank 480 Hz, frames shown at once): frame drops below the limit keep the game's speed. They replace the
# community patches (fps=uncap.bin: Uncap FPS++ with Sprint Fix), which are loaded only if the hooks
# cannot install (a site of the game's code differs: bb-probe's --fallback-patches, below), or with
# BB_FRAME_HOOKS=0 (comparisons: today's timing; 30 without frame generation is the game's own).
# After bionic-local.sh, so that it can set BB_FRAME_HOOKS=0.
fps_limit=$(setting fps_limit)
case $fps_limit in 30|40|45|60|0) ;; *) fps_limit=30 ;; esac
frame_hooks=1
if [ "${BB_FRAME_HOOKS:-1}" = 0 ]; then frame_hooks=0; export BB_FRAME_HOOKS=0; else unset BB_FRAME_HOOKS; fi
if [ "$frame_hooks" = 1 ]; then
    export BB_VBLANK_HZ=480 BB_FPS_LIMIT=$fps_limit
else
    case $fps_limit in 40|45|60|0) export BB_VBLANK_HZ=480 BB_FPS_LIMIT=$fps_limit ;;
        *) export BB_VBLANK_HZ=60 ;; esac
    # Frame generation adds frames on screen only: at the game's own 30 FPS timing a slower frame still
    # slows the game down. With it, 30 means the delta-time patch at 30 real frames a second. This is
    # decided at start (patches load with the game): Lossless Scaling turned on later, at the 30 FPS limit,
    # runs on the game's own timing until the next start, and turned off later it keeps the patch.
    if { [ "${BB_FRAME_GEN:-0}" = 1 ] || [ -n "$lsfg" ]; } && [ "$fps_limit" = 30 ]; then
        fps_limit=30-delta; export BB_VBLANK_HZ=480 BB_FPS_LIMIT=30
    fi
fi
# speed_floor (20, the default, or 30): how slow the game may get before it slows down. Below 30 FPS the
# game's own frame time is 1/30 s and it runs in slow motion; 20 gives it real time down to 20 FPS (a step of
# up to 50 ms: physics and animations take bigger steps), 30 is the game's own limit (upstream's hooks).
speed_floor=$(setting speed_floor)
case $speed_floor in 20|30) ;; *) speed_floor=20 ;; esac
export BB_FRAME_DT_MAX_FPS=$speed_floor
# DS3 port (0415): speed_floor / BB_FRAME_DT_MAX_FPS drive Bloodborne's delta-time hooks only; DS3's own step mode is
# DS3_GAME_SPEED (runtime_pacer.c: realtime, the default, keeps real time down to 20 FPS; fixed: 1/30 s a frame).
echo "Frame rate: limit $fps_limit; game speed: DS3_GAME_SPEED=${DS3_GAME_SPEED:-realtime} (the runtime's Game speed line)"
cd "$base"
[ -x "$bb_probe" ] || { echo "The Bionic runtime is missing: $bionic" >&2; exit 2; }

# ---- The game files and the patches ----
# The game folder chosen in the app (BB_GAME_DIR), else the runtime's own; bb-prepare builds the image
# in data/ (a no-op when it matches). The folder to run from (BB_APP0_DIR) is the app's mods overlay of
# the game folder, or the game folder itself.
if [ "${1:-game}" = game ]; then
    game_dir=${BB_GAME_DIR:-$base/game}
    [ -f "$game_dir/eboot.bin" ] || { echo "Game missing: $game_dir"; exit 2; }
    # bb-prepare's game check (game_check.cpp) accepts Bloodborne 1.09 only: another game's image is checked against
    # its native code library by the runtime instead (cpu/guest_cpu_aot.cpp).
    bf_p=$(bf_ms)
    if [ "$game_kind" = bloodborne ]; then
        "$bb_prepare" "$game_dir" "$base/data"
    else
        BB_SKIP_GAME_CHECK=1 "$bb_prepare" "$game_dir" "$base/data"
    fi
    echo "Bonfire timing: bb-prepare took $(( $(bf_ms) - bf_p )) ms"
    # DS3 port (0279): no mods and none of Bloodborne's patch parts (effects, frame rate, cheats): Dark Souls III runs
    # from its own folder with its own code.
    unset BB_MODS_DIR BB_CHEATS_FILE
    patch_args=
    app0_dir=${BB_APP0_DIR:-$game_dir}
    # DS3 port (0282): Dark Souls III writes a 10 MiB DL<hex> file into /data at every start and never removes it (on a
    # retail PS4 /data is not writable, so nothing piles up there). Here /data is bbport/user/data: 672 of them, 6.7 GB,
    # had piled up on the Thor. The newest one stays (the last run's); the older ones go before the game starts.
    dl_files=$(ls -t "$base/user/data"/DL* 2>/dev/null | tail -n +2) || dl_files=
    if [ -n "$dl_files" ]; then
        dl_count=$(printf '%s\n' "$dl_files" | wc -l)
        printf '%s\n' "$dl_files" | while IFS= read -r dl; do rm -f "$dl"; done
        echo "Game data: removed $dl_count old DL files from $base/user/data (the game's 10 MiB per start)"
    fi
fi

# The game's code runs as ahead-of-time recompiled native code and nothing else (docs/STATIC_RECOMPILE_PLAN.md): the Bloodborne Android
# Rebuild Tool's libbbaot.so (built by the app on the phone, or on a PC), copied to aot/libbbaot.so in the runtime's directory (bbport/aot, or bbport/bionic/aot) by the app (NativeCpu.java).
# BB_AOT=<path> by hand wins (bionic-local.sh, environment). Without the library the game cannot start: the app shows how to get it, and this script
# stops here with the same message. A native-code miss is written to logs/aot-misses.log and stops the game (BB_AOT_STATS=1: counters).
if [ "${BB_AOT:-0}" = 0 ]; then
    unset BB_AOT
    for aot in "$base/aot/libbbaot.so" "$bionic/aot/libbbaot.so" "${BB_LIB_DIR:-}/libbbaot.so"; do
        if [ -f "$aot" ]; then export BB_AOT="$aot"; break; fi
    done
fi
if [ -z "${BB_AOT:-}" ]; then
    echo "STOP: AOT: libbbaot.so is missing: the game runs as native code; copy its aot/ folder (libbbaot.so and libbbaot.json) into the game folder"
    exit 3
fi
export BB_AOT; echo "AOT: $BB_AOT"

# DS3 port: Dark Souls III's own scene size (bbport.ini ds3_scene_res=1280x720 or 960x540; missing or native:
# its 1920x1080). bb-probe patches the game's view size at load (src/probe.c, DS3_SCENE_RES): the game then
# allocates its 3D targets at that size by itself, and its display, back buffer and UI stay 1920x1080. The
# renderer stretches the view's rectangle over the display (DS3_VIEW_STRETCH; ds3_view_stretch=0: the scene
# stays at its own size in the top-left corner, for testing). The renderer's reduced copies of the scene
# (scene_res, BB_SCENE_RES) are off with it: the game's targets are small already.
# The patched function needs its variant in the native code library (the DS3 repo's data/ds3_patches): a
# library built without variant catalogs (catalog_hash cbf29ce484222325 in libbbaot.json) has none, and the
# game would stop at start. Nor has one of the first catalog (ad2d52b4eeaa1d74: the view size only, without the
# default depth-stencil's site that bb-probe now writes too). 640x360 (0195) is the catalog's third group: a
# library of the two-group catalog (ae55917aebb8dbb2) has no variant for it.
# DS3 port (0416b): the GPU detection and class (0156, 0416), moved here from the DS3 defaults below: the scene-size
# and upscaler Autos (Dark Souls III's own scene size, next) use the class too.
if [ "$game_kind" = ds3 ]; then
    ds3_gpu=$(cat /sys/class/kgsl/kgsl-3d0/gpu_model 2>/dev/null || true)
    ds3_soc=$(getprop ro.soc.model 2>/dev/null || true)
    ds3_family=
    ds3_how=
    case $ds3_gpu in
        Adreno7*) ds3_family=7; ds3_how="kgsl gpu_model $ds3_gpu" ;;
        Adreno[0-9]*) ds3_family=other; ds3_how="kgsl gpu_model $ds3_gpu" ;;
    esac
    if [ -z "$ds3_family" ]; then
        case $ds3_soc in
            SM8450*|SM8475*|SM8550*|SM8650*|SM7475*|SM7550*|SM7675*) ds3_family=7; ds3_how="ro.soc.model $ds3_soc" ;;
            SM[0-9]*|SDM[0-9]*) ds3_family=other; ds3_how="ro.soc.model $ds3_soc" ;;
        esac
    fi
    # DS3 port (0416, issue #8): the GPU class for the per-class Auto defaults below (the owner's rule: the GPU class
    # decides the GPU settings, the RAM class the memory ones). From the kgsl gpu_model's number: 6 for an Adreno 6xx
    # (600-699; 0416b: an Adreno 5xx or older is "other"), 8 for an Adreno 8xx; else ds3_family (7 also from
    # ro.soc.model, as before), and "other" for any other or unidentified GPU. The 6xx class is only ever named by kgsl
    # (SoC numbers do not follow the GPU's generation), so an unknown GPU keeps the old "other" defaults and never gets
    # the 6xx ones. The app names the class the same way (CtrlSettings.Device.class6).
    ds3_gpu_num=
    case $ds3_gpu in
        Adreno[0-9][0-9][0-9]*) ds3_gpu_num=${ds3_gpu#Adreno}; ds3_gpu_num=${ds3_gpu_num%%[!0-9]*} ;;
    esac
    # DS3 port (0463, the DS2 port's lesson): the kgsl gpu_model is often unreadable or odd ("Adreno22" on an Adreno 735),
    # so without a three-digit model the Adreno number comes from the SoC (DS2's DeviceProfile table, plus SM8850). The
    # app's CtrlSettings.Device has the same table: keep them in step.
    if [ -z "$ds3_gpu_num" ]; then
        case $ds3_soc in
            SM8850*) ds3_gpu_num=840 ;; SM8750*) ds3_gpu_num=830 ;; SM8735*) ds3_gpu_num=825 ;;
            SM8650*) ds3_gpu_num=750 ;; SM8635*|SG6275P*) ds3_gpu_num=735 ;; SM8550*) ds3_gpu_num=740 ;;
            SM8475*|SM8450*) ds3_gpu_num=730 ;; SM7675*) ds3_gpu_num=732 ;; SM7475*) ds3_gpu_num=725 ;;
            SM7550*) ds3_gpu_num=720 ;; SM7435*|SM6450*) ds3_gpu_num=710 ;; SM8350*) ds3_gpu_num=660 ;;
            SM8250*) ds3_gpu_num=650 ;; SM7450*) ds3_gpu_num=644 ;; SM7325*|SM7350*) ds3_gpu_num=642 ;;
            SM8150*) ds3_gpu_num=640 ;; SM7250*) ds3_gpu_num=620 ;; SM7225*|SM6375*) ds3_gpu_num=619 ;;
            SM7150*) ds3_gpu_num=618 ;; SM6225*|SM6115*|SM6125*) ds3_gpu_num=610 ;;
        esac
        [ -n "$ds3_gpu_num" ] && ds3_how="Adreno $ds3_gpu_num by ro.soc.model $ds3_soc"
    fi
    # 0463: a Mali (/dev/mali0 and no KGSL) or a PowerVR (/dev/pvrsrvkm, or a MediaTek SoC without /dev/mali0) is told
    # apart for the preset's Auto below (DS2: the kbase gpuinfo node is unreadable, so the device node decides).
    ds3_gpu_kind=
    if [ -z "$ds3_gpu_num" ] && [ ! -e /dev/kgsl-3d0 ]; then
        if [ -e /dev/mali0 ]; then ds3_gpu_kind=mali
        elif [ -e /dev/pvrsrvkm ]; then ds3_gpu_kind=powervr
        else case $ds3_soc in MT*) ds3_gpu_kind=powervr ;; esac
        fi
    fi
    case $ds3_gpu_kind in
        mali) ds3_how="Mali: /dev/mali0${ds3_soc:+, $ds3_soc}" ;;
        powervr) ds3_how="PowerVR: ${ds3_soc:-/dev/pvrsrvkm}" ;;
    esac
    if [ -n "$ds3_gpu_num" ] && [ "$ds3_gpu_num" -ge 600 ] && [ "$ds3_gpu_num" -lt 700 ]; then
        ds3_class=6; ds3_class_how="Adreno 6xx: ${ds3_gpu:+kgsl gpu_model $ds3_gpu}${ds3_gpu:-$ds3_how}"
    elif [ -n "$ds3_gpu_num" ] && [ "$ds3_gpu_num" -ge 800 ] && [ "$ds3_gpu_num" -lt 900 ]; then
        ds3_class=8; ds3_class_how="Adreno 8xx: ${ds3_gpu:+kgsl gpu_model $ds3_gpu}${ds3_gpu:-$ds3_how}"
    elif [ "$ds3_family" = 7 ] || { [ -n "$ds3_gpu_num" ] && [ "$ds3_gpu_num" -ge 700 ] && [ "$ds3_gpu_num" -lt 800 ]; }; then
        ds3_class=7; ds3_class_how="Adreno 7xx: $ds3_how"
    else
        ds3_class=other; ds3_class_how="${ds3_how:-GPU not identified: no kgsl gpu_model, ro.soc.model '$ds3_soc'}"
    fi
    ds3_scene_auto= # 0416b: what the scene-size and upscaler Autos below chose, for the "CTRL options:" line
    # DS3 port (0460, the S25 2026-12-07): on an Adreno 8xx, Turnip (Gen8) renders in sysmem mode (TU_DEBUG=sysmem: no GMEM
    # tiling). The Galaxy S25 (Adreno 830, Turnip Gen8 V39) lost the device at the first draws of G-buffer passes (5 colour
    # targets) four times; GMEM rendering is the newest part of Turnip on a8xx. bbport.ini ds3_tu_debug=<flags> replaces the
    # value, ds3_tu_debug=none sets nothing; TU_DEBUG set by hand (bionic-local.sh, the environment) wins. Qualcomm's own
    # driver ignores it.
    # 0463 (the DS2 port's player reports): also on the Adreno 650 and 660 (GMEM flicker and device losses) and the 710, 720
    # and 722 (whitebelyash: "unstable, sysmem only").
    ds3_tu_sysmem=
    if [ "$ds3_class" = 8 ]; then ds3_tu_sysmem="Adreno 8xx"; fi
    case $ds3_gpu_num in 650|660|710|720|722) ds3_tu_sysmem="Adreno $ds3_gpu_num" ;; esac
    # 0465: on an Adreno 8xx a shader discard is a plain kill (OpKill), not demote-to-helper (DS3_DISCARD_KILL; =0 turns it off).
    # 0466: only when the Debug options' "Discard as kill" switch is on (bbport.ini ds3_discard_kill=1), any GPU.
    if [ -z "${DS3_DISCARD_KILL+x}" ] && [ "$(setting ds3_discard_kill)" = 1 ]; then export DS3_DISCARD_KILL=1; echo "Shaders: discard as kill (DS3_DISCARD_KILL=1, Debug options)"; fi
    if [ -n "$ds3_tu_sysmem" ]; then
        ds3_tu=$(setting ds3_tu_debug)
        if [ -n "${TU_DEBUG+x}" ]; then
            echo "Turnip: TU_DEBUG=$TU_DEBUG (set by hand)"
        elif [ "$ds3_tu" = none ]; then
            echo "Turnip: no TU_DEBUG (ds3_tu_debug=none)"
        else
            # 0465 (the S25's hangs cluster on alpha-tested G-buffer draws, with both Turnips): an Adreno 8xx also gets nolrz
            # (no low-resolution depth test, which works together with discard).
            # 0466: back to sysmem alone (1207l's nolrz default did not stop the S25's hangs); the Debug options' "Turnip flags"
            # choice writes ds3_tu_debug for testing the others (noubwc, nolrz, syncdraw).
            ds3_tu_def=sysmem
            export TU_DEBUG="${ds3_tu:-$ds3_tu_def}"
            echo "Turnip: TU_DEBUG=$TU_DEBUG ($ds3_tu_sysmem: ${ds3_tu:+ds3_tu_debug}${ds3_tu:-the default, no GMEM tiling}; ds3_tu_debug=none turns it off)"
        fi
    fi
    # DS3 port (0422; the owner, 2026-12-05): the performance preset, the CTRL menu's ctrl_perf_preset (auto, low, medium,
    # high; missing or anything else: auto). It holds the settings that trade picture for frame time; exact fixes (no
    # visual cost) are not in it and stay the same on every GPU (the DS3 defaults below). Auto picks it by the GPU class:
    # an Adreno 6xx (the Galaxy S10) low, an Adreno 7xx (the AYN Thor) medium, an Adreno 8xx high. Any other or
    # unidentified GPU (Mali, PowerVR, Adreno 5xx, no kgsl gpu_model) gets "other", the safe choice: the game's own
    # scene size and 30 FPS pacing, no generated levels, nothing that needs a measured GPU class (the defaults those
    # GPUs had before 0422, unchanged; low is not used for them, since its 640x360 scene, levels and LOD budget were
    # measured on an Adreno 640 only). The player may pick low, medium or high on any GPU; a single setting chosen in
    # the menu (not Auto) wins over the preset, and a variable set by hand (bionic-local.sh, the environment) wins over
    # both. The app's CTRL menu mirrors the choice of Auto (CtrlSettings.Device.presetAuto) and the scene, upscaler and
    # unlock columns (CtrlSettings.Preset.builtin; it resolves them for ctrl-settings.sh): keep them in step.
    # ds3_preset_values PRESET: the one table of the preset's values (ds3_p_*):
    #   scene     the game's own scene size when bbport.ini's ds3_scene_res is missing or auto (native: 1920x1080)
    #   upscaler  the view upscaler when ds3_upscaler is missing or auto (DS3_UPSCALER unset)
    #   gsr2      GSR 2 resolution's Auto (ctrl_gsr2_res): full, fast (720 lines) or fastest (540)
    #   lod_gen   Mesh simplification's Auto (ctrl_lod_gen): on (DS3_LOD_GEN=1 at lod_gen_px, characters lod_gen_chars;
    #             on only with the memory profile standard or high, below) or off
    #   lod_cull  DS3_LOD_CULL=1 (0317) while levels are drawn (by Auto, the menu or by hand) under the cluster cull
    #   unlock    the frame-rate unlock's Auto (ctrl_fps_unlock): 1 on (DS3_FPS_UNLOCK=1), 0 the game's 30 FPS pacing
    #   foliage   Foliage's Auto (ctrl_foliage): full, reduced or off
    # low: the Adreno 6xx class's values of 0416/0416b (the DS3 repo's DECISIONS, q165s, q170, q251s, q263s): 640x360 with
    # GSR 2 at 720 lines, levels at 3 px with characters under the cluster cull, the game's 30 FPS pacing.
    # medium: the Adreno 7xx's: the native scene (the Thor's goal is native 720p, set by its output), GSR 2 full, no
    # levels (q166t: ~0 on the Thor), the unlock (0156). high: unmeasured (no Adreno 8xx device yet): medium's values.
    # 0458 (the owner, 2026-12-07): medium and high render 1280x720 native by default (the S25 started at the game's 1920x1080,
    # far from 60 FPS); a ds3_scene_res chosen in the menu still wins.
    # 0480 (the owner, 2026-12-09) replaces both: medium 960x540 + GSR 2 at 720 lines, high 1280x720 + GSR 2 full, both
    # at the game's 30 FPS pacing (no unlock); medium's SSAO and reflections Low are the app's (CtrlSettings.Preset).
    # Foliage is full in every preset (0416b: the 2026-12-02 decision; q246s: Off saves nothing with the levels on).
    ds3_preset_values() {
        case $1 in
            low)    ds3_p_scene=640x360 ds3_p_upscaler=temporal ds3_p_gsr2=fast ds3_p_lod_gen=on ds3_p_lod_gen_px=3.00
                    ds3_p_lod_gen_chars=1 ds3_p_lod_cull=1 ds3_p_unlock=0 ds3_p_foliage=full ;;
            # 0480 (the owner, 2026-12-09): medium 960x540 + GSR 2 at 720 lines, high 1280x720 + GSR 2 full, both
            # at the game's 30 FPS pacing (no unlock); medium also has SSAO and reflections Low (the app's quality
            # defaults: CtrlSettings.Preset, not in this table: ctrl-settings.sh exports the quality levels).
            medium) ds3_p_scene=960x540 ds3_p_upscaler=temporal ds3_p_gsr2=fast ds3_p_lod_gen=off ds3_p_lod_gen_px=
                    ds3_p_lod_gen_chars= ds3_p_lod_cull=0 ds3_p_unlock=0 ds3_p_foliage=full ;;
            high)   ds3_p_scene=1280x720 ds3_p_upscaler=temporal ds3_p_gsr2=full ds3_p_lod_gen=off ds3_p_lod_gen_px=
                    ds3_p_lod_gen_chars= ds3_p_lod_cull=0 ds3_p_unlock=0 ds3_p_foliage=full ;;
            *)      ds3_p_scene=native ds3_p_upscaler=off ds3_p_gsr2=full ds3_p_lod_gen=off ds3_p_lod_gen_px=
                    ds3_p_lod_gen_chars= ds3_p_lod_cull=0 ds3_p_unlock=0 ds3_p_foliage=full ;;
        esac
    }
    case $ds3_class in
        6) ds3_preset_auto=low ;;
        7) ds3_preset_auto=medium ;;
        8) ds3_preset_auto=high ;;
        *) ds3_preset_auto=other ;;
    esac
    # 0463 (the DS2 port's first-start profiles: Adreno 700-722 540p/30, Mali 360-540p/30, PowerVR 360p/30): the weaker
    # Adreno 7xx (700-722) and any Mali or PowerVR get low's Auto (640x360 + GSR 2, 30 FPS pacing).
    if [ "$ds3_class" = 7 ] && [ -n "$ds3_gpu_num" ] && [ "$ds3_gpu_num" -le 722 ]; then ds3_preset_auto=low; fi
    case $ds3_gpu_kind in mali|powervr) ds3_preset_auto=low ;; esac
    ds3_preset=$(setting ctrl_perf_preset)
    case $ds3_preset in
        low|medium|high) ds3_preset_how="CTRL menu" ;;
        *) ds3_preset=$ds3_preset_auto; ds3_preset_how="auto: $ds3_class_how" ;;
    esac
    ds3_preset_values "$ds3_preset"
fi
unset DS3_SCENE_RES DS3_VIEW_STRETCH
if [ "$game_kind" = ds3 ] && [ "${1:-game}" = game ]; then
    ds3_scene=$(setting ds3_scene_res)
    # DS3 port (0416b, issue #8): Auto on the Adreno 6xx class when bbport.ini has no ds3_scene_res (a first install,
    # or a player who never saved the CTRL menu; the app's defaults file has none): 640x360, with the temporal
    # upscaler below (GSR 2, at 720 lines by the class table's GSR 2 resolution). A saved value always wins (native
    # included); the app shows and saves the same Auto (CtrlSettings.from). Other classes: as before.
    # 0422: the Auto is the performance preset's (ds3_p_scene: 640x360 on low, native on the others), for a missing
    # ds3_scene_res or ds3_scene_res=auto (the menu's Auto).
    case $ds3_scene in
        ''|auto) ds3_scene=$ds3_p_scene; [ "$ds3_scene" = native ] || ds3_scene_auto="scene $ds3_scene" ;;
    esac
    case $ds3_scene in
        ''|native|1920x1080) ;;
        1280x720|960x540|640x360)
            aot_json="${BB_AOT%.so}.json"
            # bonfire: the libraries of the APK have their json files, by the same name, next to this script
            [ -f "$aot_json" ] || aot_json="$base/${aot_json##*/}"
            [ -f "$aot_json" ] || aot_json="$base/libbbaot.json"
            if grep -q '"catalog_hash": *"cbf29ce484222325"' "$aot_json" 2>/dev/null; then
                echo "Scene: ds3_scene_res=$ds3_scene needs a native code library with the scene-size variants: this one has none; the game's 1920x1080"
            elif grep -q '"catalog_hash": *"ad2d52b4eeaa1d74"' "$aot_json" 2>/dev/null; then
                echo "Scene: ds3_scene_res=$ds3_scene needs a native code library with the current scene-size variants (both patch sites): this one has the first catalog; the game's 1920x1080"
            elif [ "$ds3_scene" = 640x360 ] && grep -q '"catalog_hash": *"ae55917aebb8dbb2"' "$aot_json" 2>/dev/null; then
                echo "Scene: ds3_scene_res=640x360 needs a native code library with its variant (catalog 80736bc01e05f99d or later): this one has 1280x720 and 960x540 only; the game's 1920x1080"
            else
                export DS3_SCENE_RES=$ds3_scene BB_SCENE_RES=1920x1080
                [ "$(setting ds3_view_stretch)" = 0 ] || export DS3_VIEW_STRETCH=$ds3_scene
                echo "Scene: the game's own scene size $ds3_scene ($([ -n "$ds3_scene_auto" ] && echo "Auto of the performance preset $ds3_preset: ds3_scene_res missing or auto" || echo ds3_scene_res)); scene_res is off; view stretch ${DS3_VIEW_STRETCH:-off}"
            fi ;;
        *) echo "Scene: ds3_scene_res=$ds3_scene is not 1280x720, 960x540 or 640x360: the game's 1920x1080" ;;
    esac
    # DS3 port (0431, E "Fill screen"): ds3_fill_screen=1 with an output wider than 16:9 (by more than 1%, as above): the
    # camera's aspect ratio is the output's (bb-probe: DS3_ASPECT=WxH writes the camera's variant at +0x15ad20d and the
    # HUD markers' factor); the frame stays 1920x1080 and is stretched to the output, so the view is wider (Hor+) with
    # the right proportions. It needs the native code library's ds3:aspect variant (its name is in the library; -z, as toybox grep ends a line at a NUL):
    # without it the camera's function would have no native code and the game would stop. Off (missing, 0), at 16:9 or
    # narrower: nothing changes.
    # 0439: also an output narrower than 16:9 by more than 1% (4:3, 16:10): the game's own narrow path widens the
    # vertical field of view (Vert+) and the renderer keeps the UI 16:9 in the middle of the height. Within 1% of
    # 16:9 either way: nothing to fill.
    unset DS3_ASPECT
    if [ "$(setting ds3_fill_screen)" = 1 ]; then
        if [ $(( output_w * 9 * 100 )) -le $(( output_h * 16 * 101 )) ] &&
           [ $(( output_w * 9 * 101 )) -ge $(( output_h * 16 * 100 )) ]; then
            echo "Fill screen: the output $output is 16:9: nothing to fill"
        elif ! grep -q -a -z -F 'ds3:aspect' "$BB_AOT" 2>/dev/null; then
            echo "Fill screen: the native code library has no ds3:aspect variant (rebuild the native code): the camera keeps 16:9"
        else
            export DS3_ASPECT=$output
            echo "Fill screen: the camera at the output's ratio ($output; ds3_fill_screen)"
        fi
    fi
    # DS3 port (0200): the view stretch's upscaler: ds3_upscaler=off (the linear blit; missing: off) or spatial
    # (FSR 1: EASU, then RCAS at bbport.ini's sharpness, 0..1, 0 without RCAS; vk_ds3_upscale.h). DS3_UPSCALER from
    # the CTRL menu's ctrl-settings.sh or bionic-local.sh wins; the renderer follows the CTRL menu's changes of it
    # and of the sharpness while the game runs (DS3_CTRL_LIVE). Nothing to upscale without the stretch.
    # 0206: ds3_upscaler=temporal (opt-in): GSR 2 at the same place (vk_ds3_temporal.h), from the view, the scene
    # depth and camera motion vectors, with DS3's own sub-pixel jitter (DS3_JITTER=auto: only after a frame GSR 2
    # really upscaled; BB_JITTER stays 0) and RCAS at the sharpness; the game's antialiasing level is 0 while it
    # runs (src/probe.c; DS3_TEMPORAL_AA=keep: the game's own); FSR 1 for a frame it cannot do (no camera, ...).
    # 0215: ds3_upscaler=sharpen: the linear stretch and RCAS at the sharpness in one pass (0: the plain stretch),
    # the cheapest after off, for slower GPUs.
    ds3_upscaler_key=$(setting ds3_upscaler)
    ds3_upscaler=${DS3_UPSCALER:-$ds3_upscaler_key}
    # DS3 port (0416b): the upscaler's Auto on the Adreno 6xx class, as the scene size's above: temporal when neither
    # DS3_UPSCALER (the app's ctrl-settings.sh, bionic-local.sh; even empty) nor bbport.ini's ds3_upscaler says.
    # 0422: the performance preset's (ds3_p_upscaler: temporal on low, off on the others); ds3_upscaler=auto (the menu's
    # Auto) counts as not saying.
    if [ -z "${DS3_UPSCALER+x}" ] && { [ -z "$ds3_upscaler_key" ] || [ "$ds3_upscaler_key" = auto ]; }; then
        ds3_upscaler=$ds3_p_upscaler
        if [ "$ds3_upscaler" = temporal ]; then
            ds3_scene_auto="${ds3_scene_auto:+$ds3_scene_auto, }upscaler temporal (GSR 2)"
        elif [ "$ds3_upscaler" != off ]; then
            ds3_scene_auto="${ds3_scene_auto:+$ds3_scene_auto, }upscaler $ds3_upscaler"
        fi
    fi
    case $ds3_upscaler in
        ''|off|auto) ds3_upscaler=off ;;
        spatial|temporal|sharpen) ;;
        *) echo "Upscaler: ds3_upscaler=$ds3_upscaler is not off, sharpen, spatial or temporal: off"; ds3_upscaler=off ;;
    esac
    export DS3_UPSCALER=$ds3_upscaler
    if [ -n "${DS3_VIEW_STRETCH:-}" ]; then
        ds3_sharpness=${DS3_SHARPNESS:-$(setting sharpness)}
        [ -n "$ds3_sharpness" ] || ds3_sharpness="0.30 (none in bbport.ini: the default)"
        if [ "$ds3_upscaler" = spatial ]; then
            # 0214: DS3_UPSCALE_FRAG=1 (a test, bionic-local.sh): FSR 1 as fragment shaders through render passes.
            echo "Upscaler: spatial, FSR 1 from $DS3_VIEW_STRETCH to 1920x1080, sharpness $ds3_sharpness (ds3_upscaler, sharpness)$([ "${DS3_UPSCALE_FRAG:-}" = 1 ] && echo "; DS3_UPSCALE_FRAG=1: fragment shaders")"
        elif [ "$ds3_upscaler" = sharpen ]; then
            echo "Upscaler: sharpen, the linear stretch from $DS3_VIEW_STRETCH to 1920x1080 + RCAS at sharpness $ds3_sharpness (ds3_upscaler, sharpness)$([ "${DS3_UPSCALE_FRAG:-}" = 1 ] && echo "; DS3_UPSCALE_FRAG=1: a fragment shader")"
        elif [ "$ds3_upscaler" = temporal ]; then
            # 0218: with DS3_UPSCALE_FRAG=1 (the default, set below) GSR 2's upscale pass and RCAS go through render passes.
            echo "Upscaler: temporal, GSR 2 from $DS3_VIEW_STRETCH to 1920x1080, sharpness $ds3_sharpness, jitter ${DS3_JITTER:-auto}, the game's antialiasing $([ "${DS3_TEMPORAL_AA:-}" = keep ] && echo "kept (DS3_TEMPORAL_AA=keep)" || echo "off while it runs") (ds3_upscaler, sharpness)$([ "${DS3_UPSCALE_FRAG:-1}" = 1 ] && echo "; its output through a render pass (DS3_UPSCALE_FRAG)")"
        else
            echo "Upscaler: off, the linear stretch from $DS3_VIEW_STRETCH to 1920x1080 (ds3_upscaler=sharpen: + RCAS; spatial: FSR 1; temporal: GSR 2)"
        fi
    else
        echo "Upscaler: none, the scene is not stretched (ds3_upscaler=$ds3_upscaler applies to a smaller ds3_scene_res)"
    fi
fi
# DS3 port: render pass cuts for Dark Souls III (Bloodborne keeps its passes; vk_rasterizer.cpp): a draw
# without effect begins no render pass (DS3_SKIP_EMPTY_PASS), and a dispatch inside a render pass goes in
# front of the pass when it cannot conflict with it (DS3_HOIST_DISPATCH); a pass broken because its hoist
# window was closed (by a fence signal, ~400 a frame) gets a command buffer segment for its prepass from
# then on, which keeps its window open (DS3_HOIST_SEGMENT, vk_scheduler.cpp). bionic-local.sh can set any to 0.
# Stage 2: prepass segments are off by default (the Thor A/B of 0140: re-begun passes 24 -> 14 a frame, no
# frame-rate gain; DS3_HOIST_SEGMENT=1 turns them on). Depth and stencil attached read-only are not stored
# (DS3_STORE_NONE, vk_scheduler.cpp: provably unwritten). Colour attachments a pass's first draw overwrites
# whole load nothing only when asked (DS3_LOAD_DONT_CARE=1: the vertex shader reads no vertex buffer; 2: any;
# a heuristic, so off by default: check by screenshot).
if [ "$game_kind" = ds3 ]; then
    export DS3_SKIP_EMPTY_PASS="${DS3_SKIP_EMPTY_PASS:-1}" DS3_HOIST_DISPATCH="${DS3_HOIST_DISPATCH:-1}" \
        DS3_HOIST_SEGMENT="${DS3_HOIST_SEGMENT:-0}" DS3_STORE_NONE="${DS3_STORE_NONE:-1}" \
        DS3_LOAD_DONT_CARE="${DS3_LOAD_DONT_CARE:-0}"
    echo "Render passes: empty passes skipped $DS3_SKIP_EMPTY_PASS, dispatches hoisted $DS3_HOIST_DISPATCH, prepass segments $DS3_HOIST_SEGMENT (DS3_SKIP_EMPTY_PASS, DS3_HOIST_DISPATCH, DS3_HOIST_SEGMENT); read-only depth/stencil not stored $DS3_STORE_NONE, overwritten colour not loaded $DS3_LOAD_DONT_CARE (DS3_STORE_NONE, DS3_LOAD_DONT_CARE)"
    # Stage 2: a DMA copy from a render target's memory over another image of the same layout is an image
    # copy, not a write-back, a buffer copy and an upload at the next use (DS3_DMA_IMAGE_COPY, vk_rasterizer.cpp;
    # the likely route of the two 720p targets DS3 refreshes every frame: the "Image refreshes:" line now names
    # what wrote them).
    export DS3_DMA_IMAGE_COPY="${DS3_DMA_IMAGE_COPY:-1}"
    echo "DMA image copies: $DS3_DMA_IMAGE_COPY (DS3_DMA_IMAGE_COPY)"
    # Stage 2: the hot page set (region_manager.h: 256 KiB windows that take write faults 3 frames in a row stay
    # writable and are uploaded once per epoch) holds 32 MiB instead of 8: DS3 filled 8 MiB and refused ~17
    # windows a second, while ~1,100 faults a second came from one store (the pool allocator's free at
    # 0x7adff0 writing its link into per-frame GPU data). BB_HOT_PAGES_MB=8: as before.
    # 0225: 256 MiB, hot after 1 frame of faults (BB_HOT_STREAK), kept 60 s (BB_HOT_PERIOD_S). The 1% lows of both
    # phones came from write-protection ping-pong: the GPU thread revoked writes on pages the game wrote every frame,
    # the game's next store faulted and the handler opened them again, and the two sides' mprotect calls contended
    # in the kernel (the same ~50 calls took 30-80 ms on a hitch frame instead of ~1 ms; 0224's split: lock wait
    # ~0, mprotect itself). 3-minute walks from orig_1125 (q48): the Thor's protect hitches 52 -> 0, 1% low 27.7 ->
    # 30.5 fps, protect calls 1402 -> 126/s, ~142 MiB hot, the same mean; the S10's 68 -> 44 hitches, 1% low
    # 12.9 -> 14.1, mean 24.3 -> 27.4 fps. Hot pages are uploaded again each epoch, so the picture is the same.
    # DS3 port (0267): whether the cap and the period were set by hand; the Memory profile below may change these
    # defaults (high: 128 MiB, 20 s).
    ds3_hot_mb_hand=${BB_HOT_PAGES_MB+x}; ds3_hot_period_hand=${BB_HOT_PERIOD_S+x}
    export BB_HOT_PAGES_MB="${BB_HOT_PAGES_MB:-256}" BB_HOT_STREAK="${BB_HOT_STREAK:-1}" BB_HOT_PERIOD_S="${BB_HOT_PERIOD_S:-60}"
    echo "Hot pages: cap $BB_HOT_PAGES_MB MiB (BB_HOT_PAGES_MB), hot after $BB_HOT_STREAK frame(s) (BB_HOT_STREAK), kept $BB_HOT_PERIOD_S s (BB_HOT_PERIOD_S)"
fi
# DS3 port (0156): the settings the device tests chose, for Dark Souls III, where the variable is not set
# (bionic-local.sh and the environment win): its buffer copy shader replaced by the renderer's own copies
# (DS3_COPY_SHADER_HLE), hole lookups of guest copies in 128 KiB data runs (DS3_HOLE_DATA_RUN_KB), the copy
# compute shaders 12b159b3 and dbb5dd3e recorded as buffer copies and a pattern fill (DS3_COPY_HLE2=1, 0184:
# about -1 ms on the Thor; the same code on every device; level 2 is never a default), no sub-pixel jitter
# (BB_JITTER=0, 0198), the full-screen motion blur off (DS3_MOTION_BLUR=0, 0199: 32.2 -> 38.3 fps walking on the
# Thor; the CTRL menu's ctrl-settings.sh always sets it, so this is for starts without that file), depth of field
# off (DS3_Q_DOF=0, 0202; likewise always set by the CTRL menu), the 1080p depth-only pass's draws that change
# nothing left out (DS3_DEPTH1080=exact, 0216), and on an
# Adreno 7xx the frame rate unlock (DS3_FPS_UNLOCK; the runtime applies it before any Vulkan device exists, so
# the GPU is named here: the kernel's kgsl node, else the SoC model; not identified: no unlock). The renderer
# picks its own two by its Vulkan device when BB_DS3_DEVICE_DEFAULTS=1 (vk_instance.h): view format lists on
# an Adreno 7xx (BB_IMAGE_FORMAT_LIST=2), constant buffers as uniform blocks on an Adreno 6xx (BB_CBUF_UBO=1).
if [ "$game_kind" = ds3 ]; then
    ds3_defaults=
    ds3_default() {
        eval "ds3_now=\${$1:-}"
        if [ -n "$ds3_now" ]; then
            ds3_defaults="$ds3_defaults $1=$ds3_now (set by hand);"
        else
            export "$1=$2"
            ds3_defaults="$ds3_defaults $1=$2;"
        fi
    }
    ds3_default DS3_COPY_SHADER_HLE 1
    ds3_default DS3_HOLE_DATA_RUN_KB 128
    ds3_default DS3_COPY_HLE2 1
    # 0198: no sub-pixel jitter (BB_JITTER=0). The temporal upscaler (FSR 3.1 / GSR 2) is Bloodborne's: it runs
    # before that game's post-processing shader (cs 9a9cf8a9), which Dark Souls III never dispatches, so it never
    # runs here. Its jitter still did: every geometry draw with the depth of the last 5-target G-buffer pass got
    # the frame's Halton offset (up to half a scene pixel; 1.5 screen pixels at 640x360), with nothing to
    # resolve it. ds3_jitter=1 in bbport.ini: as before.
    if [ "$(setting ds3_jitter)" = 1 ] && [ -z "${BB_JITTER:-}" ]; then
        ds3_defaults="$ds3_defaults BB_JITTER not set (ds3_jitter=1: jittered as before 0198);"
    else
        ds3_default BB_JITTER 0
    fi
    # 0199: the full-screen motion blur (0197) off unless the CTRL menu or a test set it.
    if [ -n "${DS3_MOTION_BLUR:-}" ]; then
        case " ${DS3_CTRL_SET:-} " in
            *" DS3_MOTION_BLUR=$DS3_MOTION_BLUR "*) ds3_defaults="$ds3_defaults DS3_MOTION_BLUR=$DS3_MOTION_BLUR (CTRL menu);" ;;
            *) ds3_defaults="$ds3_defaults DS3_MOTION_BLUR=$DS3_MOTION_BLUR (set by hand);" ;;
        esac
    else
        export DS3_MOTION_BLUR=0
        ds3_defaults="$ds3_defaults DS3_MOTION_BLUR=0;"
    fi
    # 0202: depth of field off (the game's own level 0, 0201: DS3_Q_DOF; -0.67 ms at the heavy view on the Thor)
    # unless the CTRL menu (which always sets it) or a test set it.
    if [ -n "${DS3_Q_DOF:-}" ]; then
        case " ${DS3_CTRL_SET:-} " in
            *" DS3_Q_DOF=$DS3_Q_DOF "*) ds3_defaults="$ds3_defaults DS3_Q_DOF=$DS3_Q_DOF (CTRL menu);" ;;
            *) ds3_defaults="$ds3_defaults DS3_Q_DOF=$DS3_Q_DOF (set by hand);" ;;
        esac
    else
        export DS3_Q_DOF=0
        ds3_defaults="$ds3_defaults DS3_Q_DOF=0;"
    fi
    # 0262: Anti-aliasing, the CTRL menu's Graphics quality row (ctrl-settings.sh always exports DS3_AA_MODE, with
    # DS3_Q_AA to match): game, the game's own pass at its level (DS3_Q_AA; unset: High); fxaa, our FXAA 3.11 drawn in
    # place of that pass (libbbgpu, vk_ds3_fxaa.h), which needs the pass to run; off, the game's level 0. The mode
    # decides the level: off sets DS3_Q_AA=0, game and fxaa drop a DS3_Q_AA of 0 (the game's own level), except a
    # level set by hand (bionic-local.sh, the environment) when the mode was not: then the level wins (0 is off,
    # another level the game's own). DS3_AA_MODE unset (a start without the menu's file): the level as it is. The
    # renderer follows the menu's later changes (DS3_CTRL_LIVE). DS3_FXAA_SUBPIX, DS3_FXAA_EDGE, DS3_FXAA_EDGE_MIN,
    # DS3_FXAA_PRESET: tests (the renderer's "FXAA:" line).
    ds3_aa=${DS3_AA_MODE:-game}
    ds3_aa_note=
    case $ds3_aa in
        game|fxaa|off) ;;
        *) ds3_aa_note="; DS3_AA_MODE=$ds3_aa is not game, fxaa or off: game"; ds3_aa=game ;;
    esac
    if [ -z "${DS3_AA_MODE:-}" ]; then
        ds3_aa_from=default
    else
        case " ${DS3_CTRL_SET:-} " in
            *" DS3_AA_MODE=$DS3_AA_MODE "*) ds3_aa_from="CTRL menu" ;;
            *) ds3_aa_from="set by hand" ;;
        esac
    fi
    ds3_aa_level=${DS3_Q_AA:-}
    ds3_aa_level_wins=0
    if [ -n "$ds3_aa_level" ] && [ "$ds3_aa_from" != "set by hand" ]; then
        case " ${DS3_CTRL_SET:-} " in
            *" DS3_Q_AA=$ds3_aa_level "*) ;;
            *) ds3_aa_level_wins=1 ;;
        esac
    fi
    if [ "$ds3_aa_from" = default ]; then
        [ "$ds3_aa_level" != 0 ] || ds3_aa=off
    elif [ "$ds3_aa" = off ]; then
        if [ "$ds3_aa_level_wins" = 1 ] && [ "$ds3_aa_level" != 0 ]; then
            ds3_aa=game
            ds3_aa_note="$ds3_aa_note; DS3_Q_AA=$ds3_aa_level set by hand wins: the game's own at that level"
        else
            export DS3_Q_AA=0
        fi
    elif [ "$ds3_aa_level" = 0 ]; then
        if [ "$ds3_aa_level_wins" = 1 ]; then
            ds3_aa=off
            ds3_aa_note="$ds3_aa_note; DS3_Q_AA=0 set by hand wins: none"
        else
            unset DS3_Q_AA
            ds3_aa_note="$ds3_aa_note; DS3_Q_AA=0 dropped: the game's pass runs at its own level"
        fi
    fi
    export DS3_AA_MODE=$ds3_aa
    echo "Antialiasing: $ds3_aa ($ds3_aa_from$ds3_aa_note; the game's level DS3_Q_AA=${DS3_Q_AA:-its own})"
    # 0216: the 1080p depth-only pass's draws that change nothing left out (DS3_DEPTH1080=exact, 0212; the Thor at
    # the heavy view, q36: GPU busy 37.63 -> 37.29 ms, 25.75 -> 25.95 fps, the HUD fine on a walk; its log is on with
    # it, a "Depth1080:" verdict every 600 frames). Not with BB_OCCLUSION_QUERIES=1: the boxes then feed the game's
    # translated queries (the renderer keeps them anyway when the queries are translated).
    if [ "${BB_OCCLUSION_QUERIES:-0}" = 1 ] && [ -z "${DS3_DEPTH1080:-}" ]; then
        ds3_defaults="$ds3_defaults DS3_DEPTH1080 not set (BB_OCCLUSION_QUERIES=1: the boxes feed the queries);"
    else
        ds3_default DS3_DEPTH1080 exact
    fi
    # 0217: the view upscalers (FSR 1, Sharpen) through render passes (DS3_UPSCALE_FRAG=1, 0214): the same picture,
    # written as a colour attachment, which keeps the back buffer's compression. q38 at the heavy view, 640x360: the Thor
    # FSR 1 1.175 -> 0.805 ms; the S10 FSR 1 5.95 -> 3.13 ms, Sharpen 1.65 -> 0.85 ms. DS3_UPSCALE_FRAG=0: the compute path.
    ds3_default DS3_UPSCALE_FRAG 1
    # DS3 port (0422): the frame-rate unlock's Auto is the performance preset's (ds3_p_unlock: 0480: off in every preset;
    # 0422 to 0479 on for medium and high; before 0422, on an Adreno 7xx only, which Auto still gives). The menu's ctrl_fps_unlock (1 or
    # 0, on any GPU) is read here too, for a start without the app's ctrl-settings.sh (which exports it).
    ds3_unlock_key=$(setting ctrl_fps_unlock)
    if [ -n "${DS3_FPS_UNLOCK:-}" ]; then
        case " ${DS3_CTRL_SET:-} " in
            *" DS3_FPS_UNLOCK=$DS3_FPS_UNLOCK "*) ds3_defaults="$ds3_defaults DS3_FPS_UNLOCK=$DS3_FPS_UNLOCK (CTRL menu);" ;;
            *) ds3_defaults="$ds3_defaults DS3_FPS_UNLOCK=$DS3_FPS_UNLOCK (set by hand);" ;;
        esac
    elif [ -n "${DS3_FPS_UNLOCK+x}" ]; then
        # 0422: set by hand but empty (bionic-local.sh, the environment): off, over the menu's key and the preset.
        ds3_defaults="$ds3_defaults DS3_FPS_UNLOCK off (set by hand, empty);"
    elif [ "$ds3_unlock_key" = 1 ]; then
        export DS3_FPS_UNLOCK=1
        ds3_defaults="$ds3_defaults DS3_FPS_UNLOCK=1 (CTRL menu: ctrl_fps_unlock=1);"
    elif [ "$ds3_unlock_key" = 0 ]; then
        ds3_defaults="$ds3_defaults DS3_FPS_UNLOCK off (CTRL menu: ctrl_fps_unlock=0);"
    elif [ "$ds3_p_unlock" = 1 ]; then
        export DS3_FPS_UNLOCK=1
        ds3_defaults="$ds3_defaults DS3_FPS_UNLOCK=1 (performance preset $ds3_preset: $ds3_preset_how);"
    else
        ds3_defaults="$ds3_defaults DS3_FPS_UNLOCK off (performance preset $ds3_preset: $ds3_preset_how);"
    fi
    # DS3 port (0416): the generated LODs' memory budget (0221, 0318) moved below the Mesh simplification Auto, which
    # may turn the levels on.
    # DS3 port (0239): the CTRL menu's next-start options, from their bbport.ini keys (1 / 0, full / fast / fastest;
    # missing or auto: the default below):
    #   ctrl_cluster_cull      Cluster culling: DS3_CLUSTER_CULL=1 (0226), and while the cull runs (from here or set
    #                          by hand) DS3_CLUSTER_CULL_GAP=30, DS3_CLUSTER_CULL_PROPS_WHOLE=1 (0234) and
    #                          DS3_CLUSTER_CULL_SPLIT=1024;
    #   ctrl_temporal_dynmask  Temporal: sharp moving objects: DS3_TEMPORAL_DYNMASK=1 (0236), and while it is on
    #                          DS3_TEMPORAL_DYNMASK_STENCIL=09:08 (0237: DS3's own stencil marking of characters,
    #                          weapons and moving objects); only GSR 2 (the temporal upscaler) reads them;
    #   ctrl_gsr2_res          GSR 2 resolution: full (accumulate at the display size), fast (DS3_GSR2_SCALE=720, 0233)
    #                          or fastest (0243: DS3_GSR2_SCALE=540, GSR 2 at 960x540);
    #   ctrl_cpu_tuning        CPU tuning (0235): BB_SEMA_FAST=1, BB_LITTLE_THREADS=FMOD,Havok,MOMain,Nexus and
    #                          BB_BIG_THREADS=main,bb:DrawRec,shadPS4:GpuComm,GXRender,GXWorker.
    #   ctrl_cap_lean          Power saving at 30 fps cap (0410): BB_CAP_LEAN=auto (0401/0404's lean set while the
    #                          frame limit is 30 or lower); 0 leaves BB_CAP_LEAN unset (off).
    #   ctrl_foliage           Foliage (0413): full (nothing), reduced (DS3_FOLIAGE=1) or off (DS3_FOLIAGE=2); auto by
    #                          GPU class: reduced on an Adreno 6xx or older, full elsewhere.
    #   ctrl_perf_preset       Performance preset (0422): auto, low, medium or high (the GPU class block above); the Autos
    #                          of ctrl_gsr2_res, ctrl_lod_gen, ctrl_foliage, ctrl_fps_unlock, ds3_scene_res and ds3_upscaler
    #                          are its values.
    # A variable already set, even empty (bionic-local.sh or the environment), wins over the key and the default, each
    # on its own (DS3_CLUSTER_CULL=0 turns the cull off; DS3_CLUSTER_CULL_GAP=8 changes only the gap).
    # Measured 2026-11-28 (the DS3 repo's DECISIONS.md, q69-q74): the cull with these settings, the Thor at 720p G-buffer
    # -2.1 ms (+5-6% fps), the S10 GPU -2.8 to -3.5 ms, pixel-exact by design, a 10-minute Thor soak passed; the mask
    # removes the characters' smearing at no measurable cost; GSR 2 at 720 lines: the Thor 1.72 -> 1.00 ms, the S10
    # 7.9 -> 4.4 ms, softer; CPU tuning: the S10 +3% at a GPU-bound view, its test at a CPU-bound view pending.
    # The defaults, the one place to change them: a line per GPU class (ds3_class above; 0416: 6, the Adreno 6xx class,
    # the Galaxy S10's Adreno 640 among them; 7 an Adreno 7xx; 8 and other: any other or unidentified GPU, the old
    # "other" line). Each start writes them to ctrl-defaults.state, from which the app's CTRL menu shows which choice
    # is the default (CtrlSettings.defaults). 0416's columns (the DS3 repo's DECISIONS, issue #8):
    #   ds3_def_cull_more  DS3_CLUSTER_CULL_MORE=1 while the cull runs (0272; q147: the S10 -1.35 ms GPU at the vista)
    #   ds3_def_lod_gen    Mesh simplification's Auto (ctrl_lod_gen missing or auto): on = generated levels drawn
    #                      (DS3_LOD_GEN=1) at ds3_def_lod_gen_px with characters (ds3_def_lod_gen_chars); the owner
    #                      approved them for the S10 class 2026-11-30 after q165s (-1.0 ms GPU at the vista at 3 px) and
    #                      q170 (-3.5 ms at the heavy view, 128 MB held). 0416b: on only with the memory profile standard
    #                      or high (below: measured on an 8 GB phone only)
    #   ds3_def_lod_cull   DS3_LOD_CULL=1 (0317): levels drawn (by Auto, the menu or by hand) go under the cluster cull
    #   ds3_def_foliage    Foliage's Auto (0413's ctrl_foliage): full on every class (0416b: the 2026-12-02 decision;
    #                      q246s: Off saves 3.25 ms of G-buffer with the levels off, nothing with them on)
    # DS3 port (0422): the GSR 2 resolution, Mesh simplification (levels, px, characters), LOD cull and Foliage columns
    # moved to the performance preset (ds3_preset_values, the GPU class block above); what is left here is not a
    # trade-off of picture for frame time.
    # Exact fixes and switches that are the same on every GPU (no visual cost): the cluster cull, GSR 2's sharp moving
    # objects, power saving at a 30 fps cap.
    ds3_def_cull=1 ds3_def_dynmask=1 ds3_def_lean=1
    # Pending per-family verification (no visual cost either, but measured on some GPU families only; each joins the
    # shared line above once its other families are verified, never the preset): CPU tuning (0240: on outside Adreno 7xx,
    # the S10 is CPU-bound, +5.5% at a CPU-bound view, +3% at a GPU-bound one; the Thor keeps it off until measured
    # there), the cull on more shaders (0272: Adreno 6xx and 7xx; unmeasured on any other GPU), and outside this table:
    # the copy destinations as shadows (0419, DS3_COPY_DEST_IMAGE=1 on an Adreno 7xx only, below, until the S10's verify
    # run), the image format list (the renderer's BB_IMAGE_FORMAT_LIST, BB_DS3_DEVICE_DEFAULTS: Adreno 7xx) and the
    # pre-rotation (BB_PRESENT_PREROTATE: off; an S10 candidate).
    case $ds3_class in
        7) ds3_def_cpu=0 ds3_def_cull_more=1 ;;
        6) ds3_def_cpu=1 ds3_def_cull_more=1 ;;
        *) ds3_def_cpu=1 ds3_def_cull_more=0 ;;
    esac
    # The performance preset's trade-offs (0422; GSR 2 fast on low: q251s, the S10 at the vista, ordered pairs: GSR 2's
    # upscale 7.56 -> 4.24 ms, net GPU -3.5 ms, 16.9 -> 18.1 fps).
    ds3_def_gsr2=$ds3_p_gsr2 ds3_def_lod_gen=$ds3_p_lod_gen ds3_def_lod_gen_px=$ds3_p_lod_gen_px
    ds3_def_lod_gen_chars=$ds3_p_lod_gen_chars ds3_def_lod_cull=$ds3_p_lod_cull ds3_def_foliage=$ds3_p_foliage
    ds3_foliage_how="performance preset $ds3_preset"
    # DS3 port (0250): what the Memory profile's Auto is on this phone (the CTRL menu's Advanced section, below), by
    # its RAM, not its GPU: the settings it holds protect memory. MemTotal from 11000 MB high (a 12 GB phone reports
    # ~11.2 GB), from 7000 MB standard (8 GB phones), else low (6 GB and less); standard when /proc/meminfo cannot be
    # read (meminfo_mb says 0).
    ds3_mem_mb=$(meminfo_mb MemTotal)
    ds3_mem_tenths=$(( (ds3_mem_mb * 10 + 512) / 1024 ))
    ds3_mem_how="MemTotal $((ds3_mem_tenths / 10)).$((ds3_mem_tenths % 10)) GB"
    if [ "$ds3_mem_mb" -ge 11000 ]; then
        ds3_def_memory=high
    elif [ "$ds3_mem_mb" -ge 7000 ]; then
        ds3_def_memory=standard
    elif [ "$ds3_mem_mb" -gt 0 ]; then
        ds3_def_memory=low
    else
        ds3_def_memory=standard; ds3_mem_how="MemTotal not readable"
    fi
    # DS3 port (0416b, the 0416 review's S2): Mesh simplification's Auto raises the LOD budget to 128 MB (0318), which
    # was measured on an 8 GB phone only (q170, q186s). So on the memory profile low (chosen in the menu, or Auto by
    # the RAM) Auto leaves the levels off until a 6 GB phone is measured.
    ds3_mem_eff=$(setting ctrl_memory_profile)
    case $ds3_mem_eff in
        low|standard|high) ds3_mem_eff_from="CTRL menu" ;;
        *) ds3_mem_eff=$ds3_def_memory; ds3_mem_eff_from="auto: $ds3_mem_how" ;;
    esac
    ds3_lod_gen_why=
    if [ "$ds3_def_lod_gen" = on ] && [ "$ds3_mem_eff" = low ]; then
        ds3_def_lod_gen=off
        ds3_lod_gen_why="memory profile low ($ds3_mem_eff_from): the levels' 128 MB were measured on 8 GB only"
    fi
    [ "$ds3_def_lod_gen" = on ] || { ds3_def_lod_gen_px=; ds3_def_lod_gen_chars=; }
    # DS3 port (0422): every preset's Autos for ctrl-defaults.state (a line each, ctrl_preset_<name>=field:value,...), so
    # the menu shows what each Auto means for the preset picked in it before the next start; the levels with the same
    # memory rule as above. The active preset's values are put back after the loop.
    ds3_preset_rows=
    for ds3_p in low medium high other; do
        ds3_preset_values "$ds3_p"
        if [ "$ds3_p_lod_gen" = on ] && [ "$ds3_mem_eff" = low ]; then ds3_p_lod_gen=off; fi
        [ "$ds3_p_lod_gen" = on ] || { ds3_p_lod_gen_px=; ds3_p_lod_gen_chars=; }
        ds3_preset_rows="$ds3_preset_rows ctrl_preset_$ds3_p=scene:$ds3_p_scene,upscaler:$ds3_p_upscaler,gsr2_res:$ds3_p_gsr2,unlock:$ds3_p_unlock,lod_gen:$ds3_p_lod_gen,lod_gen_px:$ds3_p_lod_gen_px,lod_gen_chars:$ds3_p_lod_gen_chars,foliage:$ds3_p_foliage"
    done
    ds3_preset_values "$ds3_preset"
    # 0416b: ctrl-defaults.state is written after Mesh simplification's Auto below (its resolved values).
    # ds3_choice KEY DEFAULT VALUES...: ds3_on = the key's value when it is one of VALUES (ds3_from "CTRL menu"), else
    # DEFAULT (ds3_from "default").
    ds3_choice() {
        ds3_value=$(setting "$1"); ds3_on=$2; ds3_from=default; ds3_set_text=; shift 2
        for ds3_allowed in "$@"; do
            if [ "$ds3_value" = "$ds3_allowed" ]; then ds3_on=$ds3_value; ds3_from="CTRL menu"; fi
        done
        # DS3 port (0241): always 0. Under set -e a call whose loop ended on a failed test ([ ] && ...) returned 1
        # and ended the script: 0239/0240 never started the game when a CTRL key was unset.
        return 0
    }
    # ds3_set NAME VALUE: exports NAME=VALUE unless NAME is set (even empty: then its own value is exported); both
    # noted in ds3_set_text.
    ds3_set() {
        if eval "[ -n \"\${$1+x}\" ]"; then
            export "$1"
            eval "ds3_set_text=\"\$ds3_set_text $1=\${$1} (set by hand)\""
        else
            export "$1=$2"
            ds3_set_text="$ds3_set_text $1=$2"
        fi
    }
    ds3_choice ctrl_cluster_cull "$ds3_def_cull" 1 0
    if [ -n "${DS3_CLUSTER_CULL+x}" ]; then
        export DS3_CLUSTER_CULL; ds3_from="DS3_CLUSTER_CULL=$DS3_CLUSTER_CULL set by hand"
    elif [ "$ds3_on" = 1 ]; then
        export DS3_CLUSTER_CULL=1; ds3_set_text=" DS3_CLUSTER_CULL=1"
    fi
    case ${DS3_CLUSTER_CULL:-0} in
        1|3) ds3_set DS3_CLUSTER_CULL_GAP 30; ds3_set DS3_CLUSTER_CULL_PROPS_WHOLE 1; ds3_set DS3_CLUSTER_CULL_SPLIT 1024
             # DS3 port (0272): the cull on more static shaders (0269-0271, DS3_CLUSTER_CULL_MORE) on by default on an
             # Adreno 7xx: the Thor at native 720p, G-buffer -0.45..-0.6 ms at the vista, -0.3 at the heavy view, every
             # layout as decoded, pictures within the noise floor (the DS3 repo's DECISIONS.md, q144-q146 and the full
             # benchmark of 0271); reviewed twice. 0416: the class table's ds3_def_cull_more, on for the Adreno 6xx
             # class too (q147: the S10 -1.35 ms of GPU at the vista, pictures at the noise floor).
             if [ "$ds3_def_cull_more" = 1 ]; then ds3_set DS3_CLUSTER_CULL_MORE 1; fi
             ds3_ctrl_line="cluster culling on ($ds3_from;$ds3_set_text; GPU class $ds3_class)" ;;
        *) ds3_ctrl_line="cluster culling off ($ds3_from)" ;;
    esac
    # DS3 port (0416, issue #8): Mesh simplification's Auto (the CTRL menu's ctrl_lod_gen missing or auto; the app
    # exports DS3_LOD_GEN itself for a level the menu names, and nothing for Off). A DS3_LOD_GEN set by hand or by the
    # menu (even empty) wins, and so does a level saved in bbport.ini (0..3, Off included). Auto on (the class table):
    # DS3_LOD_GEN=1 at ds3_def_lod_gen_px with characters, each of the three set by hand winning on its own; and on
    # the class whose table says so, DS3_LOD_CULL=1 (0317) while levels are drawn under the cluster cull.
    ds3_lodgen_key=$(setting ctrl_lod_gen)
    ds3_set_text=
    if [ -n "${DS3_LOD_GEN+x}" ]; then
        case " ${DS3_CTRL_SET:-} " in
            *" DS3_LOD_GEN=$DS3_LOD_GEN "*) ds3_lodgen_from="CTRL menu" ;;
            *) ds3_lodgen_from="set by hand" ;;
        esac
        ds3_ctrl_line="$ds3_ctrl_line; mesh simplification DS3_LOD_GEN=$DS3_LOD_GEN ($ds3_lodgen_from)"
    else
        case $ds3_lodgen_key in
            0) ds3_ctrl_line="$ds3_ctrl_line; mesh simplification off (CTRL menu: ctrl_lod_gen=0)" ;;
            1|2|3) ds3_ctrl_line="$ds3_ctrl_line; mesh simplification off (level $ds3_lodgen_key saved in bbport.ini, not exported: no ctrl-settings.sh)" ;;
            *) if [ "$ds3_def_lod_gen" = on ]; then
                   ds3_set DS3_LOD_GEN 1; ds3_set DS3_LOD_GEN_PX "$ds3_def_lod_gen_px"
                   ds3_set DS3_LOD_GEN_CHARACTERS "$ds3_def_lod_gen_chars"
                   # 0416b (the review's S1): the menu's Mesh simplification memory applies under Auto too, from the
                   # start (the app exports it only with a level; the live file carries it under Auto).
                   ds3_lodgen_mb=$(setting ctrl_lod_gen_mb)
                   case $ds3_lodgen_mb in 16|32|64|128|256) ds3_set DS3_LOD_GEN_MB "$ds3_lodgen_mb" ;; esac
                   # What this start's Auto drew, for ctrl-defaults.state (values set by hand included).
                   ds3_def_lod_gen_px=${DS3_LOD_GEN_PX:-$ds3_def_lod_gen_px}
                   ds3_def_lod_gen_chars=${DS3_LOD_GEN_CHARACTERS:-$ds3_def_lod_gen_chars}
                   ds3_ctrl_line="$ds3_ctrl_line; mesh simplification on (default, performance preset $ds3_preset;$ds3_set_text)"
               else
                   ds3_ctrl_line="$ds3_ctrl_line; mesh simplification off (default, performance preset $ds3_preset${ds3_lod_gen_why:+: $ds3_lod_gen_why})"
               fi ;;
        esac
    fi
    if [ "${DS3_LOD_GEN:-0}" = 1 ] && [ "$ds3_def_lod_cull" = 1 ]; then
        case ${DS3_CLUSTER_CULL:-0} in
            1|3) ds3_set_text=; ds3_set DS3_LOD_CULL 1
                 ds3_ctrl_line="$ds3_ctrl_line; levels under the cluster cull (0317;$ds3_set_text)" ;;
        esac
    fi
    # DS3 port (0221): the generated LODs' memory budget (DS3_LOD_GEN_MB; the CTRL menu's Automatic): 64 MB on an
    # Adreno 7xx, 32 MB on other GPUs (Adreno 6xx), for the cluster cull's clusters alone.
    # DS3 port (0318): 128 MB on any GPU while generated levels are made (DS3_LOD_GEN=1|2, from here or the CTRL
    # menu): the levels with the clusters need ~84 MB at the High Wall vista on the Thor at 1 px and 57-72 MB on the
    # S10 at 3 px (DS3 repo DECISIONS 0317, q164u/q165s/q166t); at 64 MB the Thor evicted ~1,230 meshes a 600-frame
    # window and lost ~0.9 ms of GPU time to draws whose levels were not ready. (0416: moved here, after the Auto above.)
    # DS3 port (0423): 256 MB while levels are made on the memory profiles standard and high (8 GB phones and more,
    # Auto by the RAM or picked in the menu), on any GPU and preset: in the S10's Firelink walk with the level store
    # (0417) 128 MB evicted ~890 meshes for room and 256 MB none, with half the store reads and fewer long frames
    # (DS3 repo DECISIONS 2026-12-05, q276s). 128 MB stays on the memory profile low.
    if [ -z "${DS3_LOD_GEN_MB:-}" ]; then
        if [ -n "${DS3_LOD_GEN:-}" ] && [ "${DS3_LOD_GEN}" != 0 ]; then
            case ${ds3_mem_eff:-standard} in standard|high) export DS3_LOD_GEN_MB=256 ;; *) export DS3_LOD_GEN_MB=128 ;; esac
        elif [ "$ds3_family" = 7 ]; then export DS3_LOD_GEN_MB=64; else export DS3_LOD_GEN_MB=32; fi
    fi
    # The defaults for the app's CTRL menu (CtrlSettings.defaults): 0416's ctrl_lod_gen_auto (on / off), _px and _chars,
    # what Mesh simplification's Auto does here (the app's live file follows it, CtrlSettings.writeLive); 0416b: after
    # the Auto, with its resolved values; a failed write is said (the menu would show the last start's).
    # 0422: first the performance preset's Auto for this GPU (ctrl_perf_preset_auto: low, medium, high or other), the
    # preset in effect (ctrl_perf_preset_active) and every preset's Autos (ctrl_preset_<name>); the lines after them are
    # the preset in effect's, as before.
    # shellcheck disable=SC2086
    if ! { printf 'ctrl_perf_preset_auto=%s\nctrl_perf_preset_active=%s\n' "$ds3_preset_auto" "$ds3_preset"
           printf '%s\n' $ds3_preset_rows
           printf 'ctrl_cluster_cull=%s\nctrl_temporal_dynmask=%s\nctrl_gsr2_res=%s\nctrl_cpu_tuning=%s\nctrl_memory_profile=%s\nctrl_cap_lean=%s\nctrl_foliage=%s\nctrl_lod_gen_auto=%s\nctrl_lod_gen_auto_px=%s\nctrl_lod_gen_auto_chars=%s\n' \
               "$ds3_def_cull" "$ds3_def_dynmask" "$ds3_def_gsr2" "$ds3_def_cpu" "$ds3_def_memory" "$ds3_def_lean" \
               "$ds3_def_foliage" "$ds3_def_lod_gen" "$ds3_def_lod_gen_px" "$ds3_def_lod_gen_chars"
         } 2>/dev/null > "$base/ctrl-defaults.state"; then
        echo "CTRL: ctrl-defaults.state could not be written: the menu shows the defaults of an earlier start"
    fi
    ds3_choice ctrl_temporal_dynmask "$ds3_def_dynmask" 1 0
    if [ -n "${DS3_TEMPORAL_DYNMASK+x}" ]; then
        export DS3_TEMPORAL_DYNMASK; ds3_from="DS3_TEMPORAL_DYNMASK=$DS3_TEMPORAL_DYNMASK set by hand"
    elif [ "$ds3_on" = 1 ]; then
        export DS3_TEMPORAL_DYNMASK=1; ds3_set_text=" DS3_TEMPORAL_DYNMASK=1"
    fi
    case ${DS3_TEMPORAL_DYNMASK:-0} in
        1*) ds3_set DS3_TEMPORAL_DYNMASK_STENCIL 09:08
            ds3_ctrl_line="$ds3_ctrl_line; sharp moving objects on ($ds3_from;$ds3_set_text; GSR 2 only)" ;;
        *) ds3_ctrl_line="$ds3_ctrl_line; sharp moving objects off ($ds3_from)" ;;
    esac
    # DS3 port (0243): fastest, GSR 2 at 540 lines then the stretch: the S10 3.0-3.3 ms a frame against 4.2-4.6 at
    # 720 lines and 7.9 at full size; softer still.
    ds3_choice ctrl_gsr2_res "$ds3_def_gsr2" full fast fastest
    if [ "$ds3_from" = default ]; then ds3_from="default, performance preset $ds3_preset"; fi # 0416, 0422
    if [ -n "${DS3_GSR2_SCALE+x}" ]; then
        export DS3_GSR2_SCALE
        ds3_ctrl_line="$ds3_ctrl_line; GSR 2 resolution DS3_GSR2_SCALE=$DS3_GSR2_SCALE (set by hand)"
    elif [ "$ds3_on" = fast ]; then
        export DS3_GSR2_SCALE=720
        ds3_ctrl_line="$ds3_ctrl_line; GSR 2 resolution fast ($ds3_from; DS3_GSR2_SCALE=720)"
    elif [ "$ds3_on" = fastest ]; then
        export DS3_GSR2_SCALE=540
        ds3_ctrl_line="$ds3_ctrl_line; GSR 2 resolution fastest ($ds3_from; DS3_GSR2_SCALE=540)"
    else
        ds3_ctrl_line="$ds3_ctrl_line; GSR 2 resolution full ($ds3_from; the display's size)"
    fi
    # DS3 port (0419): the copy shader's image-less destinations served by a private shadow image (0414 + 0418,
    # DS3_COPY_DEST_IMAGE=1) on by default on an Adreno 7xx: the Thor at native 720p, net GPU -1.2 ms at the first
    # area, -0.5 at the vista, -1.3 at the heaviest view, every texel as the copy wrote it, a soak with menus and
    # walks passed (the DS3 repo's DECISIONS.md, 2026-12-05, q264t/q268t/q269t; reviewed). Other GPUs (the S10) wait
    # for their own verify run. A value set by hand (even 0) wins.
    if [ "$ds3_family" = 7 ]; then
        ds3_set_text=; ds3_set DS3_COPY_DEST_IMAGE 1
        ds3_ctrl_line="$ds3_ctrl_line; copy destinations as shadows (Adreno 7xx;$ds3_set_text)"
    fi
    # DS3 port (0401): the cap lean set (BB_CAP_LEAN, after the "CTRL options:" line below). Which of its variables were
    # set by hand (bionic-local.sh, the environment; even empty) is noted here, before CPU tuning sets its defaults: a
    # value set by hand always wins over the set, CPU tuning's default does not.
    ds3_lean_vars="BB_DRAWPIPE_LAZY=1 DS3_CULL_MEMO=1 BB_SEMA_FAST=1 BB_COPYFILTER_BATCH=1 BB_NOTIFY_IF_WAITER=1 BB_VBLANK_IDLE=1 BB_WINDOW_IDLE=1 BB_NOSTATS_ALL=1 BB_PACER_NAP=1 BB_SPIN_NAP=1"
    ds3_lean_hand=" "
    for ds3_pair in $ds3_lean_vars; do
        if eval "[ -n \"\${${ds3_pair%%=*}+x}\" ]"; then ds3_lean_hand="$ds3_lean_hand${ds3_pair%%=*} "; fi
    done
    ds3_choice ctrl_cpu_tuning "$ds3_def_cpu" 1 0
    if [ "$ds3_on" = 1 ]; then
        ds3_set BB_SEMA_FAST 1
        ds3_set BB_LITTLE_THREADS FMOD,Havok,MOMain,Nexus
        ds3_set BB_BIG_THREADS main,bb:DrawRec,shadPS4:GpuComm,GXRender,GXWorker
        ds3_ctrl_line="$ds3_ctrl_line; CPU tuning on ($ds3_from;$ds3_set_text)"
    else
        for ds3_name in BB_LITTLE_THREADS BB_BIG_THREADS; do
            if eval "[ -n \"\${$ds3_name+x}\" ]"; then ds3_set "$ds3_name" ""; fi
        done
        # DS3 port (0454): the semaphore fast path (0235, BB_SEMA_FAST=1: a lock per semaphore, the same contract) on
        # by default on an Adreno 7xx even with CPU tuning off (its thread lists cost the Thor fps, q104; the fast path
        # alone does not): the Thor at its hard spot, main thread about -0.8 ms CPU a frame (the DS3 repo's DECISIONS,
        # 2026-12-06/07, q345t and the night A/B); Fable's code review found no defect
        # (docs/analysis/fable_review_sema_fast.md). A value set by hand (even empty: off) wins.
        if [ "$ds3_family" = 7 ]; then
            ds3_set BB_SEMA_FAST 1
        elif eval "[ -n \"\${BB_SEMA_FAST+x}\" ]"; then
            ds3_set BB_SEMA_FAST ""
        fi
        ds3_ctrl_line="$ds3_ctrl_line; CPU tuning off ($ds3_from${ds3_set_text:+;$ds3_set_text})"
    fi
    # DS3 port (0410; the owner, 2026-12-02: "leave it on, just have an option in ctrl menu to turn it off"): Power
    # saving at 30 fps cap, the CTRL menu's Advanced option for 0401/0404's lean set. On by default on every GPU
    # (BB_CAP_LEAN=auto: on only while the frame limit is 30 or lower). Measured on the Thor (the DS3 repo's DECISIONS,
    # q219t, q221t): -4.4 C / -0.8 W at the vista, -3.1 C over the bench suite, 1% low 27.8 -> 27.0-27.5 over the
    # suite; the S10: threads cut, no fps or heat change (q223s, q224s). BB_CAP_LEAN set by hand (even empty) wins;
    # tests that want it off set BB_CAP_LEAN=0.
    ds3_choice ctrl_cap_lean "$ds3_def_lean" 1 0
    if [ -n "${BB_CAP_LEAN+x}" ]; then
        ds3_ctrl_line="$ds3_ctrl_line; power saving at 30 fps cap: BB_CAP_LEAN=$BB_CAP_LEAN (set by hand)"
    elif [ "$ds3_on" = 1 ]; then
        export BB_CAP_LEAN=auto
        ds3_ctrl_line="$ds3_ctrl_line; power saving at 30 fps cap on ($ds3_from; BB_CAP_LEAN=auto)"
    else
        ds3_ctrl_line="$ds3_ctrl_line; power saving at 30 fps cap off ($ds3_from)"
    fi
    # DS3 port (0413; the owner, issue #29: "Foliage: Full / Reduced / Off" for every class, in the per-class Auto):
    # the Image section's Foliage, the game's alpha-tested bushes and shrubs (ps cdf0da35; vk_ds3_foliage.h). Reduced
    # (DS3_FOLIAGE=1) thins them beyond 10 m, Off (2) leaves them out; full exports nothing. Its statistics:
    # DS3_FOLIAGE_STATS=1 (off). The S10 at the vista
    # (the DS3 repo's q243s): about -3.4 ms of G-buffer with them left out. DS3_FOLIAGE set by hand (even empty) wins.
    ds3_choice ctrl_foliage "$ds3_def_foliage" full reduced off
    if [ -n "${DS3_FOLIAGE+x}" ]; then
        export DS3_FOLIAGE
        ds3_ctrl_line="$ds3_ctrl_line; foliage: DS3_FOLIAGE=$DS3_FOLIAGE (set by hand)"
    elif [ "$ds3_on" = reduced ]; then
        export DS3_FOLIAGE=1
        ds3_ctrl_line="$ds3_ctrl_line; foliage reduced ($ds3_from, $ds3_foliage_how; DS3_FOLIAGE=1)"
    elif [ "$ds3_on" = off ]; then
        export DS3_FOLIAGE=2
        ds3_ctrl_line="$ds3_ctrl_line; foliage off ($ds3_from; DS3_FOLIAGE=2)"
    else
        ds3_ctrl_line="$ds3_ctrl_line; foliage full ($ds3_from, $ds3_foliage_how)"
    fi
    # 0416b: the scene size and upscaler Autos (Dark Souls III's own scene size, above).
    if [ -n "$ds3_scene_auto" ]; then
        ds3_ctrl_line="$ds3_ctrl_line; $ds3_scene_auto (default, performance preset $ds3_preset; missing or auto in bbport.ini)"
    fi
    # 0422: which performance preset is in effect, and why, first.
    ds3_ctrl_line="performance preset $ds3_preset ($ds3_preset_how); $ds3_ctrl_line"
    echo "CTRL options: $ds3_ctrl_line"
    # DS3 port (0401, 0404; heat lane, issue #20; the DS3 repo's Fable heat review b2 / R1, without its idle-share rule):
    # BB_CAP_LEAN, the lean set at a frame cap, as defaults (a value set by hand wins).
    # 0404 narrowed the set to the "np" set, the one measured safe: lazy draw-pipe wakes, the cull memo, the fast
    # semaphores, the copy filter's batch, notifies only with a waiter, the vblank and window threads idle, no lock
    # statistics, the pacer and spin naps. Dropped from 0401's set: BB_CPU_PLACEMENT=cluster, BB_CPU_PRIME=0,
    # BB_LITTLE_THREADS=Nexus, BB_PREP_WORKERS=0 and BB_VK_RECORD_THREADS=1. Why (the DS3 repo's q209t, q212t, q215t):
    # the placement deepened the largest streaming stall 2-4x, and the prep-worker and recorder cuts cost 1% lows.
    # q216t/q217t: the np set gives -2.5 C / -0.4 W in the stand with the walk's lows unchanged (worst 5-s p99 131-149 ms
    # against 106-159 ms without it; with the placement 156-440 ms). q207t's full set was about -4 C / -0.6 W.
    # The placement is still there through its own switches (BB_CPU_PLACEMENT, BB_CPU_PRIME), set by hand.
    #   unset, empty or 0  off: nothing is set (the same program as before 0401)
    #   1                  on
    #   auto               on when the frame limit at start is 30 or lower (0404: no CPU tier condition; it only
    #                      existed for the placement)
    # The frame limit: with DS3_FPS_UNLOCK=1, the present thread's BB_FPS_LIMIT (fps_limit; 0: none); without the unlock,
    # the game's own frame pacer, 30 (the base PS4 mode), whatever fps_limit is.
    # Decided once, at start. fps_limit and ctrl_fps_unlock change only at the next start (the CTRL menu says so; the
    # present thread reads BB_FPS_LIMIT once, the unlock is a data write at load), so the limit cannot change during a
    # session and the set stays right for the session. What it does not follow: frames that fall under the cap in
    # heavy views, where the lean set may cost the 1% low; review b2's live rule (GPU-thread idle
    # share with hysteresis) is not built.
    if [ "${DS3_FPS_UNLOCK:-}" = 1 ]; then
        case ${BB_FPS_LIMIT:-0} in
            ''|*[!0-9]*|0) ds3_lean_limit=none ;;
            *) ds3_lean_limit=$BB_FPS_LIMIT ;;
        esac
        ds3_lean_from="fps_limit with DS3_FPS_UNLOCK=1"
    else
        ds3_lean_limit=30; ds3_lean_from="the game's own pacer: DS3_FPS_UNLOCK off"
    fi
    ds3_lean_on=0; ds3_lean_why=
    case ${BB_CAP_LEAN:-} in
        1) ds3_lean_on=1 ;;
        auto)
            if [ "$ds3_lean_limit" != none ] && [ "$ds3_lean_limit" -le 30 ]; then
                ds3_lean_on=1
            else
                ds3_lean_why="auto needs a frame limit of 30 or lower"
            fi ;;
        ''|0) ds3_lean_why="the default" ;;
        *) ds3_lean_why="BB_CAP_LEAN=$BB_CAP_LEAN is not 1, auto or 0" ;;
    esac
    ds3_lean_text=
    if [ "$ds3_lean_on" = 1 ]; then
        for ds3_pair in $ds3_lean_vars; do
            ds3_name=${ds3_pair%%=*}; ds3_v=${ds3_pair#*=}
            case $ds3_lean_hand in
                *" $ds3_name "*)
                    export "$ds3_name"
                    eval "ds3_lean_text=\"\$ds3_lean_text $ds3_name=\${$ds3_name} (set by hand)\"" ;;
                *)
                    eval "ds3_old=\${$ds3_name-}"
                    export "$ds3_name=$ds3_v"
                    if [ -n "$ds3_old" ] && [ "$ds3_old" != "$ds3_v" ]; then
                        ds3_lean_text="$ds3_lean_text $ds3_name=$ds3_v (over CPU tuning's $ds3_old)"
                    else
                        ds3_lean_text="$ds3_lean_text $ds3_name=$ds3_v"
                    fi ;;
            esac
        done
        ds3_lean_state=on
    else
        ds3_lean_text=" nothing set ($ds3_lean_why)"; ds3_lean_state=off
    fi
    echo "Cap lean: $ds3_lean_state (BB_CAP_LEAN=${BB_CAP_LEAN:-unset}, frame limit $ds3_lean_limit):$ds3_lean_text; the limit from $ds3_lean_from; for the session (the limit changes only at a start)"
    # DS3 port (0426): the lazy draw-pipe wakes and the cull memo, the two per-draw CPU switches of the lean set, on at
    # every frame limit, not only under the cap lean set: both are exact (the same draws and results; only when a
    # waiting GPU command thread is woken, and which bounds are kept between frames, change). The DS3 repo's q295t
    # (Thor, native 720p, unlocked at a 60 cap, the CPU-bound hard spot owner_1204b, A B B A, 150-s stands): 31.85 ->
    # 32.75 fps, median frame -0.9 ms, 1% low 24.8 -> 25.7; GpuComm's run-queue wait 27% -> 7%, DrawRec's system time
    # 10.5% -> 3.9%. A value set by hand (even 0) wins; with the cap lean set on, that set has already set them.
    if [ "$ds3_lean_on" != 1 ]; then
        ds3_set_text=
        ds3_set BB_DRAWPIPE_LAZY 1
        ds3_set DS3_CULL_MEMO 1
        echo "Per-draw CPU:$ds3_set_text (at every frame limit; 0426)"
    fi
    # DS3 port (0250): Memory profile, the CTRL menu's Advanced section (ctrl_memory_profile: auto, low, standard, high;
    # missing: auto, which is $ds3_def_memory above, by the phone's RAM). How much memory loads and streaming may use
    # before the port holds them back. One case per profile, so more memory settings can join; a variable set by hand
    # (bionic-local.sh, the environment; even empty) still wins (ds3_set).
    #   BB_LOAD_STAGED_MB  a frame that stages this many MiB counts as a load's (vk_staging_buffer_pool.cpp; the code's
    #                      default 96), and while loading, the staging throttle waits for the GPU every 64 MiB staged
    #                      in a frame. The signal came from a load-time memory kill on the Thor (0136: a 301 MiB
    #                      frame). At 96, gameplay re-uploads of 112-181 MiB a frame (q94's walk) switched the
    #                      throttle on in play (12-19 fps windows), while real loads stage 264-485 MiB in a frame:
    #                      high (12 GB and more) 224, under the loads, above play; standard 96; low (6 GB and less) 64.
    #   BB_NONSPARSE_ARENA_MB  DS3 port (0369): low and standard (phones under 11 GB) 8, the page of the buffer cache's
    #                      arenas where the driver has no sparse binding (buffer_cache.cpp; the code's default 128; a
    #                      driver with sparse binding ignores it). At 128 MiB pages a load's chain of arena merges
    #                      allocates 256-512 MiB before the old arenas are freed, and lmkd killed the game in 20 of 24
    #                      loads on an 8 GB phone; at 8 MiB 6 of 6 loads survived (the DS3 repo's DECISIONS.md, q186s,
    #                      issue #30). High keeps the code's default.
    ds3_choice ctrl_memory_profile auto auto low standard high
    if [ "$ds3_on" = auto ]; then
        ds3_memory=$ds3_def_memory; ds3_mem_from="auto: $ds3_mem_how"
    else
        ds3_memory=$ds3_on; ds3_mem_from="CTRL menu"
    fi
    case $ds3_memory in
        low)
            ds3_set BB_LOAD_STAGED_MB 64
            ds3_set BB_NONSPARSE_ARENA_MB 8 ;; # 0369
        high)
            ds3_set BB_LOAD_STAGED_MB 224
            # DS3 port (0267): the 1% lows (q122, q130: High Wall walks at native 720p on the Thor). With UMA
            # demotion off (it copies 8 MiB under the region lock) and a smaller hot page set kept a shorter time
            # (hot pages are uploaded again each epoch), the walk's 1% low rose ~1.7-3.8 fps and its hitches fell
            # by a third, at the same memory. Only where memory is plentiful: demoted granules give memory back.
            ds3_set BB_UMA_DEMOTE 0
            if [ -z "${ds3_hot_mb_hand-}" ]; then export BB_HOT_PAGES_MB=128; ds3_set_text="$ds3_set_text BB_HOT_PAGES_MB=128"; fi
            if [ -z "${ds3_hot_period_hand-}" ]; then export BB_HOT_PERIOD_S=20; ds3_set_text="$ds3_set_text BB_HOT_PERIOD_S=20"; fi
            ;;
        *)
            ds3_memory=standard
            ds3_set BB_LOAD_STAGED_MB 96
            ds3_set BB_NONSPARSE_ARENA_MB 8 ;; # 0369
    esac
    echo "Memory profile: $ds3_memory ($ds3_mem_from;$ds3_set_text)"
    export BB_DS3_DEVICE_DEFAULTS="${BB_DS3_DEVICE_DEFAULTS:-1}"
    echo "Defaults:$ds3_defaults the renderer picks BB_IMAGE_FORMAT_LIST and BB_CBUF_UBO by its GPU (BB_DS3_DEVICE_DEFAULTS=$BB_DS3_DEVICE_DEFAULTS)"
else
    unset BB_DS3_DEVICE_DEFAULTS
fi
# DS3 port, measurement only (bionic-local.sh or the environment; no setting of the app sets these;
# tools/device/ds3_cost_table.sh): BB_GPU_PROFILE_ALL=1 profiles every pass and dispatch (vk_gpu_profiler.h)
# into logs/gpu_profile.txt, started empty, unless BB_GPU_PROFILE_FILE names another file. DS3_SKIP_SHADERS and
# DS3_SKIP_PASS leave draws and dispatches out (vk_measure_skip.h): the picture is then not the game's.
if [ "${BB_GPU_PROFILE_ALL:-0}" = 1 ]; then
    export BB_GPU_PROFILE=1 BB_GPU_PROFILE_FILE="${BB_GPU_PROFILE_FILE:-$base/logs/gpu_profile.txt}"
    rm -f "$BB_GPU_PROFILE_FILE"
    echo "GPU profile: every pass and dispatch to $BB_GPU_PROFILE_FILE (BB_GPU_PROFILE_ALL=1)"
fi
if [ -n "${DS3_SKIP_SHADERS:-}${DS3_SKIP_PASS:-}" ]; then
    echo "Measurement skips: DS3_SKIP_SHADERS=${DS3_SKIP_SHADERS:-} DS3_SKIP_PASS=${DS3_SKIP_PASS:-}"
fi
# DS3 port (0212, measurement and tests; vk_ds3_depth1080.h): DS3_DEPTH1080=keep|exact|skip|view (the 1080p
# depth-only pass of vs 97da3cbc: exact leaves out only draws that write nothing; skip and view are tests),
# DS3_DEPTH1080_LOG=1 (its "Depth1080:" lines; on too with any DS3_DEPTH1080), DS3_FINAL_COPY_LOG=1 (the final
# pass's "FinalCopy:" line and a GPU profile label of the presenter's own). 0216: exact is a DS3 default (above).
if [ -n "${DS3_DEPTH1080:-}${DS3_DEPTH1080_LOG:-}${DS3_FINAL_COPY_LOG:-}" ]; then
    echo "Depth1080: DS3_DEPTH1080=${DS3_DEPTH1080:-} DS3_DEPTH1080_LOG=${DS3_DEPTH1080_LOG:-} DS3_FINAL_COPY_LOG=${DS3_FINAL_COPY_LOG:-}"
fi
# DS3 port (0207-0209, measurement only; vk_ds3_geometry_stats.h): the geometry statistics' tables go to
# logs/geometry_stats.txt, started empty, unless DS3_GEOMETRY_STATS_FILE names another file; the mesh audit's
# full list to logs/mesh_audit.tsv beside it; DS3_MESH_DUMP=n's meshes (game data: they stay on the phone or in
# git-ignored folders) to logs/meshes/, emptied first, unless DS3_MESH_DUMP_DIR names another folder.
if [ -n "${DS3_MESH_DUMP:-}" ] && [ "${DS3_MESH_DUMP:-0}" != 0 ]; then
    if [ -z "${DS3_MESH_DUMP_DIR:-}" ]; then
        export DS3_MESH_DUMP_DIR="$base/logs/meshes"
        rm -rf "$DS3_MESH_DUMP_DIR"
    fi
    mkdir -p "$DS3_MESH_DUMP_DIR"
    echo "Mesh dump: the top ${DS3_MESH_DUMP} static rigid meshes to $DS3_MESH_DUMP_DIR (DS3_MESH_DUMP_MB=${DS3_MESH_DUMP_MB:-256})"
fi
ds3_geometry_switches=""
for ds3_switch in DS3_SIZE_STATS DS3_FADE_STATS DS3_MESH_AUDIT DS3_MESH_DUMP; do
    eval "ds3_value=\${$ds3_switch:-}"
    if [ -n "$ds3_value" ] && [ "$ds3_value" != 0 ]; then
        ds3_geometry_switches="$ds3_geometry_switches $ds3_switch=$ds3_value"
    fi
done
if [ -n "$ds3_geometry_switches" ]; then
    export DS3_GEOMETRY_STATS_FILE="${DS3_GEOMETRY_STATS_FILE:-$base/logs/geometry_stats.txt}"
    rm -f "$DS3_GEOMETRY_STATS_FILE" "$(dirname "$DS3_GEOMETRY_STATS_FILE")/mesh_audit.tsv"
    echo "Geometry stats:$ds3_geometry_switches to $DS3_GEOMETRY_STATS_FILE"
fi
# DS3 port (0219): DS3_HIDDEN_SKIP=1|2 (bionic-local.sh or the environment; off by default, vk_ds3_hidden.h): world
# G-buffer draws of the decoded static shaders wholly behind an earlier frame's world depth are left out (1) or only
# counted (2, nothing changes); never characters; a "Hidden skip:" line every 600 frames in the game's log.
if [ -n "${DS3_HIDDEN_SKIP:-}" ] && [ "${DS3_HIDDEN_SKIP}" != 0 ]; then
    echo "Hidden skip: DS3_HIDDEN_SKIP=$DS3_HIDDEN_SKIP ($([ "$DS3_HIDDEN_SKIP" = 1 ] && echo "hidden world draws left out" || echo "measured only, nothing left out"))"
fi
# DS3 port (0220): DS3_LOD_GEN=1|2 (bionic-local.sh or the environment; off by default, vk_ds3_lod_gen.h): generated
# levels of detail for the static world meshes (vs 612549bc, fd44ce67; never characters), drawn far away (1) or only
# made and counted (2); DS3_LOD_GEN_PX (1.0), DS3_LOD_GEN_MODE (attr|strict|permissive), DS3_LOD_GEN_MIN_INDICES
# (900), DS3_LOD_GEN_MB (64); "LOD gen:" lines in the game's log.
if [ -n "${DS3_LOD_GEN:-}" ] && [ "${DS3_LOD_GEN}" != 0 ]; then
    echo "LOD gen: DS3_LOD_GEN=$DS3_LOD_GEN ($([ "$DS3_LOD_GEN" = 1 ] && echo "levels drawn" || echo "measured only, the originals drawn")), mode ${DS3_LOD_GEN_MODE:-attr}, ${DS3_LOD_GEN_PX:-1.0} px, from ${DS3_LOD_GEN_MIN_INDICES:-900} indices, ${DS3_LOD_GEN_MB:-64} MB; characters ${DS3_LOD_GEN_CHARACTERS:-0} (${DS3_LOD_GEN_CHARACTER_PX:-0.5} px)"
fi
# DS3 port (0317): DS3_LOD_CULL=1 (off by default; vk_ds3_lod_gen.h): the generated levels under the cluster cull (each
# kept level's own meshlets; needs DS3_LOD_GEN=1 and DS3_CLUSTER_CULL=1|3).
if [ "${DS3_LOD_CULL:-0}" = 1 ]; then
    export DS3_LOD_CULL
    echo "LOD gen: DS3_LOD_CULL=1 (0317): the generated levels under the cluster cull"
fi
# DS3 port (0226): DS3_CLUSTER_CULL=1|3 (bionic-local.sh or the environment; 0239: on by default, the CTRL menu's
# Cluster culling above; vk_ds3_cluster_cull.h):
# the GPU cluster cull of the static world G-buffer draws (vs 612549bc, fd44ce67; never characters): 1 the G-buffer,
# 3 with the shadow survey (the shadow maps are not culled), 2 0223's CPU measurement. Sub-switches (1 = on):
# DS3_CLUSTER_CULL_OCCLUSION, _BACKFACE, _PROPS, _MERGE, _SEGMENT, _SHADOW; DS3_CLUSTER_CULL_SPLIT (256),
# DS3_CLUSTER_CULL_ARENA_MB (8). The clusters share DS3_LOD_GEN_MB with the levels; "Cluster cull:" lines.
# DS3 port (0269): DS3_CLUSTER_CULL_MORE=0|1|list (off by default; vk_ds3_cluster_cull.h): the cull on more static
# world shaders, vs 99bab602 (as fd44ce67), bd219c2f and b4e3f294 (as 612549bc); 0270: and 816dc7d0 (its own layout).
# 1 (or on, all) all four, a list the hashes named ("99bab602,816dc7d0"). Its default flips only after a device A/B and
# a review. 0271: DS3_CLUSTER_CULL_MORE_CLIP=0|count|1 (count by default): vs 816dc7d0's whole-draw test against its
# own clip planes, counted only, or (1) the draw left out; DS3_LOD_EVICT_PROTECT=1 (off by default, every shader): the
# LOD-gen budget never evicts a mesh drawn this frame or the one before.
if [ -n "${DS3_CLUSTER_CULL:-}" ] && [ "${DS3_CLUSTER_CULL}" != 0 ]; then
    case "$DS3_CLUSTER_CULL" in
        1) ds3_cluster_what="GPU cull of the G-buffer" ;;
        3) ds3_cluster_what="GPU cull of the G-buffer, shadow survey" ;;
        2) ds3_cluster_what="CPU measurement only" ;;
        *) ds3_cluster_what="unknown value: off" ;;
    esac
    echo "Cluster cull: DS3_CLUSTER_CULL=$DS3_CLUSTER_CULL ($ds3_cluster_what), occlusion ${DS3_CLUSTER_CULL_OCCLUSION:-1}, back-face ${DS3_CLUSTER_CULL_BACKFACE:-1}, instanced objects ${DS3_CLUSTER_CULL_PROPS:-1}, whole instances merged ${DS3_CLUSTER_CULL_MERGE:-1}, prepass segments ${DS3_CLUSTER_CULL_SEGMENT:-1}, split ${DS3_CLUSTER_CULL_SPLIT:-256}, arena ${DS3_CLUSTER_CULL_ARENA_MB:-8} MB, gap ${DS3_CLUSTER_CULL_GAP:-0}, instanced objects whole ${DS3_CLUSTER_CULL_PROPS_WHOLE:-0}, more shaders ${DS3_CLUSTER_CULL_MORE:-0} (their clip test ${DS3_CLUSTER_CULL_MORE_CLIP:-count}), eviction protect ${DS3_LOD_EVICT_PROTECT:-0}"
fi
# DS3 port (0249): BB_PRESENT_PREROTATE=1 (bionic-local.sh or the environment; off by default; bb_present_client.h,
# vk_ds3_prerotate.h): the frames are rendered turned by the display's rotation into buffers in the panel's
# orientation and the app sets the inverse buffer transform, so SurfaceFlinger can give the layer to the display
# hardware (the Galaxy S10 composited it with the GPU on every frame: q93 CLIENT, ROT_90, ~1.3 ms of GPU a frame).
# -1 turns the other way (a test aid). Needs Android 12 in the app (ASurfaceTransaction_setBufferTransform). Exported
# only when set, so that a value bionic-local.sh sets reaches the game; unset, nothing changes.
if [ -n "${BB_PRESENT_PREROTATE:-}" ]; then
    export BB_PRESENT_PREROTATE
    echo "Present: BB_PRESENT_PREROTATE=$BB_PRESENT_PREROTATE (pre-rotated frames when the app takes it)"
fi

# The Bionic libraries only: the app's own environment has no library path.
LD_LIBRARY_PATH="$bionic_lib"; export LD_LIBRARY_PATH
unset LD_PRELOAD
case ${1:-game} in
    vulkan)
        exec "$bb_probe" --vulkan-only
        ;;
    game)
        set -- "$bb_probe"
        # BB_THOR_CPUS: the CPUs the game may run on (taskset -c list), e.g. 3-7 big cores only.
        [ -n "${BB_THOR_CPUS:-}" ] && set -- /system/bin/taskset -c "$BB_THOR_CPUS" "$@"
        set -- "$@" "$base/data/boot-linked.bin" $patch_args
        # --eboot: the game's own eboot.bin, whose library tables name its imports (src/runtime_imports.c).
        echo "Bonfire timing: the game starts at $(bf_ms) ms"
        exec "$@" \
            --content-profile "$base/data/content.bin" --eboot "$game_dir/eboot.bin" \
            --app0 "$app0_dir" --user "$base/user" --timeout "${BB_TIMEOUT:-0}"
        ;;
    *) echo 'usage: run-bionic.sh game|vulkan' >&2; exit 2 ;;
esac
