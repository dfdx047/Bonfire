# Changelog

**English** · [Português](CHANGELOG.pt-BR.md) · [Español](CHANGELOG.es.md)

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
