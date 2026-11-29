# Visual Pinball X for Meta Quest 2 (performance build)

A modified build of [Visual Pinball X](https://github.com/vpinball/vpinball) (BGFX / Android) tuned to run tables smoothly in VR on a **Meta Quest 2**: 72 Hz at near-native resolution, simpler table setup through a plain folder on the headset, and one-hand flipper controls.

This repository only contains **the files changed from upstream vpinball**, as plain files and as patches. To build it, apply them to a vpinball checkout (see [Building](#building)).

License: GPLv3+, the same as Visual Pinball. See [LICENSE.md](LICENSE.md).

---

## Installing tables, ROMs and nvram

Copy your content to the headset's shared storage (USB, `adb push` or SideQuest):

```
/sdcard/vpx/                  <- table root (scanned recursively)
/sdcard/vpx/tables/           <- put your .vpx / .vpz / .zip tables here (any subfolder works)
/sdcard/vpx/roms/             <- PinMAME ROM zips (e.g. afm_113b.zip), do not unzip
/sdcard/vpx/nvram/            <- PinMAME nvram files (.nv), optional (high scores / settings)
```

- On first launch the app asks for **"All files access"**. Grant it, or the folder can't be read.
- The PinMAME path defaults to `/sdcard/vpx`, so `roms/` and `nvram/` are found without any setup.
- A table packed as a `.zip` that contains the `.vpx` can be played directly, without extracting it.
- Example: `adb push "Attack from Mars.vpx" /sdcard/vpx/tables/` and `adb push afm_113b.zip /sdcard/vpx/roms/`

The app ships **no tables and no ROMs**. Get tables from their authors' sites, and only use ROMs you are entitled to.

---

## Controls (Quest Touch controllers)

Changed from upstream:

| Input | Action |
|---|---|
| **Left trigger** | Left flipper |
| **Right trigger** | Right flipper |
| **Left grip** | Right flipper (*new*: one-hand play) |
| **Right grip** | Left flipper (*new*: one-hand play) |
| **Left menu button** | **Spawn an extra ball** (*new*: multiball and stress test, works on any table) |

So you can play with one hand: on each controller the trigger flips its own side and the grip flips the other side.

Unchanged from upstream:

| Input | Action |
|---|---|
| Right thumbstick (pull back / release) | Plunger |
| Right thumbstick click | Launch ball |
| Left thumbstick click | Recenter view |
| A / B (right controller) | Start / Add credit |
| X / Y (left controller) | In-game menu / Exit table |

Keyboard (when testing on desktop): **N** spawns an extra ball.

Nudging with the thumbstick is off by default on Quest, so stick drift can't move the table.

---

## What was changed

**Rendering and performance (Quest 2 / Adreno 650)**
- **Single-pass stereo:** both eyes are rendered in one pass with `GL_OVR_multiview2`. This needed changes to bgfx, shaderc and the vertex shaders.
- **Fixed foveated rendering:** level high, using `XR_FB_foveation`.
- **Opt-in MSAA resolved in tile memory**, using `GL_OVR_multiview_multisampled_render_to_texture`.
- **Half-float precision:** the material fragment shaders are compiled with `mediump` (FP16 on Adreno).
- **Smaller render targets:** the HDR scene targets use the 32-bit `RG11B10F` format instead of `RGBA16F`.
- **Full-screen passes disabled in VR:** bloom, FXAA/SMAA, sharpen, screen-space reflections and motion blur.
- **Lighter defaults:**
  - render scale 0.9 at 72 Hz;
  - reflections "Balls Only" on mobile;
  - textures capped at 2048 px;
  - CPU/GPU performance levels and thread hints set through OpenXR.

**App / usability**
- Tables are read from `/sdcard/vpx`, using the "All files access" permission. No import step is needed.
- Zipped tables are supported, along with their preview thumbnails.
- The PinMAME path defaults to `/sdcard/vpx`.
- Optional "portable" build: tables, ROMs and nvram are bundled into the APK and unpacked to `/sdcard/vpx` on first launch (`BundleInstaller.kt`). Only use this with content you are allowed to redistribute.

**Bonus: procedural tower table** (`tower/`)
- `gen_tower.py` generates a 10-floor table from a random seed. Each floor has its own flippers, bumpers and lift saucer, plus a jackpot on the top floor. It builds on the stock `blankTable.vpx` and uses [vpxtool](https://github.com/francisdb/vpxtool) to assemble the result.
- To generate one:
  ```
  vpxtool extract blankTable.vpx
  python gen_tower.py <seed>
  vpxtool assemble out tower.vpx
  ```

---

## Repository layout

```
vpinball/                    changed and new files, at their upstream paths
patches/vpinball-quest.patch the same changes as one diff against upstream vpinball
patches/bgfx-quest.patch     bgfx renderer_gl / glimports (multiview MSAA) + shaderc (multiview, mediump)
tools/                       build / install helpers (Windows + adb)
tower/                       procedural tower table generator
```

## Building

1. Clone upstream [vpinball](https://github.com/vpinball/vpinball). Build the Android (arm64-v8a) external dependencies as described in its docs.
2. Apply `patches/vpinball-quest.patch` with `git apply`. Alternatively, copy the `vpinball/` folder over the checkout.
3. Apply `patches/bgfx-quest.patch` to the bgfx tree inside `external/android-arm64-v8a/Release/bgfx/bgfx.cmake/bgfx`. Then rebuild bgfx and shaderc, and regenerate the shaders.
4. Build the native library (NDK), then the APK: `tools/build_quest.ps1 -Configuration Release -Install`
5. Optional: `tools/quest_gpu_boost.bat` raises the GPU clock until the headset reboots.

## Credits

Visual Pinball X by the Visual Pinball team and contributors. The Quest changes in this repository are built on their work. bgfx by Branimir Karadžić. PinMAME by the PinMAME team.
