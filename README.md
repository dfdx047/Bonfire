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
</p>

<p align="center">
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
  and the DS2 DLC installer), per-game settings, saves backup/restore, achievements, launcher music and full gamepad
  navigation.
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

1. Download `Bonfire-v0.4.3.apk` from [Releases](https://github.com/dfdx047/Bonfire/releases) and install it.
2. Open **Bonfire**, go to **Games** and import each game (folder or ISO). DS2's DLC can be imported from the same screen.
3. Pick a preset in **Settings** (the launcher suggests one for your GPU) and press **Start**.

> [!NOTE]
> 0.4.3 changes the package name to `com.dfdx047.bonfire`. It installs **next to** older test builds instead of
> over them, and the game files now live in `Android/data/com.dfdx047.bonfire/files`. Move or re-import your game
> folders and saves once.

## Performance (v0.4.3)

Measured in-game (3D world, camera moving) with the built-in benchmark: average FPS over 5 s and the GPU time per frame.

### Poco X6 Pro (Dimensity 8300 Ultra, Mali-G615 MC6, driver r44p1, Android 16, 120 Hz)

**DS1**

| Resolution | Upscaler / AA | FPS | GPU ms | Notes |
|---|---|---:|---:|---|
| 360p (50 %) | bilinear | **30.0** | 14.5 | stable |
| 540p (75 %) | CAS / bilinear / FSR / FXAA / FXAA Extreme / stretch | **30.0** | 18.4–18.6 | stable, no artifacts |
| 720p (100 %) | CAS / FSR / FXAA / stretch | **30.0** | 24–27 | stable |
| 720p + ZeroFG ReallyZero | CAS | 27.7 → **~55 on screen** | 21–27 | 0 dropped generated frames |
| 720p + ZeroFG Zero | CAS | 26.4 → **~52 on screen** | 25 | |
| 1440p (2x) | FSR + FXAA | — | — | **crashes when loading the world** |
| 4K (3x) | FSR | 15.2 | 63 | GPU-bound |
| 720p safe GPU mode | CAS | 10.6 | 67 | debug mode only |

**DS2 SotFS** (Things Betwixt)

| Resolution | FPS limit | FPS | GPU ms | Notes |
|---|---|---:|---:|---|
| 360p (50 %) | 30 / 60 | 29.6 / **39.3** | 23–25 | |
| 540p (75 %) | 30 / 60 / unlimited | 22.5–29.5 | 31–35 | GPU-bound |
| 720p (100 %) | 30 / 60 | **27–28** | 34 | was 23 FPS / 41.5 ms before the 0.4.3 texture fix |
| 1440p (2x) | 30 / 60 | 7.3–7.8 | 132 | left side of the image is cut |
| 4K (3x) | 30 | — | — | **crashes when loading the world** |

Audio had **0 underruns** in every run. On this phone DS2 at 720p is limited by both the GPU (~34 ms) and the main
CPU thread (~26 ms per frame); 720p60 needs more work (see the roadmap).

### Anbernic RG Cube (Unisoc T820, Mali-G57 MC4, Android 13) and Xiaomi Mi A3 (Adreno 610)

DS1 at 360p, 540p and 720p (optimized and safe GPU mode) was checked after the 0.4.3 fixes: the vertical black
stripe and the black bar on the right edge are gone. DS1 runs at 26–31 FPS on the RG Cube at 540p/720p.

## Roadmap

**Done**
- [x] Static recompilation of DS1 and DS2 SotFS for ARM64, both games booting to gameplay.
- [x] Unified launcher, 3 languages, game import, DS2 DLC installer, saves backup, achievements.
- [x] Touch controls for these games, controller support, in-game side menu.
- [x] Vulkan driver manager (Turnip / PanVK / system) with automatic fallback.
- [x] Resolution below 1x (360p / 540p), CAS, FSR 1, FXAA.
- [x] ZeroFG v1.1.0 frame generation with a Mali / Qualcomm compatibility backend.
- [x] Mali Valhall optimizations (fp16, R11G11B10, MSAA 2x → 1x, driver quirks).
- [x] Black stripe / right-edge bar at 540p and 360p fixed on Mali and Adreno.

**Next**
- [ ] **DS2 720p60 on upper-mid phones** (Poco X6 Pro class): remove the remaining memory resolves (~11 ms), the
      resolve → texture shortcut for R11G11B10 and D24S8 targets, the two heaviest 1280x720 passes, and main-thread CPU time.
- [ ] Fix the crash at 1440p / 4K on Mali (large scaled-resolve buffer without sparse binding).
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

Made by **dfdx047** · [Ko-fi](https://ko-fi.com/dfdx047) · [YouTube](https://www.youtube.com/@DFDX47) · [Discord](https://discord.gg/nXSANX9V6k)
