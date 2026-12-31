<p align="center">
  <img src="docs/images/banner.jpg" alt="Bonfire" width="100%">
</p>

<p align="center">
  <a href="https://github.com/dfdx047/Bonfire/releases"><img src="https://img.shields.io/github/v/release/dfdx047/Bonfire?include_prereleases&style=for-the-badge&label=download&color=E8822A&logo=android&logoColor=white" alt="Download"></a>
  <a href="https://github.com/dfdx047/Bonfire/releases"><img src="https://img.shields.io/github/downloads/dfdx047/Bonfire/total?style=for-the-badge&color=3A2414&label=downloads" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/Android-11%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 11+">
  <img src="https://img.shields.io/badge/arm64-ARMv8.0%2B-555?style=for-the-badge" alt="arm64">
  <img src="https://img.shields.io/badge/GPU-Adreno%20%7C%20Turnip%20%7C%20Mali-8A5A2B?style=for-the-badge&logo=vulkan&logoColor=white" alt="GPU">
</p>

<p align="center">
  <a href="https://ko-fi.com/dfdx047"><img alt="Ko-fi" src="https://img.shields.io/badge/Ko--fi-dfdx047-dda05a?style=flat-square&logo=ko-fi&logoColor=white"></a>
  <a href="https://www.youtube.com/@DFDX47"><img alt="YouTube" src="https://img.shields.io/badge/YouTube-DFDX47-c4302b?style=flat-square&logo=youtube&logoColor=white"></a>
  <a href="https://discord.gg/nXSANX9V6k"><img alt="Discord" src="https://img.shields.io/badge/Discord-DFD-5865F2?style=flat-square&logo=discord&logoColor=white"></a>
</p>

<p align="center">
  <b>English</b> · <a href="README.pt-BR.md">Português</a> · <a href="README.es.md">Español</a>
  <br>
  <a href="CHANGELOG.md">Changelog</a> · <a href="#roadmap">Roadmap</a> · <a href="https://github.com/dfdx047/Bonfire/releases">Releases</a>
</p>

**Bonfire** runs the Xbox 360 versions of **DS1** and **DS2: Scholar of the First Sin** natively on Android.
The games' PowerPC code was **statically recompiled** to C++ and built for ARM64 on top of the
[ReXGlue SDK](https://github.com/iExplosiveRage/rexglue-sdk): there is no emulated CPU, each game runs as a native
library inside an Android app. Graphics go through Vulkan (Adreno system driver, Turnip or Mali), with a launcher
made for phones and handhelds, touch controls built for these games, gamepad support, upscalers and frame generation.

> [!IMPORTANT]
> Fan project, not affiliated with FromSoftware or Bandai Namco. All trademarks belong to their owners.
> **The app contains no game data.** You need your own legal copy of the Xbox 360 games (disc 1 of DS2 SotFS, and the
> optional Compatibility Pack DLC), imported from the launcher.

## Screenshots

<p align="center">
  <img src="docs/images/launcher.jpg" width="24%" alt="Launcher">
  <img src="docs/images/launcher_settings.jpg" width="24%" alt="Launcher settings">
  <img src="docs/images/launcher_ptbr_overlay.jpg" width="24%" alt="Language selector and translation/dubbing overlay">
</p>

<p align="center">
  <img src="docs/images/ds1_ptbr_overlay.jpg" width="49%" alt="DS1 running with PT-BR translation + dubbing overlay">
  <img src="docs/images/ds2_poco_720p_v045.jpg" width="49%" alt="DS2 SotFS at 720p on the Poco X6 Pro (v0.4.5)">
  <img src="docs/images/ds1_poco_720p.jpg" width="49%" alt="DS1 at 720p on the Poco X6 Pro, touch controls">
  <img src="docs/images/ds2_poco_720p.jpg" width="49%" alt="DS2 SotFS at 720p on the Poco X6 Pro, stretched">
  <img src="docs/images/ds1_poco_540p_fsr.jpg" width="49%" alt="DS1 at 540p with FSR 1 + FXAA">
  <img src="docs/images/ds2_poco_540p.jpg" width="49%" alt="DS2 SotFS at 540p, Things Betwixt">
  <img src="docs/images/ds1_rgcube_540p.jpg" width="49%" alt="DS1 at 540p on the Anbernic RG Cube">
  <img src="docs/images/ds1_mia3.jpg" width="49%" alt="DS1 on the Xiaomi Mi A3">
</p>
<p align="center"><sub>Poco X6 Pro (Mali-G615), Anbernic RG Cube (Mali-G57) and Xiaomi Mi A3 (Adreno 610). The overlay shows game FPS, frame time, GPU/CPU time, render and output resolution and the upscaler.</sub></p>

## Features

- **Native code, no CPU emulation**: static recompilation (PowerPC → C++23 → ARM64) of both games' executables.
- **One launcher for both games** ("Fogueira"), in English, Portuguese and Spanish: game import (folder, ISO, XEX
  and the DS2 Disc 2 / DLC installer), per-game language selector, **non-destructive translation & dubbing overlay**
  (import ZIP or folder without touching original game files), per-game settings, saves backup/restore, achievements,
  launcher music and full gamepad navigation.
- **Touch controls** made for these games (attack, guard, parry, roll, Estus, lock-on), a minimalist layout that
  switches automatically between menus and combat, and an in-game editor for position and size.
- **Resolution**: 360p / 540p / 720p (below 720p the game renders at 50 % / 75 %), 1440p and 4K.
- **Upscalers and AA**: bilinear, **AMD CAS**, **AMD FSR 1**, FXAA and FXAA Extreme. Aspect: original 16:9 or stretch.
- **ZeroFG v1.1.0** frame generation (*ReallyZero* and *Zero*), with a compatibility backend for Mali and the
  Qualcomm system driver, and support for 60, 90 and 120 Hz screens.
- **FPS limit** for DS2 (30 / 60 / unlimited). DS1's game logic is locked at 30 FPS; use ZeroFG for 60 on screen.
- **Vulkan drivers**: system driver, Turnip (Adreno) and PanVK (Mali) downloads with compatibility checks and an
  automatic fallback to the system driver.
- **Per-GPU defaults**: presets picked from the GPU (Adreno tier, Mali Valhall, Xclipse), Mali-specific paths
  (fp16 pixel shaders, R11G11B10 render targets, MSAA 2x → 1x, Mali driver quirks).

## Requirements

| | |
|---|---|
| Android | 11 or newer (API 30+), 64-bit (arm64-v8a) |
| GPU | Vulkan: Adreno 6xx+ (system driver or Turnip), Mali-G57+ (Valhall) |
| RAM | 4 GB minimum (Mi A3), 8 GB+ recommended |
| Storage | ~3 GB (DS1) + ~6 GB (DS2 + DLC) free |
| Game files | Your own Xbox 360 copies (DS1, DS2 SotFS disc 1, optional Compatibility Pack DLC) |

## Installing

1. Download `Bonfire-v0.4.5.apk` from [Releases](https://github.com/dfdx047/Bonfire/releases) and install it.
2. Open **Bonfire**, go to **Games** and import each game (folder or ISO). DS2's Disc 2 / DLC and optional translation/dubbing packs can be imported from the same screen.
3. Pick a preset in **Settings** (the launcher suggests one for your GPU) and press **Start**.

> [!NOTE]
> `Bonfire-v0.4.5.apk` installs **directly over** `v0.4.3`+ (`com.dfdx047.bonfire`) without losing saves or game files.
> If upgrading from older test builds (`com.dfdx047.darksouls`), move or re-import your game folders and saves once into
> `Android/data/com.dfdx047.bonfire/files`.

## Performance (v0.4.5)

Measured in-game (3D world, camera moving) with the built-in benchmark: average FPS over 5 s and the GPU time per frame.

### Poco X6 Pro (Dimensity 8300 Ultra, Mali-G615 MC6, driver r44p1, Android 16, 120 Hz)

**DS1**

| Resolution | Upscaler / AA | FPS | GPU ms | Notes |
|---|---|---:|---:|---|
| 360p (50 %) | bilinear | **30.0** | 14.5 | stable |
| 540p (75 %) | CAS / bilinear / FSR / FXAA / FXAA Extreme / stretch | **30.0** | 18.4–18.6 | stable, no artifacts |
| 720p (100 %) | CAS / FSR / FXAA / stretch | **30.0** | 24–27 | stable (also tested with PT-BR + dubbing overlay) |
| 720p + ZeroFG ReallyZero | CAS | 27.7 → **~55 on screen** | 21–27 | 0 dropped generated frames |
| 720p + ZeroFG Zero | CAS | 26.4 → **~52 on screen** | 25 | |
| 1440p (2x) | CAS / FSR | stable | — | **crash fixed in v0.4.5** (validated 2x in-game) |
| 4K (3x) | CAS / FSR | 15.0 | 64 | GPU-bound, **0 crashes** |
| 720p safe GPU mode | CAS | 10.6 | 67 | debug mode only |

**DS2 SotFS** (Things Betwixt)

| Resolution | FPS limit | FPS | GPU ms | Notes |
|---|---|---:|---:|---|
| 360p (50 %) | 30 / 60 | 29.6 / **39.3** | 23–25 | |
| 540p (75 %) | 30 / 60 / unlimited | 22.5–29.5 | 31–35 | GPU-bound |
| 720p (100 %) | 30 / 60 | **31.2 avg (31.9 med)** | 31–32 | up from 27–28 FPS in 0.4.3 (`7e3` shortcut = 0.00 ms texture uploads) |
| 1440p (2x) | 30 | 7.8 | 128 | **0 crashes**; left side of the image is cut |
| 4K (3x) | 30 | 7.8 | 128 | **crash fixed in v0.4.5** (boots into gameplay, GPU-bound) |

Audio had **0 underruns** in every run. On Mali-G615, DS2 at 720p sits around ~31–32 FPS natively (32.1 ms/frame); enable **ZeroFG** for 60 FPS on screen.

### Snapdragon 8s Gen 4 / Adreno 825 (Poco F7 & Xiaomi `25097RP43G`, system driver)

Community logs confirm **DS1** and **DS2** running at **1440p (2x) / 30 FPS** on the Qualcomm system driver with zero crashes. Use the **system driver** on Adreno 825 (experimental Turnip a8xx builds can hit `VK_ERROR_DEVICE_LOST`).

### Anbernic RG Cube (Unisoc T820, Mali-G57 MC4, Android 13) and Xiaomi Mi A3 (Adreno 610)

DS1 at 360p, 540p and 720p (optimized and safe GPU mode) was checked after the 0.4.3 fixes: the vertical black
stripe and the black bar on the right edge are gone. DS1 runs at 26–31 FPS on the RG Cube at 540p/720p.

## Roadmap

**Done**
- [x] Static recompilation of DS1 and DS2 SotFS for ARM64, both games booting to gameplay.
- [x] Unified launcher, 3 languages, game import, DS2 Disc 2 / DLC installer, saves backup, achievements.
- [x] Per-game language selector and non-destructive VFS overlay for translation & dubbing mods (DS1 & DS2).
- [x] Touch controls for these games, controller support, in-game side menu.
- [x] Vulkan driver manager (Turnip / PanVK / system) with automatic fallback.
- [x] Resolution below 1x (360p / 540p), CAS, FSR 1, FXAA.
- [x] ZeroFG v1.1.0 frame generation with a Mali / Qualcomm compatibility backend.
- [x] Mali Valhall optimizations (fp16, R11G11B10, MSAA 2x → 1x, `7e3` shortcut, driver quirks).
- [x] Black stripe / right-edge bar at 540p and 360p fixed on Mali and Adreno.
- [x] 1440p / 4K world-loading crashes fixed on Mali (DS1 & DS2).

**Next**
- [ ] **In-app auto-updater** with release changelog preview in all 3 languages (EN / PT-BR / ES) and one-tap APK download/install.
- [ ] **DS2 720p60 on upper-mid phones** (Poco X6 Pro class): further reduce draw-call / deferred-lighting GPU and CPU cost.
- [ ] Native support for **Dark Souls: Prepare To Die Edition** (`default.xex`) alongside DS1 base.
- [ ] Fix the cut left side at DS2 1440p and the small leftovers (green bar at DS1 360p, dark edge at DS1 720p).
- [ ] Hardware AFRC on Mali Valhall v10+ (G615 / G715 / G720).
- [ ] Wider device testing (Snapdragon 8 Gen 2/3/Elite, Exynos/Xclipse, Tensor).
- [ ] Widescreen (more of the scene on screens wider than 16:9).

## Building

The SDK is not part of this repository: `tools/setup-sdk.sh` fetches ReXGlue SDK at the pinned commit and
`tools/apply-sdk-patches.sh` applies the Android patches in [`patches/`](patches). Then run the code generator once with
your own `default.xex` files (`tools/codegen.sh`) and build:

```bash
bash tools/setup-sdk.sh
bash tools/codegen.sh            # needs your own game files in assets/
./gradlew assembleDebug -Pds.buildDs2=true
```

Technical notes (Portuguese): [docs/TECHNICAL.pt-BR.md](docs/TECHNICAL.pt-BR.md), [PROGRESS.md](PROGRESS.md).

## Credits

- [ReXGlue SDK](https://github.com/iExplosiveRage/rexglue-sdk) (iExplosiveRage) and the Xenia project — runtime, kernel and Xenos GPU.
- Dragon Fury / Dragon Burst / Zandatsu ports — Android base and Mali work reused here.
- AMD FidelityFX (CAS, FSR 1), ZeroFG, libadrenotools, Mesa Turnip and PanVK.

## How to Credit

If you fork, redistribute, or reuse code authored by **DFD (dfdx047)** from Bonfire, keep [LICENSE](LICENSE), [NOTICE](NOTICE), the copyright/SPDX headers in files authored by **DFD (dfdx047)**, and the attribution in the **About** screen (GPLv3 **Section 7(b)** additional term for DFD (dfdx047)'s contributions only — see [NOTICE](NOTICE)), crediting **DFD (dfdx047)** ([https://github.com/dfdx047/Bonfire](https://github.com/dfdx047/Bonfire)) alongside all third-party projects.

## License

Bonfire is licensed under the **GNU General Public License v3.0** ([LICENSE](LICENSE)). The ReXGlue SDK (BSD-3-Clause, derived from Xenia), DXVK (zlib) and other third-party components keep their own licenses. Code adapted from ds2-sotfs-recomp / ds3-recomp (GPL-3.0) and from gow3_android_daedalus_fork / tlou-remastered-android (GPL-2.0-or-later) is used under GPL-3.0. No game files are included: you need your own copy of the games.

Made by **dfdx047** · [Ko-fi](https://ko-fi.com/dfdx047) · [YouTube](https://www.youtube.com/@DFDX47) · [Discord](https://discord.gg/nXSANX9V6k)
