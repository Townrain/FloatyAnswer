<h1 align="center">FloatyAnswer</h1>

<p align="center">
  Android floating-window study &amp; Q&amp;A assistant · Shizuku silent read/capture, Root silent capture, direct VLM, web search, and in-card follow-ups
</p>

<p align="center">
  <a href="https://github.com/Townrain/FloatyAnswer/releases"><img alt="GitHub Release" src="https://img.shields.io/github/v/release/Townrain/FloatyAnswer"></a>
  <a href="https://github.com/Townrain/FloatyAnswer/stargazers"><img alt="GitHub Stars" src="https://img.shields.io/github/stars/Townrain/FloatyAnswer"></a>
  <a href="https://github.com/Townrain/FloatyAnswer/actions"><img alt="Build Status" src="https://img.shields.io/github/actions/workflow/status/Townrain/FloatyAnswer/android_build.yml"></a>
  <a href="/LICENSE"><img alt="License" src="https://img.shields.io/badge/License-AGPLv3-blue"></a>
</p>

<p align="center">
  <a href="README.md">中文</a> | English
</p>

> Forked from [wb-hwang/AIAnswerer-Android](https://github.com/wb-hwang/AIAnswerer-Android) (MIT, unmaintained since Oct 2025) and actively rebuilt here.

## Overview

FloatyAnswer is a local-first Android overlay assistant (Android 10+) for practicing and reviewing questions without leaving the current app. Tap the edge-docked pill to capture a question via local OCR, a vision-language model (VLM), Accessibility screen reading, **Shizuku screen-read-first with automatic silent screenshot fallback**, or optional **Root silent capture**, then query your own LLM API for answers and explanations.

All API keys are stored locally using `EncryptedSharedPreferences`. Requests go directly from your device to the providers you configure.

<p align="center">
  <img alt="FloatyAnswer Showcase: Model Providers, Capture Channels, and Floating Quick Panel" src="docs/showcase-hero.webp" width="100%" />
  <br />
  <sub>Left: 69 model providers &amp; routing · Center: Default / Shizuku / Root capture channels · Right: Edge-docked pill &amp; 6-action quick panel</sub>
</p>

## Key Capabilities

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/features-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="docs/features-light.svg" />
  <img alt="FloatyAnswer Features Overview" src="docs/features-light.svg" width="100%" />
</picture>

<details>
<summary>Capture modes &amp; 5-window overlay gesture guide</summary>

### Capture Modes

| Mode | How It Works | Best For |
| :--- | :--- | :--- |
| **Screenshot Mode** (default) | Tap the pill to capture with full-screen, per-question, or fixed single-region crop; supports single-pass same-model direct VLM | General practice &amp; image/formula questions |
| **Record Mode** | Capture multiple pages in sequence with automatic deduplication and 1–50 concurrent workers solving in the background | Multi-question sets &amp; continuous drills |
| **Multi-Image Mode** | Capture consecutive pages of one long question, merge &amp; deduplicate context, and submit once | Long reading passages &amp; multi-page problems |
| **Screen Read / Shizuku Mode** | Accessibility text reading, or Shizuku (no repeated capture dialogs): short-lived `UiAutomation` read first (respecting fixed-crop bounds), with silent `SharedMemory` screenshot fallback to VLM / OCR when needed | Fast text-first capture without casting prompts |
| **Root Mode** | On Android 12+, grant Root through your device’s Root manager and capture frames through the system display API without a MediaProjection prompt; frames use the existing OCR / VLM, crop, recording, and multi-image pipeline | Silent capture on a rooted device |

### 5-Window Overlay Gestures

| Gesture | Behavior |
| :--- | :--- |
| **Tap pill (Window A)** | Capture and solve (or append one page in Record / Multi-Image mode) |
| **Long-press pill (0.3s–3s)** | Toggle quick panel (Window B) for VLM, Web Search, Reasoning, Multi-Image, Record; Shizuku mode also adds **Direct** (skip screen read) |
| **Drag pill** | Move freely with edge snap; drop onto the bottom dismiss hotzone (Window E) to stop |
| **Tap answer card (Window C / D)** | Collapsed (Window C) shows compact summary (optional quiet mode &amp; auto-copy in Settings); expanded (Window D) shows full analysis with inline multi-turn follow-up |

</details>

## Quick Start

1. **Configure a provider**: open **Models → Model Providers**, enable a provider (e.g. DeepSeek or Custom OpenAI-compatible), enter your API key, add model(s), and save. Pick your language model (and optional VLM model) on the home screen.
2. **Pick a run mode**:
   - Stay on **Default Mode** for standard use;
   - Or, if [Shizuku](https://shizuku.rikka.app/) is active on your device, switch to **Shizuku Mode**, grant permission, and choose **Fallback VLM** or **Fallback OCR**.
   - On Android 12+ devices with Root, select **Root**. Grant access in your Root manager when starting answer mode; MediaProjection consent is not used, and you can tap the floating pill to capture silently.
3. **Start**: tap **Start Answer Mode**, grant overlay permission (plus screen-capture consent in Default Screenshot Mode), switch to your question page, and tap the pill.

<p align="center">
  <img alt="FloatyAnswer Floating Quick Panel and Anti-Screenshot Stealth Settings" src="docs/showcase-overlay.webp" width="100%" />
  <br />
  <sub>Left: Floating pill (Window A) &amp; long-press quick panel (Window B: Shizuku direct capture / Record / Multi-image / Reasoning / Search / VLM) · Right: Anti-screenshot stealth protection, auto-copy, and display settings</sub>
</p>

## Practical Boundaries

- **Shizuku Mode**: wireless-debugging Shizuku stops after a phone reboot and needs to be started again in the Shizuku app. Shizuku runs as shell (`uid 2000`) and **cannot bypass `FLAG_SECURE`** on protected screens (when screenshot capture returns black/empty, FloatyAnswer only falls back to screen-read text that passed the question and crop-scope checks; non-question or incomplete text is never sent to the model).
- **Overlay hiding** uses Android screenshot protection. On Android 12+, the app also asks the system to omit the overlay from screenshots and recordings. Devices that cannot omit the layer may show a black rectangle.
- **Root capture** respects the platform's `FLAG_SECURE` protection. Android versions and devices handle overlays differently. Captures may include floating windows and other unprotected content. With a cloud VLM enabled, the selected screen area may be sent to the configured service. Avoid capturing passwords, payment screens and other sensitive content.
- Changing the capture channel or area cancels undelivered frames and clears the previous selection. Leaving Root mode closes the capture session. To use Root again, stop Answer Mode, select Root and start a new session. Your device’s Root manager controls the system grant.
- **Local OCR languages**: only ML Kit Chinese/Latin recognition is bundled; enable VLM for Russian, Arabic, complex CJK, or formula-heavy pages.
- **Privacy & Disclaimer**: recognized text and (when VLM is enabled) screenshots are sent directly to your configured AI/search endpoints. Intended for study, self-testing, and research only—follow your local exam rules and laws.

## Tech Stack & Local Build

- Kotlin 2.1.20 · Jetpack Compose + Material3 · Gradle 8.9 · AGP 8.7.3 (`minSdk 29` / `targetSdk 35`)
- OkHttp 4.12 · Gson · MMKV + EncryptedSharedPreferences · ML Kit Chinese OCR · Shizuku SDK 13.1.5 · HiddenApiBypass 4.3

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build Debug APK (arm64-v8a + x86_64)
./gradlew assembleDebug

# Build Release APK (arm64-v8a, R8 minified; see local.properties.template for signing)
./gradlew assembleRelease
```

## Architecture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/architecture-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="docs/architecture-light.svg" />
  <img alt="FloatyAnswer Architecture" src="docs/architecture-light.svg" width="100%" />
</picture>

<details>
<summary>Interactive Mermaid diagram &amp; source file index</summary>

```mermaid
flowchart TB
    subgraph L1["UI & Overlay Layer (overlay/ · ui/)"]
        direction LR
        FW["5-Window Overlay (A/B/C/D/E)<br/>FloatingWindowService · Manager · ViewModel<br/>ComposeOverlayHost · PillGestureStateMachine"]
        UI["Main & Helper Activities<br/>MainActivity · SettingsPage · ImageCropActivity"]
    end

    subgraph L2["Capture & Pipeline Layer (capture/ · Pipeline)"]
        direction LR
        SHIZUKU["Shizuku & Root Silent Capture Backends<br/>ScreenCaptureBackend · ShizukuCaptureUserService · RootCaptureMain<br/>SharedMemory · UiAutomation · System display capture API"]
        CAP["Pipeline & Multi-Question Coordinators<br/>CaptureHandler · CapturePipeline<br/>RecordingCoordinator · ImageCollector"]
        FETCH["Parallel Answer Dispatcher<br/>AnswerFetcher (1-50 concurrency)"]
    end

    subgraph L3["AI & Tools Layer (api/)"]
        direction LR
        VLM["OCR & Vision (VLM)<br/>ML Kit · OpenAIVisionProvider · askVlmDirect"]
        LLM["OpenAI-Compatible Client<br/>OpenAIClient (SSE · Follow-up · 5-level JSON fallback)"]
        SEARCH["Web Search Tool Executor<br/>WebSearchToolExecutor (10 engines / ExaMCP)"]
    end

    subgraph L4["Config & Foundation Layer (config/ · providers/)"]
        direction LR
        CFG["Config Facade & Encrypted Storage<br/>AppConfig (6 subfiles · MMKV + EncryptedSP)"]
        PROV["Provider Catalog & Routing<br/>ProviderStorage · Resolver (69 providers · 1,430 models · overrides)"]
        HUB["Prompts & Theme Engine<br/>Constants (Prompt v2) · ThemeManager"]
    end

    FW --> SHIZUKU & CAP
    UI --> CAP & CFG
    SHIZUKU --> CAP
    CAP --> VLM & FETCH
    FETCH --> LLM
    VLM --> LLM
    LLM <-->|"tools ≤2 rounds"| SEARCH
    VLM & SEARCH --> CFG
    LLM --> PROV & HUB

    click FW href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/FloatingWindowService.kt" _blank
    click UI href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/MainActivity.kt" _blank
    click SHIZUKU href "https://github.com/Townrain/FloatyAnswer/tree/main/app/src/main/java/com/hwb/aianswerer/capture" _blank
    click CAP href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/CapturePipeline.kt" _blank
    click FETCH href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/AnswerFetcher.kt" _blank
    click VLM href "https://github.com/Townrain/FloatyAnswer/tree/main/app/src/main/java/com/hwb/aianswerer/api/vision" _blank
    click LLM href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/api/OpenAIClient.kt" _blank
    click SEARCH href "https://github.com/Townrain/FloatyAnswer/tree/main/app/src/main/java/com/hwb/aianswerer/api/search" _blank
    click CFG href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/config/AppConfig.kt" _blank
    click PROV href "https://github.com/Townrain/FloatyAnswer/tree/main/app/src/main/java/com/hwb/aianswerer/providers" _blank
    click HUB href "https://github.com/Townrain/FloatyAnswer/blob/main/app/src/main/java/com/hwb/aianswerer/Constants.kt" _blank
```

| Layer | Core Modules | Source Paths |
| :--- | :--- | :--- |
| **UI & Overlay** | 5-Window Overlay (A–E) | [`FloatingWindowService.kt`](app/src/main/java/com/hwb/aianswerer/FloatingWindowService.kt) · [`FloatingWindowManager.kt`](app/src/main/java/com/hwb/aianswerer/FloatingWindowManager.kt) · [`FloatingWindowViewModel.kt`](app/src/main/java/com/hwb/aianswerer/FloatingWindowViewModel.kt) · [`overlay/`](app/src/main/java/com/hwb/aianswerer/overlay) · [`ui/components/FloatingAnswerCard.kt`](app/src/main/java/com/hwb/aianswerer/ui/components/FloatingAnswerCard.kt) |
| **UI & Overlay** | Main & Crop Activities | [`MainActivity.kt`](app/src/main/java/com/hwb/aianswerer/MainActivity.kt) · [`BaseActivity.kt`](app/src/main/java/com/hwb/aianswerer/BaseActivity.kt) · [`SettingsPage.kt`](app/src/main/java/com/hwb/aianswerer/ui/pages/SettingsPage.kt) · [`ImageCropActivity.kt`](app/src/main/java/com/hwb/aianswerer/ImageCropActivity.kt) |
| **Capture & Pipeline** | Shizuku, Root, Pipeline & Concurrency | [`capture/`](app/src/main/java/com/hwb/aianswerer/capture) · [`IShizukuCaptureService.aidl`](app/src/main/aidl/com/hwb/aianswerer/capture/shizuku/IShizukuCaptureService.aidl) · [`CaptureHandler.kt`](app/src/main/java/com/hwb/aianswerer/CaptureHandler.kt) · [`CapturePipeline.kt`](app/src/main/java/com/hwb/aianswerer/CapturePipeline.kt) · [`RecordingCoordinator.kt`](app/src/main/java/com/hwb/aianswerer/RecordingCoordinator.kt) · [`ImageCollector.kt`](app/src/main/java/com/hwb/aianswerer/ImageCollector.kt) · [`AnswerFetcher.kt`](app/src/main/java/com/hwb/aianswerer/AnswerFetcher.kt) |
| **AI & Tools** | LLM, Direct VLM & Search | [`api/OpenAIClient.kt`](app/src/main/java/com/hwb/aianswerer/api/OpenAIClient.kt) · [`api/vision/`](app/src/main/java/com/hwb/aianswerer/api/vision) · [`api/search/`](app/src/main/java/com/hwb/aianswerer/api/search) · [`models/`](app/src/main/java/com/hwb/aianswerer/models) |
| **Config & Foundation** | Config, Providers, Prompts & Themes | [`config/AppConfig.kt`](app/src/main/java/com/hwb/aianswerer/config/AppConfig.kt) · [`providers/`](app/src/main/java/com/hwb/aianswerer/providers) · [`Constants.kt`](app/src/main/java/com/hwb/aianswerer/Constants.kt) · [`ui/theme/`](app/src/main/java/com/hwb/aianswerer/ui/theme) · [`utils/`](app/src/main/java/com/hwb/aianswerer/utils) |

</details>

## Links & License

- Changelog: [CHANGELOG.md](CHANGELOG.md) · [变更日志.md](变更日志.md)
- Contributing & Security: [CONTRIBUTING.md](CONTRIBUTING.md) · [SECURITY.md](SECURITY.md)
- Third-Party Notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) (Root silent display capture adapts the `app_process` capture approach from [AnsIt](https://github.com/AntiOblivionis/AnsIt), MIT License)
- License: [GNU Affero General Public License v3.0](LICENSE)
