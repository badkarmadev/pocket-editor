<p align="center">
  <img src="docs/icon.svg" width="112" alt="Pocket Editor icon">
</p>

<h1 align="center">Pocket Editor</h1>

<p align="center">
  A small, quick photo editor for Android: looks, light and crop, in the spirit of the editor on the iPhone.<br>
  Plain Java and the Android SDK only — no Gradle, no libraries, a ~130 KB APK.
</p>

<p align="center">
  <a href="https://github.com/badkarmadev/pocket-editor/releases/latest"><img src="docs/get-it-on-github.svg" height="64" alt="Get it on GitHub"></a>
</p>

<p align="center">
  <img alt="Latest release" src="https://img.shields.io/github/v/release/badkarmadev/pocket-editor?label=release">
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?logo=android&logoColor=white">
  <img alt="APK size" src="https://img.shields.io/badge/APK-~130%20KB-informational">
  <img alt="Licence: MIT" src="https://img.shields.io/badge/licence-MIT-blue">
</p>

<p align="center">
  <img src="docs/screenshots/looks.png" width="24%" alt="Looks">
  <img src="docs/screenshots/light.png" width="24%" alt="Light">
  <img src="docs/screenshots/crop.png" width="24%" alt="Crop">
  <img src="docs/screenshots/carve.png" width="24%" alt="Seam carving">
</p>

<p align="center">
  <a href="docs/demo.mp4"><img src="docs/demo-preview.gif" width="300" alt="Swiping through looks"></a><br>
  <a href="docs/demo.mp4"><b>▶ Watch the one-minute demo</b></a> (60 fps, recorded on a phone)
</p>

## Features

**Looks** — 14 presets in a scrolling row: Natural, Golden, Lakeside, Faded, Vivid, Noir, Sunset, Frost, Film, Matte, Drama, Mono, Retro and Pastel.
Swipe the photo and the next look sweeps across it from the side you swipe towards, the way it does in the iPhone's editor; or tap a thumbnail.
A look is just a set of Light slider values, so you can open Light and see (and change) exactly what it did. The strength ruler scales it.

**Light** — 18 adjustments, each on one ruler:
exposure, brightness, contrast, highlights, darks, shadows, saturation, vibrance, warmth, tint, black point,
posterize, sharpness, clarity, grain, noise reduction, vignette and **seam carving** (experimental, see below).
Tap the selected adjustment again to switch it off and compare.

**Crop** — straighten (±45°, with a fine grid while you turn), free or fixed aspect (1:1, 4:5, 3:2, 16:9 — they stand up on a tall photo),
flip and quarter turns with a 3D animation, and a frame you drag by its corners, sides or middle.

**And** —
rulers with inertia, double-tap a ruler to reset it ·
undo and redo for the last 50 steps · one-tap Reset (undoable) ·
press and hold the photo to see the original ·
English and Russian, following the system language ·
open photos from the app, or share / “Edit with” from the gallery ·
saves a full-resolution JPEG (up to 4096 px) to *Pictures/Pocket Editor*.

### Seam carving (experimental)

The last Light ruler resizes the picture by its content ([Avidan & Shamir, 2007](https://dl.acm.org/doi/10.1145/1276377.1276390)):
to the right the photo gets narrower, to the left lower, by up to half. Instead of squeezing everything, it takes out the
lines of pixels with the least detail — sky, water, walls — so that people and buildings keep their shape.
The seams are found once on a ~320 px copy; any amount is then a single pass at any resolution, so the ruler stays live.

### Metadata and AI-generated pictures

Every saved file is encoded afresh and then stripped: EXIF, XMP, IPTC, C2PA / JUMBF content credentials, comments and
any other application block are cut out of the JPEG; only the JFIF header and the ICC colour profile stay.

When you open a picture, Pocket Editor looks for signs that it was made by an AI model — C2PA manifests, the IPTC
`trainedAlgorithmicMedia` source type, generator names (Midjourney, DALL·E, Stable Diffusion, Firefly…), prompt blocks.
If it finds any, it tells you, and the saved file leaves with **no metadata at all**. For an ordinary photo the capture
details (date, camera, lens, exposure) are written back — the location never is.

## Install

Download the APK from the [latest release](https://github.com/badkarmadev/pocket-editor/releases/latest) and open it on your phone
(allow installing from your browser or file manager when Android asks). Android 8.0 or newer.

## Build from source

You need a JDK (17 or newer) and the Android SDK with a platform and build-tools — Android Studio's SDK will do.
The SDK is found through `ANDROID_HOME`, or in `%LOCALAPPDATA%\Android\Sdk`.

```powershell
.\build.ps1            # build\PocketEditor.apk, signed with a local debug key
.\build.ps1 -Install   # build, install with adb and launch
.\build.ps1 -Release   # build\PocketEditor-<version>.apk, signed with your release key
```

There is no Gradle: the script runs `aapt2` (resources) → `javac` → `d8` → `zipalign` → `apksigner`, in about ten seconds.
The first `-Release` build makes `release.keystore` and `keystore.properties`; they are git-ignored — back them up,
as every update must be signed with the same key.

## How it works

| File | What it does |
|---|---|
| [`MainActivity`](src/app/pocketeditor/MainActivity.java) | The whole UI, built in code; opening, saving, undo |
| [`EditState`](src/app/pocketeditor/EditState.java) | Every setting; the looks as slider values |
| [`Processor`](src/app/pocketeditor/Processor.java) | The light adjustments, pixel by pixel on all cores: a tone table, colour, blur-based detail, grain |
| [`SeamCarver`](src/app/pocketeditor/SeamCarver.java) | Content-aware resizing |
| [`Engine`](src/app/pocketeditor/Engine.java) | Renders the preview in the background; only the latest request counts |
| [`Renderer`](src/app/pocketeditor/Renderer.java) | Geometry (turn, flip, straighten, crop) and vignette, for preview and export |
| [`Metadata`](src/app/pocketeditor/Metadata.java) | AI detection and metadata stripping |
| [`PhotoView`](src/app/pocketeditor/PhotoView.java) | The photo: swipe-to-sweep, hold to compare, the crop frame and its animations |
| [`History`](src/app/pocketeditor/History.java) | Undo / redo |
| `RulerView`, `ChipView`, `ThumbView`, `TabView` | The controls |

The preview works on a copy of up to 1440 px. The blurs that sharpening, clarity and noise reduction need are made once
per photo, so moving a slider costs one pass over the pixels. Saving decodes the original again at full size and runs the same code.

## Licence

Code: [MIT](LICENSE). The photos in the screenshots and the demo were taken in Astana by the author and are not part of the licence.
