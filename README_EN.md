<h1 align="center">FloatyAnswer</h1>

<p align="center">
  Android floating-window study &amp; Q&amp;A assistant · Shizuku silent read/capture, direct VLM, web search, and in-card follow-ups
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

FloatyAnswer is a local-first Android overlay assistant (Android 10+) for practicing and reviewing questions without leaving the current app. Tap the edge-docked pill to capture a question via local OCR, a vision-language model (VLM), Accessibility screen reading, or **Shizuku screen-read-first with automatic silent screenshot fallback**, then query your own LLM API for answers and explanations.

All API keys are stored locally using `EncryptedSharedPreferences`. Requests go directly from your device to the providers you configure.

## Key Capabilities

- **Two Run Modes (Default / Shizuku)**
  - **Default Mode**: standard Screenshot Mode (OCR / VLM) or Accessibility Screen Reading—works out of the box with normal permissions.
  - **Shizuku Mode**: no repeated MediaProjection dialogs, no status-bar casting icon, and no system Accessibility switch required. Each tap first reads visible text through a short-lived `UiAutomation` session; if reading fails, yields no question, or detects content diagrams/formulas, it automatically falls back to a silent `SharedMemory` screenshot routed to **VLM** (when enabled) or **local OCR** (when off).
- **Single-Pass Same-Model Direct VLM**: when your vision and language selections point to the same model (e.g. `deepseek-flash`, `gpt-4o`), screenshots are solved in a single multimodal round-trip (preserving web search tool calling and visual details).
- **Five-Window Overlay & In-Card Follow-Up**:
  - Separate A (pill), B (quick toggles), C (compact status/summary), D (detail & follow-up card), and E (bottom drag-to-dismiss hotzone) windows;
  - Inline multi-turn follow-up Q&A inside Window D with dynamic keyboard focus (focus is acquired only while typing and immediately released afterward);
  - Optional "Auto-expand answer card" toggle to keep results quietly collapsed in Window C;
  - Inset-aware safe bounds and proportional position restore across rotation and foldables.
- **Android 12+ Screenshot Exclusion**: when stealth mode is on, Android 12+ applies `SurfaceControl.Transaction.setSkipScreenshot` to overlay windows so they disappear from system screenshots/recordings without `FLAG_SECURE` black boxes (Android 10–11 keeps the existing fallback).
- **Batch Recording & Multi-Image Collection**:
  - **Record Mode**: capture multiple questions in sequence and solve concurrently (up to 50 parallel workers) with paginated results;
  - **Multi-Image Mode**: collect multi-page passages, deduplicate overlapping text, and answer in one call.
- **LLM Tool-Calling Web Search**: 10 built-in search providers (Tavily, Bocha, Zhipu, ExaMCP, etc.) invoked autonomously by function-calling models.
- **72+ Model Providers & Per-Model Overrides**: bundled cloud-syncable `provider_data.json` catalog, multiple custom OpenAI-compatible providers, and per-model overrides for wire Model ID, alias, context/output limits, modalities, tools, reasoning effort, and temperature.
- **Themes & Languages**: 8 built-in themes + custom JSON theme import, Chinese/English UI, and 11 AI output languages.

## Quick Start

1. **Configure a provider**: open **Settings → Model Providers**, enable a provider (e.g. DeepSeek or Custom OpenAI-compatible), enter your API key, add model(s), and save. Pick your language model (and optional VLM model) on the home screen.
2. **Pick a run mode**:
   - Stay on **Default Mode** for standard use;
   - Or, if [Shizuku](https://shizuku.rikka.app/) is active on your device, switch to **Shizuku Mode**, grant permission, and choose **Fallback VLM** or **Fallback OCR**.
3. **Start**: tap **Start Answer Mode**, grant overlay permission (plus screen-capture consent in Default Screenshot Mode), switch to your question page, and tap the pill.

## Gestures & Quick Panel

| Gesture | Behavior |
|---|---|
| Tap pill | Capture and solve (or add one frame in Record / Multi-Image mode) |
| Long-press pill | Toggle quick panel (hold duration configurable: 300ms–3000ms) |
| Drag pill | Move freely and snap to edge; drop onto the bottom dismiss zone to stop |
| Quick panel | VLM, Web Search, Reasoning, Multi-Image, Record; Shizuku mode adds **Direct** (skip screen reading for canvas/inline-formula pages) |
| Crop modes | Full screen / Per-question crop / Fixed single crop (in Shizuku mode, fixed single crop also filters screen-read node bounds) |

## Practical Boundaries

- **Shizuku Mode**: wireless-debugging Shizuku stops after a phone reboot and needs to be started again in the Shizuku app. Shizuku runs as shell (`uid 2000`) and **cannot bypass `FLAG_SECURE`** on protected screens (if screenshot capture returns black/empty while screen reading already extracted text, FloatyAnswer falls back to that text).
- **Overlay hiding (`setSkipScreenshot`)**: this relies on an Android 12+ hidden API and is strictly best-effort. It has been verified on an Android 16 emulator and a HyperOS (Android 15) device, but behavior can vary across custom ROMs, and it does not override `setHideOverlayWindows(true)` (such as Android's Settings app).
- **Local OCR languages**: only ML Kit Chinese/Latin recognition is bundled; enable VLM for Russian, Arabic, complex CJK, or formula-heavy pages.
- **Privacy & Disclaimer**: recognized text and (when VLM is enabled) screenshots are sent directly to your configured AI/search endpoints. Intended for study, self-testing, and research only—follow your local exam rules and laws.

## Tech Stack & Local Build

- Kotlin 2.0.21 · Jetpack Compose + Material3 · Gradle 8.9 · AGP 8.7.3 (`minSdk 29` / `targetSdk 35`)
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
        UI["Main & Helper Activities<br/>MainActivity · SettingsActivity · ImageCropActivity"]
    end

    subgraph L2["Capture & Pipeline Layer (capture/ · Pipeline)"]
        direction LR
        SHIZUKU["Shizuku & Dual Capture Backends<br/>ScreenCaptureBackend · ShizukuCaptureUserService<br/>SharedMemory · UiAutomation · Advisor"]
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
        PROV["Provider Catalog & Routing<br/>ProviderStorage · Resolver (72+ providers · overrides)"]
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
| **UI & Overlay** | Main & Crop Activities | [`MainActivity.kt`](app/src/main/java/com/hwb/aianswerer/MainActivity.kt) · [`BaseActivity.kt`](app/src/main/java/com/hwb/aianswerer/BaseActivity.kt) · [`SettingsActivity.kt`](app/src/main/java/com/hwb/aianswerer/SettingsActivity.kt) · [`ImageCropActivity.kt`](app/src/main/java/com/hwb/aianswerer/ImageCropActivity.kt) |
| **Capture & Pipeline** | Shizuku, Pipeline & Concurrency | [`capture/`](app/src/main/java/com/hwb/aianswerer/capture) · [`IShizukuCaptureService.aidl`](app/src/main/aidl/com/hwb/aianswerer/capture/shizuku/IShizukuCaptureService.aidl) · [`CaptureHandler.kt`](app/src/main/java/com/hwb/aianswerer/CaptureHandler.kt) · [`CapturePipeline.kt`](app/src/main/java/com/hwb/aianswerer/CapturePipeline.kt) · [`RecordingCoordinator.kt`](app/src/main/java/com/hwb/aianswerer/RecordingCoordinator.kt) · [`ImageCollector.kt`](app/src/main/java/com/hwb/aianswerer/ImageCollector.kt) · [`AnswerFetcher.kt`](app/src/main/java/com/hwb/aianswerer/AnswerFetcher.kt) |
| **AI & Tools** | LLM, Direct VLM & Search | [`api/OpenAIClient.kt`](app/src/main/java/com/hwb/aianswerer/api/OpenAIClient.kt) · [`api/vision/`](app/src/main/java/com/hwb/aianswerer/api/vision) · [`api/search/`](app/src/main/java/com/hwb/aianswerer/api/search) · [`models/`](app/src/main/java/com/hwb/aianswerer/models) |
| **Config & Foundation** | Config, Providers, Prompts & Themes | [`config/AppConfig.kt`](app/src/main/java/com/hwb/aianswerer/config/AppConfig.kt) · [`providers/`](app/src/main/java/com/hwb/aianswerer/providers) · [`Constants.kt`](app/src/main/java/com/hwb/aianswerer/Constants.kt) · [`ui/theme/`](app/src/main/java/com/hwb/aianswerer/ui/theme) · [`utils/`](app/src/main/java/com/hwb/aianswerer/utils) |

</details>

## Links & License

- Changelog: [CHANGELOG.md](CHANGELOG.md) · [变更日志.md](变更日志.md)
- Contributing & Security: [CONTRIBUTING.md](CONTRIBUTING.md) · [SECURITY.md](SECURITY.md)
- License: [GNU Affero General Public License v3.0](LICENSE)
