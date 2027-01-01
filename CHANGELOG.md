# Changelog

**English** · [Português](CHANGELOG.pt-BR.md) · [Español](CHANGELOG.es.md)

## v0.6.3 (2027-01-01) — Sound in the PC Dark Souls, full image in the Xbox 360 Dark Souls, and more speed on Mali

**Download:** `Bonfire-v0.6.3.apk` (`versionCode 17`, Android 11+, 64-bit ARM). Installs over `v0.6.2` and keeps your saves and games.

### New
- **Dark Souls (PC) has sound:** music, ambience, hits and menus, with the launcher's volume and silence in the background. The sound engine comes from the work of [baey825-gif](https://github.com/baey825-gif/darksouls-odin-lite) (GPL-3.0).
- **Dark Souls (Xbox 360) is faster:** outside entry-level Adreno GPUs, each frame was drawn in three parts; it is now drawn once, with the same image. On Mali and entry-level Adreno, the GPU also starts the scene earlier. Game speed in the same scene (30 is normal): RG Cube 16.5 → 30, Retroid Pocket 5 24.7 → 30, Mi A3 19.6 → 30. On the Mi A3 every other frame is an in-between made by the game itself (15 new images per second; it was 9.8).
- **Dark Souls II (Xbox 360) is faster:** vertices are now read directly by the GPU, without conversion in the shader; the first game gains from it too. Same scene: RG Cube 20.3 → 23.7 FPS, Mi A3 19.9 → about 23. It was brought from [DragonBlast](https://github.com/dfdx047/DragonBlast) (GPL-3.0).
- **Rotated phone screens (entry-level Adreno):** the game delivers the image already rotated, so Android no longer spends GPU time turning it.
- **Fewer objects showing up late:** on the first launch the app compiles, during loading and menus, the shaders the game is known to use. No game code ships in the APK, only the list.
- **Frame capture (`.dfc`)** in the in-game menu, Session tab. The last capture goes into the log package.
- **Removing or re-importing the PC Dark Souls no longer deletes your save:** the game wrote it outside the folder the launcher keeps, exports and syncs, so restoring a backup had no effect either. The save moves by itself the first time you open the app.
- **Protected saves in the PC Dark Souls:** every complete save gets a copy and a short history, and a truncated save goes back to the last good copy on launch.
- **Dark Souls III 1.03 update from the launcher:** pick the update `.PKG` in Games > Dark Souls III. It sits next to the game without changing its files, and can be turned off or removed. The APK ships the code for versions 1.00 and 1.03.
- **Dark Souls III in Brazilian Portuguese:** texts, items, dialogue and menus, translated for Bonfire. Change the language on the game's page. The game files stay untouched.
- **Saves for every game:** More > Saves exports and imports each game's progress, with a folder of yours for each one and an optional automatic copy when you leave. Current saves are backed up before an import.
- **Faster Dark Souls III on Mali:** on the Poco X6 Pro the same scene went from 13.7 to about 29 FPS: scenery hidden behind other scenery is no longer drawn, and distant models are lighter. Thin branches far away may disappear. Measured at the Cemetery of Ash; heavier areas may run lower.
- **Which version of each game you need:** each game page, in the Games tab, gives the exact edition, region and code of the copy that works.
- **Cooler Dark Souls III:** the FPS limit steps down when the device gets hot and comes back when it cools. There is a 40 FPS option on screens that support it.

### Fixes (Issues and Community)
- **Saves and Station-Z:** the cloud upload ran when a game was opened, not when it was closed. It now runs on exit.
- **Rare Dark Souls III crash when entering the world:** on slower devices two parts of the game itself could write to the same GPU command block at once.
- **Installing Dark Souls III:** switching tabs no longer cancels or repeats the extraction; ISO and DLC copies cut short now fail instead of looking finished.
- **Dark Souls III opened with the screen locked or upright:** the game stopped in a narrow rectangle. It now waits for the screen.
- **Keyboard:** no longer covers the text field in Dark Souls III and the PC Dark Souls.
- **Controls editor:** switching layouts no longer drops the changes you made.
- **Drivers:** a bad package with the same name no longer deletes the driver that worked.
- **Dark Souls (Xbox 360) with a full translation pack:** packs that bring the whole `dvdbnd` files also replaced the game's own rules with those of another revision: the Asylum boss gave no key and bonfires had no "level up". Now only texts, voices and movies are taken from the pack.
- **Importing an ISO:** a good ISO could be refused while the storage was busy with another copy. The app now tries again before refusing.
- **Blue or dark strip at the end of the image (#24):** below 100% resolution the Xbox 360 Dark Souls lost its last lines; at 100% some GPUs showed a dark strip.
- **Shrunken or flickering image with automatic resolution (#24):** when the Xbox 360 Dark Souls repeated a frame, the copy came out at the wrong scale. On the Mi A3, 12 of 26 captures were wrong before; none after.
- **Dark Souls II with the right image (Xbox 360):** shadows where they belong, full lighting with the Qualcomm driver, moonlight that no longer turns orange on some launches, a character that no longer turns black, and no bright line on the right or blurred strip at the bottom. Checked frame by frame against rendering with no shortcuts.
- **Dark Souls shadows (Xbox 360):** some copies stored half of the depth value, so some shadows were wrong.
- **Rare crash while compiling shaders (Xbox 360):** two threads could prepare the same shader at the same time.
- **Black screen when opening Dark Souls (PC) on Adreno:** on the Retroid Pocket 5 it happened in 28 of 51 launches; after the fix, in none of 12.
- **Other disc revisions (#19, #26):** the app recognises the revisions that never start, tells you which Media ID works and no longer opens a black screen. Different copies with the same code no longer show a warning.
- **Dark Souls (PC) (#26, #27):** a script error no longer closes the game; blue sparkles on wet walls fixed; returning from the background no longer hangs; a failed launch is explained on screen; every drawn frame reaches the screen (Mi A3: 5.9 → 11.7 FPS).
- **Stuck GPU clock (Adreno):** after an Xbox 360 game the GPU could stay at its lowest clock and slow down the next game.
- **Dark Souls III (#22, #28):** uses the driver chosen in the Drivers tab; refuses a package of an unsupported version before extracting it and states the accepted ones; records the pipeline that crashes the Mali driver and avoids repeating it; own profile for Adreno 610/618/619.
- **Changing drivers no longer deletes shader caches (#8):** each driver has its own.
- **Safe mode (#8):** no longer turns the optimisations off for good.
- **GPU that stops responding:** the app closes the game with a report and starts the next session, once, in a safe profile.
- **Launcher (#8):** no longer uses the processor while a game is open, and no longer undoes changes made in the in-game menu.
- **Dark Souls (PC) at 30 FPS (#27):** the game used almost a full core just waiting for the next frame; it now uses half of that (Retroid Pocket 5: 86% → 48%).
- **Blue blocks with the PanVK driver (#8):** fixed on Mali G57, G68, G77 and G78.
- **GPU below the minimum (#25):** warning before starting. Dark Souls III also warns on Adreno 610 and Mali-G57, where it was tested and is not playable.
- **Launcher on narrow and square screens:** titles and menu are no longer cut off.

---

## v0.6.2 (2026-12-17) — Hotfix: Release Engine Guard & DS3 Packaging, DS3 Trophies, Update Notifications, ADPF for All Games & Fixes

**Download:** `Bonfire-v0.6.2.apk` (175 MB, `versionCode 16`, Android 11+, ARM64). **Installs directly over `v0.6.1` or earlier** (same package `com.dfdx047.bonfire` and signing key — saves and game files are preserved).

### What's New
- **Dark Souls III (PS4) — Bundled `libbbaot.so` & Built-in `.PKG` Extractor:** you now only need your Dark Souls III **`.PKG` (fPKG)** or extracted folder! Both the recompiled native library (`libbbaot.so`, universal ARMv8.0-A) and the native PS4 `.PKG` extractor (`libpkgtool.so`, supporting base game, update, and DLC with live byte progress and cancel) are now built directly into the APK.
- **Dark Souls III (PS4) Achievements / Trophies:** full catalog of all **43 official trophies** in PT-BR/EN/ES (1350 pts + automatic Platinum unlock), automatic icon extraction from the user's `sce_sys/trophy/trophy00.trp`, in-game unlock toast, dedicated **DS3** filter in the Achievements tab, and **Station-Z Cloud** sync (`conquistas.json`).
- **ADPF (Android Dynamic Performance Framework) across all 4 games:** `PerformanceHintManager.Session`, `GameManager.setGameState`, and thermal headroom monitoring integrated into **DS1 Xbox, DS2 Xbox, DS1 PC, and DS3 PS4** for improved frame-time stability on both Adreno and Mali GPUs.
- **Android update notifications + auto-updater fixes:** dedicated `bonfire_updates` notification channel with Android 13+ `POST_NOTIFICATIONS` support; tapping the notification opens the update dialog directly. Fixed trilingual release-notes parsing in the built-in updater.
- **Automated Release Packaging Guard (`verifyReleaseEngines`):** every Release build now strictly enforces and verifies that all supported engines and recompiled libraries are bundled (DS1 Xbox, DS2 Xbox, DS1 PC + DXVK, DS3 + `libbbaot.so` + `libpkgtool.so` + `libc++_bbrt.so` + `libVkLayer_bonfire_mali.so` + Turnip drivers).

### Bug Fixes (Community & GitHub Issues)
- **Dark Souls (PC) — Character Name Keyboard (#21):** added an unobtrusive **⌨** button in DS1 PC menus (auto-hides during 3D gameplay) opening a native Android `EditText` dialog with automatic soft keyboard, Win32 + DirectInput8 key injection, and a dedicated **Send ESC** button.
- **Driver switching & Mali-G68 crash (#8):** automatically clears `cache/shaders/shareable` (`.xsh`/`.vk.xpso`) when switching drivers so stale shaders from another driver no longer crash `libGLES_mali.so` (preserving driver-keyed pipeline caches).
- **Read-only TOML protection (#8):** wrapped `GameConfig.save()` in `runCatching` so read-only `.toml` files (`EACCES`) log a warning instead of crashing on launch.
- **ZeroFG on Vulkan < 1.3 (#8):** added an explicit warning in the Performance screen when the system driver lacks Vulkan 1.3 support.
- **DS1 PC ZIP import:** clearer localized error when a `.zip` uses an unsupported (non-DEFLATE) compression method.

---

## v0.6.1 (2026-12-17) — Dark Souls III (PS4), Dark Souls (PC / DXVK), DRS, ZeroFG, Station-Z Cloud & major fixes

**Download:** `Bonfire-v0.6.1.apk` (123 MB, `versionCode 15`, Android 11+, ARM64). **Installs directly over `Bonfire-v0.4.5.apk`** (same package `com.dfdx047.bonfire` and signing key — no uninstall, saves and game files are preserved).

<p align="center">
  <img src="docs/screenshots/v0.6.1/01-home-fogueira.jpg" width="49%" alt="Bonfire Home with DS1, DS2 and DS3 covers">
  <img src="docs/screenshots/v0.6.1/02-graficos-pc-dxvk.jpg" width="49%" alt="PC Graphics (DXVK + Vulkan) settings">
</p>
<p align="center">
  <img src="docs/screenshots/v0.6.1/03-jogos-verificacao.jpg" width="49%" alt="Games tab with DS1, DS1 PC, DS2, DS3 and Media ID">
  <img src="docs/screenshots/v0.6.1/04-graficos-drs-zerofg.jpg" width="49%" alt="ZeroFG, 1080p internal resolution and DRS">
</p>

### Dark Souls III (PS4, built into Bonfire)
- **Built-in DS3 runtime (`:ds3`):** runs Dark Souls III (PS4 `CUSA07439` / `CUSA03388` / `CUSA03365`) directly from Bonfire using your own dump and `libbbaot.so`, with dedicated PS4 touch controls, side menu, and clean process teardown (0 orphan processes).
- **Adreno & Mali support:** bundled Turnip drivers (Gen8 V39-patched and v27.0.0-R3) for Adreno, plus Bonfire's Vulkan Mali BC-emulation layer (`libVkLayer_bonfire_mali.so`) and built-in `MALI_LOW` preset (validated at **1080p60** on AYN Odin 3 and **20–21 FPS** in 3D Cemetery of Ash on Poco X6 Pro / Mali-G615).
- **Dump, DLC & AOT validation:** detects `sce_module/`, DLC1 (*Ashes of Ariandel*) and DLC2 (*The Ringed City*), warns on AOT hash mismatch, and includes `Português (BR)` (`17`) in the DS3 language picker (for `CUSA03388` dumps).

### Dark Souls: Prepare to Die Edition (PC / DFDRecomp + DXVK)
- **Native DS1 PC support:** static recompilation + automatic DXVK selection (`DXVK 2.7.1` on Vulkan 1.3 + `maintenance5`, `dxvk-native 1.9.2b` on Vulkan 1.1 / Adreno 610 / Mali-G57). Validated in 3D at **45–52 FPS** (720p) on Retroid Pocket 5 and **30 FPS** (450p) on Xiaomi Mi A3.
- **Built-in PT-BR translation, PC Graphics menu & clean Quit Game:** dedicated **PC Graphics** tab in the launcher and in-game side menu (resolution 450p–1080p, 30/60/Unlocked FPS, AA, Motion Blur, VSync, DXVK FrameGen, FP16, debug log), `WM_QUIT` + automated `Back to Bonfire` save/exit (eliminating the "did not exit via Quit Game" warning and black screen on quick relaunch), Android keyboard input, and full preservation of `saves/` on re-import/clear.

### Dark Souls 1 & Dark Souls II (Xbox 360)
- **Real 1080p in DS1 Xbox (`960×540 @ 2x`), Dynamic Resolution Scaling (DRS `360p ↔ 720p`), and ZeroFG** (Performance / Balanced / Quality, `2×` / `4×` frame generation).
- **Built-in PT-BR translation for DS1 Xbox**, asynchronous shader translation for DS2, and **0 audio underruns** (paced audio callbacks + high-priority audio threads).
- **Mali lighting/alpha/banding fixes (#5, #11):** disabled `swordman_ps_fp16`, `render_target_7e3_as_r11g11b10`, and `souls_host_2x_as_1x` on Mali GPUs (validated on Poco X6 Pro DS1 at **30 FPS** and DS2 Ver. 1.10 + DLC at **29–30 FPS** with **0 underruns**).

### Station-Z Cloud Saves & Achievements
- **Audited `:stationz-cloud` integration:** syncs saves across all 4 games (strictly excluding shader caches and DS2's 1.1 GB DLC) and exports DS1/DS2 achievements (`conquistas.json` + local icons) with optional toast footer and achievement-preserving restore merge. Completely silent no-op if Station-Z is not installed.

### Launcher, Imports & Bug Fixes
- **New 3-cover Bonfire Home** (DS1 / DS2 / DS3) with dynamic `PC Port (DXVK)` subtitle, responsive portrait bottom bar (fixes `EXIT` clipping on narrow screens), and `DS3` selector in **Games**.
- **Disc revision & Media ID validation (#16, #19, PR #20):** compares full SHA-1, displays `Title ID`, `Media ID` (`23025213` DS1 / `458B3E06` DS2), and `XEX SHA-1` in **Games**, logs warnings on import, and shows a non-blocking confirmation dialog before Start. Also validates ZIP headers and DS2 STFS DLC Title ID (`0x465307E4`).
- **Fixes from community issues:** Samsung DeX / freeform window overlay & viewport (#14), side-menu touch ripple crash (#8), complete unloading of custom Vulkan drivers when switching back to system driver (#8), TOML duplicate-key deduplication in `TomlLite` (#8), real save paths in `SaveManager`, and log-flood throttling (#10).

### Known limitations
- **DS1 PC audio** is currently a stub (no in-game sound yet).
- **DS1/DS2 Xbox 360** only match their pinned base disc revisions (`Media ID 23025213` / `458B3E06`).

---

## v0.4.5 (2026-12-04) — high-res crash fixes, non-destructive translation/dubbing overlay & faster DS2 720p

**Download:** `Bonfire-v0.4.5.apk` (Android 11+, 64-bit ARM). **Installs directly over `Bonfire-v0.4.3.apk`** (same package `com.dfdx047.bonfire` and signing key — no uninstall, saves and game files are preserved).

<p align="center">
  <img src="docs/images/ds1_ptbr_overlay.jpg" width="49%" alt="DS1 running with PT-BR translation + dubbing overlay">
  <img src="docs/images/ds2_poco_720p_v045.jpg" width="49%" alt="DS2 SotFS at 720p on the Poco X6 Pro (v0.4.5)">
</p>
<p align="center">
  <img src="docs/images/launcher_ptbr_overlay.jpg" width="26%" alt="Game language selector and non-destructive PT-BR/dubbing overlay in Launcher">
</p>

### Fixes
- **1440p and 4K crashes fixed on Mali (DS1 & DS2)**: fixed the crash when loading the world at 2x / 3x resolution on Mali GPUs (plus a null-check for `pixel_shader` in depth-only passes). Validated across 5 consecutive runs on Poco X6 Pro (`DS1 1440p` x2, `DS1 4K`, `DS2 1440p`, `DS2 4K`) with zero crashes.
- **Native POSIX backtrace logging**: crash logs now include full signal + backtrace diagnostics.
- **Fixed Turnip resolve-without-memory hang/corruption**: disabled `swordman_skip_memory_turnip` by default so Turnip always writes guest memory on resolves (fixes `VK_ERROR_DEVICE_LOST` / GPU faults on Adreno 7xx/8xx Turnip).
- **Fixed `Idioma` / Language dropdown layout** in the Games tab so long language labels never squeeze the row title.

### New features
- **Non-destructive translation & dubbing overlay (DS1 & DS2)**: new VFS overlay layer (`mods/<game>/ptbr`) mounted on top of `game:` without modifying or overwriting the original disc files or languages (`default.xex` is always protected). Import any Xbox 360 translation/dubbing mod via **Import ZIP** or **Import folder** (nested community folders like Central de Traduções are unwrapped automatically) and toggle it on/off at any time in **Games**. Tested live on Poco X6 Pro with Dark Souls 1 PT-BR + Dubbing v1.3.
- **Per-game language selector** in **Games** (`Auto`, `Português`, `English`, `Español`, `Français`, `Deutsch`, `Italiano`, `Polski`, `Русский`, `日本語`).
- **DS2 Disc 2 / DLC import button** directly inside **Games** (imports the Compatibility Pack / Disc 2 STFS packages without manual file copying).

### Performance
- **DS2 720p on Poco X6 Pro (Mali-G615)**: `7e3 → A2B10G10R10` shortcut eliminates 720p texture re-uploads (`0.00 ms`, clean lighting) and `dbz3_render_into_texture` now activates on DS2 post-processing quads. Poco X6 Pro improves from **27–28 FPS → 31.2 FPS average (31.9 FPS median, 32.1 ms)**.
- **Adreno 825 (Snapdragon 8s Gen 4)**: DS1 and DS2 confirmed at **1440p / 30 FPS** on the Qualcomm system driver (avoid experimental `Turnip_v27.0.0-R3` on a8xx due to KGSL `VK_ERROR_DEVICE_LOST`).

### Known issues
- DS2 1440p: the left side of the image is cut.
- DS1 360p: small green bar in the bottom-left corner. DS1 720p: thin dark band on the right edge.
- DS2 720p on Mali-G615 sits around ~31–32 FPS natively; enable **ZeroFG** in Graphics for 60 FPS on screen.

---

## v0.4.3 (2026-12-03) — first public release as Bonfire

**Download:** `Bonfire-v0.4.3.apk` (Android 11+, 64-bit ARM). Tested on Poco X6 Pro (Mali-G615), Anbernic RG Cube
(Mali-G57) and Xiaomi Mi A3 (Adreno 610).

### New name: Bonfire

- The project, the app and the package are now **Bonfire** (`com.dfdx047.bonfire`).
- This build installs **next to** older test builds (`com.dfdx047.darksouls`) instead of over them. Game files and
  saves now live in `Android/data/com.dfdx047.bonfire/files`: move or re-import them once.

### Fixes

- **Black stripe / black bar at 540p and 360p** (most visible on the Anbernic RG Cube, also on Adreno): a vertical black
  stripe in the middle of the image and a black bar on the right edge at `draw_resolution_percent` 50 % / 75 %.
  Cause: the game clears its 512x360 lighting buffer in two parts that, below 1x, end in the middle of an EDRAM tile;
  three places (color↔depth transfers, depth dumps for color resolves and the "skip overwritten transfers" check)
  worked in unscaled coordinates. Fixed in all three, plus keeping the matching color→depth copy in the direct
  render-target path when downscaled. 720p is unchanged.
- **DS2 at 720p is faster**: its four 1280x720 buffers now use the resolve → texture shortcut (the guest memory is still
  written), instead of being uploaded again every frame. Poco X6 Pro: **23 → 27–28 FPS**, GPU **41.5 → 34 ms** per frame.

### Included since the last test builds (0.4.0 – 0.4.2)

- Achievements screen and in-game achievement toasts.
- Launcher music and sound effects (can be turned off), full gamepad navigation in the launcher.
- In-game side menu (graphics, controls, session) and a minimalist touch layout that switches between menus and combat.
- Real FPS limiter for DS2 (30 / 60 / unlimited) and ZeroFG v1.1.0 frame generation with a compatibility backend
  for Mali and the Qualcomm system driver; correct cadence on 60/90/120 Hz screens.
- Automatic installer for the DS2 STFS DLC (Compatibility Pack) and 46 indirect-call fixes for DS2.
- Mali Valhall optimizations (fp16 pixel shaders, R11G11B10 render targets, MSAA 2x → 1x, driver quirks) and
  selective direct render targets for DS2.
- Vulkan driver switch crash fixed, compatibility check and automatic fallback to the system driver.
- Fewer frame stutters (texture pool preallocated), audio at 10 ms buffers, prime-core pinning, clean exit.

### Known issues

- 1440p and 4K can **crash when loading the world** on Mali (DS1 1440p, DS2 4K on the Poco X6 Pro).
- DS2 1440p: the left side of the image is cut.
- DS1 360p: small green bar in the bottom-left corner. DS1 720p: thin dark band on the right edge.
- DS2 is GPU- and CPU-bound on upper-mid phones (Poco X6 Pro: 27–28 FPS at 720p). 720p60 is on the roadmap.
