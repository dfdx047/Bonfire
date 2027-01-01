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

**Bonfire** runs four versions of Dark Souls natively on Android, from a single launcher:

| Game | Original version | How it runs |
|---|---|---|
| **Dark Souls** | Xbox 360 | PowerPC statically recompiled to ARM64, on top of the [ReXGlue SDK](https://github.com/iExplosiveRage/rexglue-sdk) |
| **Dark Souls II: Scholar of the First Sin** | Xbox 360 | the same |
| **Dark Souls: Prepare to Die Edition** | PC | x86 statically recompiled to ARM64, with DXVK |
| **Dark Souls III** | PS4 | x86-64 translated ahead of time to ARM64 (AOT), with its own runtime |

There is no emulated CPU: each game's code is already compiled for ARM64. Graphics go through Vulkan (system driver,
Turnip or PanVK), with a launcher made for phones and handhelds, touch controls built for these games, gamepad support,
upscalers and frame generation.

> [!IMPORTANT]
> Fan project, not affiliated with FromSoftware or Bandai Namco. All trademarks belong to their owners.
> **The app contains no game data.** You need your own legal copy of each game, imported from the launcher.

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

- **Native code, no CPU emulation** in all four games.
- **One launcher for the four games** ("Fogueira"), in English, Portuguese and Spanish: game import (folder, ISO, XEX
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
- **Sound in every game**, with the launcher's volume and silence in the background.
- **Dynamic resolution (DRS)** in the Xbox 360 games and heat control in Dark Souls III.
- **Dark Souls III in Brazilian Portuguese**, switched on the game's page, and the **1.03 update** installed from the launcher (`.PKG`).
- **Saves for all four games**: export and import, with a folder of yours for each game, an automatic copy when you leave, a short history for
  Dark Souls on PC and optional sync.
- **The right version of each game**: the **Games** tab gives the edition, region and code of the copy that works.

## Requirements

| | |
|---|---|
| Android | 11 or newer (API 30+), 64-bit (arm64-v8a) |
| GPU | Vulkan 1.1: Adreno 610+ (system driver or Turnip), Mali-G57+ (Valhall). Dark Souls III needs a stronger GPU |
| RAM | 4 GB minimum (Mi A3), 8 GB+ recommended |
| Storage | ~4 GB (DS1) + ~7 GB (DS2 + DLC) + ~4 GB (DS1 PC) + ~25 GB (DS3) free |
| Game files | Your own copies: Xbox 360 DS1, American disc Rev 1 (Media ID `23025213`); Xbox 360 DS2 Scholar of the First Sin, American, disc 1 (Media ID `458B3E06`) and disc 2 (Compatibility Pack); Dark Souls: Prepare to Die Edition for PC, Steam edition on its last update (the Remastered does not work); Dark Souls III: The Fire Fades Edition for PS4, European, `CUSA07439` (update 1.03 optional) |

## Installing

1. Download the latest APK from [Releases](https://github.com/dfdx047/Bonfire/releases) and install it.
2. Open **Bonfire**, go to **Games** and import each game. The launcher takes a folder or ISO (Xbox 360), a folder or ZIP (PC) and a `.PKG` or folder (PS4), and tells you when a copy is from a revision that does not work.
3. Pick a preset in **Settings** (the launcher suggests one for your GPU) and press **Start**.

> [!NOTE]
> Each version installs **directly over** the previous one, keeping saves and games.

## Performance (v0.6.3)

Same scene and same save in each row (the first area of each game), 60 s per run, with the preset the launcher suggests. The v0.6.2
column was measured on the same bench.

| Device | Game | v0.6.2 | v0.6.3 |
|---|---|---:|---:|
| Retroid Pocket 5 (Adreno 650) | Dark Souls (Xbox 360), 720p | 24.7 | **30** |
| | Dark Souls II (Xbox 360), 720p | 30 | **30** |
| | Dark Souls (PC) | 41 | **56** |
| RG Cube (Mali-G57) | Dark Souls (Xbox 360), 360p | 16.5 | **30** |
| | Dark Souls II (Xbox 360), 360p | 20.3 | **23–25** |
| | Dark Souls (PC) | 36 | **36** |
| Xiaomi Mi A3 (Adreno 610) | Dark Souls (Xbox 360), 360p | 19.6 | **30** (1) |
| | Dark Souls II (Xbox 360), 360p | 19.9 | **22–24** |
| | Dark Souls (PC) | 5.9 | **11.7** |
| Poco X6 Pro (Mali-G615) | Dark Souls III, 360p | (2) | **29–30** |

(1) Normal game speed, with 15 new images per second: the others are in-betweens the game itself makes when the GPU cannot keep up.
Heavier areas can run below these numbers.

(2) No comparable v0.6.2 measurement in this scene. Measured at the Cemetery of Ash, with the preset the launcher picks for Mali. Dark Souls III needs
a stronger GPU than those of the Mi A3 and the RG Cube.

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
- [x] Dark Souls: Prepare to Die Edition (PC) and Dark Souls III (PS4) in the same app.
- [x] New version notice with the notes in 3 languages and APK download.
- [x] Dark Souls on PC with sound.
- [x] Dark Souls III: 1.03 update from the launcher, Brazilian Portuguese, and close to 30 FPS on the Poco X6 Pro.
- [x] Saves export and import for all four games.

**Next**
- [ ] Dark Souls III: measure more areas than the Cemetery of Ash and fix the flat water in the light preset.
- [ ] **Native Direct3D renderer** for the Xbox 360 DS1 and DS2, without emulating the console's GPU (being studied).
- [ ] **DS2 720p60 on upper-mid phones** (Poco X6 Pro class): further reduce draw-call / deferred-lighting GPU and CPU cost.
- [ ] Fix the cut left side at DS2 1440p and the small leftovers (green bar at DS1 360p, dark edge at DS1 720p).
- [ ] Wider device testing (Snapdragon 8 Gen 2/3/Elite, Exynos/Xclipse, Tensor).
- [ ] Hardware AFRC on Mali Valhall v10+ (G615 / G715 / G720).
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
- [darksouls-odin-lite](https://github.com/baey825-gif/darksouls-odin-lite) (baey825-gif, GPL-3.0): sound engine of Dark Souls on PC.
- [ds2-sotfs-recomp](https://github.com/Lazaer-YZY/ds2-sotfs-recomp) (GPL-3.0): DS2's GPU waits and image rotation at presentation.
- [DXVK](https://github.com/doitsujin/dxvk) (zlib): Direct3D of Dark Souls on PC over Vulkan.
- AMD FidelityFX (CAS, FSR 1), ZeroFG, libadrenotools, Mesa Turnip and PanVK.

## How to Credit

If you fork, redistribute, or reuse code authored by **DFD (dfdx047)** from Bonfire, keep [LICENSE](LICENSE), [NOTICE](NOTICE), the copyright/SPDX headers in files authored by **DFD (dfdx047)**, and the attribution in the **About** screen (GPLv3 **Section 7(b)** additional term for DFD (dfdx047)'s contributions only — see [NOTICE](NOTICE)), crediting **DFD (dfdx047)** ([https://github.com/dfdx047/Bonfire](https://github.com/dfdx047/Bonfire)) alongside all third-party projects.

## License

Bonfire is licensed under the **GNU General Public License v3.0** ([LICENSE](LICENSE)). The ReXGlue SDK (BSD-3-Clause, derived from Xenia), DXVK (zlib) and other third-party components keep their own licenses. Code adapted from ds2-sotfs-recomp / ds3-recomp (GPL-3.0) and from gow3_android_daedalus_fork / tlou-remastered-android (GPL-2.0-or-later) is used under GPL-3.0. No game files are included: you need your own copy of the games.

Made by **dfdx047** · [Ko-fi](https://ko-fi.com/dfdx047) · [YouTube](https://www.youtube.com/@DFDX47) · [Discord](https://discord.gg/nXSANX9V6k)
