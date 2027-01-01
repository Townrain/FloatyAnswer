# Third-party notices

## AndroidLiquidGlass / Backdrop

- Source: https://github.com/Kyant0/AndroidLiquidGlass (branch `kmp`)
- Author: Kyant0 and contributors
- License: Apache License 2.0 (see [LICENSES/LICENSE-AndroidLiquidGlass.txt](LICENSES/LICENSE-AndroidLiquidGlass.txt))

This project vendors and adapts the following source files for Jetpack Compose 1.8 / Kotlin 2.1.20:

- `app/src/main/java/com/kyant/backdrop/**` — Backdrop rendering pipeline,
  `drawBackdrop`, `layerBackdrop`, `rememberCombinedBackdrop`, `lens`,
  `blur`, `vibrancy`, `Highlight`, `Shadow`, `InnerShadow` and their modifiers.
- `app/src/main/java/com/hwb/aianswerer/ui/navigation/DampedDragAnimation.kt`
- `app/src/main/java/com/hwb/aianswerer/ui/navigation/DragGestureInspector.kt`
- `app/src/main/java/com/hwb/aianswerer/ui/navigation/InteractiveHighlight.kt`

Changes from upstream: expect/actual Android implementations merged into single
Android source files; Kotlin 2.2 context parameter in `LayerRecorder.kt` replaced
with a regular parameter; Compose 1.10-only APIs (`toColorLong`, `nativePaint`,
`GraphicsLayerScope.blendMode/colorFilter`, `com.kyant.shapes`) replaced or removed;
`kotlin.time.Clock` replaced by `System.currentTimeMillis()`; `awaitFrame` implemented
with Compose `withFrameNanos`.

## Miuix

- Source: https://github.com/compose-miuix-ui/miuix
- Author: compose-miuix-ui contributors
- License: Apache License 2.0 (see [LICENSES/LICENSE-AndroidLiquidGlass.txt](LICENSES/LICENSE-AndroidLiquidGlass.txt))

This project adapts the following Miuix ideas/code for Jetpack Compose 1.8 / Kotlin 2.1.20:

- `app/src/main/java/com/hwb/aianswerer/ui/navigation/CollapsingTopAppBar.kt` —
  exit-until-collapsed nested-scroll behavior, fling settle/snap logic and large-title
  collapse layout adapted from Miuix `TopAppBar.kt`.
- `app/src/main/java/com/kyant/backdrop/effects/ProgressiveBlur.kt` — a compact
  two-pass AGSL progressive blur implemented in the local Backdrop effect DSL, inspired by
  Miuix `miuix-blur`'s gradient-driven blur approach (not the full multi-tier pipeline).

Changes from upstream: Miuix APIs were reduced to the pieces needed by FloatyAnswer's
existing `Th` theme and vendored `com.kyant.backdrop` pipeline; system bar insets, top-band
capture bounds and the home `AI Answer` wordmark were integrated locally.

## opencode provider icons

- Source: https://github.com/anomalyco/opencode
- Author: opencode contributors (anomalyco/opencode)
- License: MIT License (Copyright (c) 2025 opencode)

Provider brand icons used in the model provider list are converted from opencode's
monochrome SVG icons (`packages/ui/src/assets/icons/provider/*.svg`) into Android vector
drawables (`app/src/main/res/drawable/ic_provider_*.xml`, excluding `ic_provider_ollama.xml`).
Changes from upstream: SVG paths converted to Android VectorDrawable XML with `currentColor`
replaced by a `#FF000000` fill/stroke that the app tints dynamically at render time using
contrast-adapted brand colours (or theme-adaptive monochrome/muted inactive tints); oversized
paths were simplified for Android Lint compliance, duplicate brand variants were deduplicated,
and full-bleed icons received optical viewport padding; the 302.AI icon, which uses hard-coded
brand colours, was not included.

## Simple Icons (Ollama icon)

- Source: https://github.com/simple-icons/simple-icons (`icons/ollama.svg`)
- Author: Simple Icons Collaborators
- License: CC0 1.0 Universal (Public Domain Dedication)

`app/src/main/res/drawable/ic_provider_ollama.xml` is converted from Simple Icons' monochrome
Ollama llama SVG (`icons/ollama.svg`) into an Android VectorDrawable with centered optical
viewport padding and path simplification, tinted dynamically at render time by the app.

## AnsIt Root capture implementation

- Source: https://github.com/AntiOblivionis/AnsIt
- Author: AntiOblivionis
- License: MIT License (see [LICENSES/LICENSE-AnsIt.txt](LICENSES/LICENSE-AnsIt.txt))

The following file adapts the Root `app_process` display-capture approach (physical display
resolution across Android 12–16 and `ScreenCapture` / `SurfaceControl` reflection) from AnsIt:

- `app/src/main/java/com/hwb/aianswerer/capture/root/RootCaptureMain.java` — Root `app_process`
  display capture endpoint behind a per-session random abstract socket with peer-UID verification.

Changes from upstream: integrates with FloatyAnswer's existing floating pill and OCR / VLM
pipeline while keeping all network requests, API keys, and UI inside the regular app process.
AnsIt's `FLAG_SECURE` capture bypass, SystemUI LSPosed/Xposed trigger, URI trigger, and
root-rendered `SurfaceControl` answer overlay are intentionally not included.

## Shizuku monochrome icon

- Source: https://github.com/RikkaApps/Shizuku (`manager/src/main/res/drawable/ic_system_icon.xml`)
- Author: RikkaApps
- License: Apache License 2.0 (see [LICENSES/LICENSE-AndroidLiquidGlass.txt](LICENSES/LICENSE-AndroidLiquidGlass.txt))

`IcDirectShot` in `app/src/main/java/com/hwb/aianswerer/ui/components/FloatingComponents.kt`
uses Shizuku's monochrome hexagon-silhouette vector path (tinted dynamically by theme) for the
Shizuku direct-capture quick toggle in the floating quick panel.
