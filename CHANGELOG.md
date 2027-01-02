# Changelog

All notable changes to FloatyAnswer will be documented in this file.

## [1.9.6] - 2027-01-02

### Added
- **Live Speech-to-Text Listening & ASR Pipeline**: added end-to-end live audio listening (`AudioListenCoordinator`, `PlaybackAudioBackend` / `MicAudioBackend`, 16kHz resampler, adaptive-noise `VadSegmenter`, `OpenAiAsrEngine`, rolling transcript context, cooldown-paced auto-answer, and 401/consecutive-error circuit breaker), Window C live transcript card, Window D editable transcript re-ask, Extensions → ASR detail configuration (`AsrDetailPage`), Home availability probe (`AsrAvailabilityChecker`), and offline-only loopback ASR guards
- **Multi-Theme Presets & Reveal Transitions**: added built-in **Anthropic** (Light/Dark) and **Linear Night** (Light/Dark) theme presets alongside Liquid Glass via `ThChrome` material tokens, WCAG `contrastOnColor`, opaque M3 `surfaceContainer` schemes, 14 dark provider icons adapted for Anthropic Dark, circular reveal transition (`ThemeRevealController` / `ThemeRevealSurface` via `PixelCopy`) for preset switching, crisp sliding selection frame (`SlidingSelectionFrameRow`), directional appearance transitions, and fast 280ms palette blending for light/dark toggles
- **Foldable Built-In Search Summary**: collapsed the 12 built-in web search providers on `ExtensionsPage` into a default-collapsed `V19FlushCard` summary under All Extensions while keeping Mounted direct views and tap-to-expand empty state

### Fixed & Hardened
- **Root & Shizuku Stealth / Capture Lifecycle Hardening**:
  - Isolated Shizuku stealth self-tests onto a dedicated UserService tag/process (`floaty_shizuku_probe`) with `prepareService()` prewarm so self-testing never tears down a running service's `ShizukuCaptureUserService`, added `ShizukuCaptureBackend` prewarm in `CaptureWindow` before dropping overlay protection, and guarded `captureScreen()` / `acquireService()` / `onServiceConnected()` against post-`releaseAll()` rebind leaks
  - Kept Android 12+ `setSkipScreenshot(true)` active across self-capture windows (temporarily suspending only `FLAG_SECURE`), eliminating the post-capture black-box flash window while cleanly revoking `setSkipScreenshot` if stealth mode is turned off mid-capture
  - Separated `isAudioProjectionAuthorized` from `isScreenCaptureAuthorized` so temporary audio-only `MediaProjection` sessions never pollute Standard-mode capture state, immediately releasing audio-only projections and downgrading FGS types on any startup failure; added a bilingual Root/Shizuku playback-capture indicator notice and dynamic `FLAG_SECURE` syncing to `AudioCaptureSetupActivity` and `ImageCropActivity`
  - Removed unsolicited `su` probing from Home one-click availability check (preserving on-demand Root authorization when entering Root Answer Mode), aligned `StealthProbeService` notification text with stealth mode, added `CAPTURE_WITH_OVERLAYS` in `RootCaptureMain` for accurate Root stealth self-tests, and neutralized Root capture process/socket identifiers
- **Floating Overlay & Multi-Theme Stability**: fixed Window B dynamic `WRAP_CONTENT` width across 6/7/8 quick actions, `RecordingResultCard` scrolling and footer layout, `SettingsFloatSegment` slider commit on drag finish, rapid theme-switch animation freeze, `IndicationNodeFactory` ripple migration, and bilingual theme localization

### Quality
- Full unit suite: 1,582 tests across 127 suites (1,533 passed, 49 skipped, 0 failures); verified `:app:lintDebug` (0 errors) and `:app:compileDebugAndroidTestKotlin`

## [1.9.5] - 2027-01-01

### Added
- **Optional Root Silent Capture Channel (Android 12–16)**: added `RootCaptureMain` (`app_process` display capture over a per-session random abstract socket with peer-UID verification) and `RootCaptureBackend` / `RootCaptureAccess` with cancellable authorization, grant-generation isolation, and `FLAG_SECURE` black-frame detection; unified capture channels under `CaptureChannel` (`STANDARD` / `SHIZUKU` / `ROOT`) with automatic migration from legacy boolean flags
- **Home Stealth Anti-Screenshot Real-Frame Self-Test**: added a non-intrusive「隐身防截屏」entry to `HomeAvailabilityCheckCard` backed by `StealthProtectionAvailabilityChecker`, `StealthFrameClassifier` (3×3 majority voting with relative RGB channel-delta tolerance for Night Light / color filters), and `StealthSelfTestDialog` to verify on real frames whether overlays achieve full omission (no black box), `FLAG_SECURE` black-box fallback, or remain exposed; uses a dedicated short-lived `StealthProbeService` (`mediaProjection` FGS locked to full-display capture on Android 14+), borrows `FloatingWindowService`'s active projection when already running, and isolates temporary Root probes via `revokeGrantOnRelease = false`; caches verdicts in MMKV (auto-invalidated on `Build.VERSION.INCREMENTAL` / SDK updates) and syncs the same status badge to Settings → Output
- **Lightweight Root Probe in One-Click Availability Check**: clicking one-click self-check on Home in Root mode runs a bounded `RootCaptureAccess.probeIfNotAuthorized` (`su -c id -u`) without disrupting running sessions, immediately turning the Step 01 badge green ("Root ready") when authorized
- **Contextual Help Hints & Built-In FAQ**: added `V19HelpHint` inline help popovers across Home and configuration cards, plus a built-in FAQ & usage manual card in Settings → Advanced (including an explanation of full stealth vs black-box stealth)

### Visual & Hardening
- **Capture Lifecycle & Overlay Stealth Hardening**: hardened `CaptureRequest`, `CaptureCropCoordinator`, `ImageCropActivity`, and `FloatingWindowManager` for session invalidation, single-delivery crop files, and atomic capture-time alpha / `FLAG_SECURE` / `setSkipScreenshot` restoration
- **Quick-Panel Icon, Docs & Notices**: replaced the duplicate VLM eye icon on the Shizuku direct-shot quick toggle with Shizuku's monochrome hexagon vector (`IcDirectShot`, Apache 2.0), added HiDPI WebP showcase visuals to `README.md` and `README_EN.md`, added R8 keep rules for `RootCaptureMain` and persisted stealth enums, and documented AnsIt (MIT) and Shizuku (Apache 2.0) notices in `THIRD_PARTY_NOTICES.md`

### Quality
- Full unit suite: 1,478 tests across 113 suites (1,429 passed, 49 skipped, 0 failures); verified `:app:lintDebug` (0 errors), `:app:lintVitalRelease`, `:app:compileDebugAndroidTestKotlin`, signed `:app:assembleRelease`, and end-to-end real-device verification on Android 15 (HyperOS 2, KernelSU Root)

## [1.9.4] - 2027-01-01

### Fixed & Hardened
- **Math & Code Semantic Symbol Guard**: `TextNormalizer` and `BankMatcher` now compare mathematical/programming operator and semantic Unicode signatures across stems and choice options so questions differing by operators or grouping (`x < 5` vs `x > 5`, `x*(y+z)` vs `x*y+z`, `x // 2` vs `x / 2`, `!flag` vs `flag`, `θ` vs `α`) never false-short-circuit Tier 1 and cleanly route to verification; searchable text remains isolated from signature metadata for Levenshtein scoring, polarity/number checks, and minimum-length guards, while spaceless Chinese blank brackets (`（）`/`【】`/CJK `()`) and typographic curly vs straight quotes still match cleanly without breaking code literals (`foo()`, `()`, `[]`)
- **Local Bank DB v2 Migration & Safe Blank Deduplication**: upgraded `BankDatabaseHelper` to v2 to rebuild symbol- and blank-alias-aware `content_hash` values and refresh FTS tokens when needed; blank synonym merging now requires per-blank answer overlap so distinct blank questions with disjoint answers are never silently merged
- **CSV/TSV Blank-Answer Column & Blank Type Inference**: `DelimitedTableImporter` now reads dedicated `blankAnswersField` columns (supporting strict Shiroha JSON arrays and semicolon/pipe plain syntax, skipping malformed JSON rows with preview warnings); `QuestionType.fromRaw` infers `BLANK` when `type` is omitted and `blankAnswers` is present; `BankImportPage` adds manual blank-answers column mapping, supports clearing `answerField` in favor of `blankAnswersField`, keeps the mapping editor open while adjusting fields, and preserves real error/warning details
- **Bounded 20 MiB Import Guard**: added a 20 MiB stream limit across JSON, TXT, and CSV/TSV imports to prevent unbounded memory spikes on oversized files
- **Accurate Offline Multi-Question Error Reporting**: both sequential and parallel paths in `AnswerFetcher` now track `OfflineMiss` counts and reasons separately, reporting clear local-bank miss errors and partial-miss summaries while keeping the existing pure-cloud partial-failure toast contract

### Localization & Testing
- **End-to-End Local Bank Localization (ZH / EN)**: localized local bank UI across Extensions, Import, Bank Detail, Home summary, and floating overlay source badges / save-to-bank / main-model retry actions with 100% key parity between `values/strings.xml` and `values-en/strings.xml`
- **Database Migration & Compose UI Tests**: added `BankDatabaseMigrationTest` covering v1-to-v2 rehashing and overlapping vs disjoint blank behavior, plus `LocalBankPagesComposeTest` covering manual field-mapping import commit, in-bank search, pagination (`Load more`), JSON export, and question/bank deletion

### Quality
- Full unit suite: 1,404 tests across 108 suites (1,304 passed, 100 skipped, 0 failures); verified `:app:lintDebug` (0 errors), `:app:compileDebugAndroidTestKotlin`, and signed `:app:assembleRelease`

## [1.9.3] - 2027-01-01

### Added
- **Local Question Bank & Local SLM RAG Engine**:
  - Added a local SQLite + FTS4 question bank engine (`BankDatabaseHelper` / `BankRepository` / `BankMatcher` / `LocalBankEngine`) supporting normalized exact hash lookup, CJK/Latin tokenization, separate stem and option FTS4 recall budgets, and similarity scoring
  - Added four lookup strategies (`PREFER_DIRECT`, `WITH_CONTEXT`, `OFFLINE_ONLY`, `OFF`), Window C/D local-bank and RAG source badges, one-tap "Retry with Main Model" (with loading state and visible inline/toast error feedback), one-tap "Save to Local Bank", and automatic cloud-check/follow-up gating in `OFFLINE_ONLY` mode
  - Added multi-format import/export and management UI (`BankImportPage` / `LocalBankDetailPage`): Shiroha JSON, CSV/TSV with manual field mapping and combined-options priority, single-text and dual-text quiz parsers, optional LLM-assisted cleaner, search, pagination, inline question editing/deletion, and JSON export
  - Added local SLM RAG inference (`LocalBankRagEngine` / `HttpSlmRagBackend` / `BankRagPrompt`) supporting keyless loopback endpoints (e.g. Ollama / LM Studio), negation-flip prompt safeguards, distinct explicit `NOT_FOUND` vs transient failure degradation, and single-flight concurrency cancellation safety
- **External MCP Client & Tool-Calling Loop (PR #20)**: added `HttpMcpClient` (Streamable HTTP and Legacy SSE) and `McpToolExposure` integrated into `OpenAIToolLoop` for text/VLM multi-round tool calls, with availability diagnostics, aggregate tool count/manifest caps, prompt SSE cancellation, `NonCancellable` session `DELETE` cleanup, and `EncryptedSharedPreferences` token storage
- **New Web Search Providers (PR #25)**: added Firecrawl (distinguishing official cloud API-key instances from self-hosted keyless instances) and DeepSeek Search providers with diagnostics probes

### Interaction & Visual Polish
- **Predictive Back & Fluid Motion (PR #21–#23)**: added Android predictive back gesture support for detail subpages (`PredictiveBackAnimationHandler` / `SubpageTransition`), damped horizontal tab swipe across all 4 tabs, refined collapsing top-bar backdrop, entrance motion, smooth theme color transitions, and `IosBottomSheet` / `BouncySearchInput` components
- **Brand Icons, Page Refinements & Catalog Sync (PR #24)**: deduplicated and simplified provider vectors to 35 drawables with WCAG-adapted Liquid Glass tints (0 `VectorPath` warnings), upgraded `SettingsSliderBlock` and permission remediation flow, made `ConfigRevision` thread-safe, fixed automatic keyboard popup when opening detail panes, and synced the upstream `deepseek-harness` model catalog (v7)

### Fixed & Hardened
- **Model Routing, Diagnostics & Overlay Hardening**: unified `ResolvedModelRoute` and BuildConfig default sentinels so leftover legacy keys never bypass configured providers or silently fall back cross-provider; capped connectivity probe and SLM response reads; synced web-search toggles across tabs; strengthened `FLAG_SECURE` overlay protection, focus/semantics isolation, and atomic recording metadata snapshots

### Quality
- Full unit suite: 1,375 tests (1,275 passed, 100 skipped, 0 failures, covering local bank importers/recall/RAG, MCP, Firecrawl/DeepSeek Search, predictive back, and architecture boundary guards); verified `lintDebug`, `compileDebugAndroidTestKotlin`, and signed `assembleRelease`

## [1.9.2] - 2026-12-29

### Theme & Visual Redesign
- **Unified static "Liquid Glass" theme (CY Liquid Glass / OKLCH)**: removed all 8 legacy palette presets and custom theme JSON import/export (legacy saved preset IDs seamlessly migrate to `liquid_glass`), replacing them with a single cohesive optical glass system:
  - **Light (Blue Haze)**: multi-layer static sky-blue/white optical backdrop + bright frosted white glass cards (`1px` bright rim, `1px` top specular highlight, and soft tinted elevation) + OKLCH optical blue (`#156CDD`)
  - **Dark (Abyss Blue)**: static deep-sea blue ambient glow + obsidian-blue crystal glass surfaces + luminous sky-blue accent (`#4C99F8`)
  - Zero continuous animation loop or background GPU overhead, consistent across Android 10–15, seamlessly aligned with the bottom AGSL `LiquidGlassTabBar` and collapsing top blur band
- **Streamlined Appearance settings & end-to-end surface consistency**: redesigned Settings → Appearance into side-by-side Light / Dark visual preview cards with a "Follow system" toggle; replaced legacy warm-beige/purple hardcoded colors across floating answer cards, quick toggle panels, dismiss hotzone, modal dialogs, and radio controls; unified geometric sans-serif headings and added live edge-to-edge system bar icon syncing on theme mode switches

### Added & Improved
- **Home availability self-check & unified diagnostics**: added `HomeAvailabilityCheckCard` + `AvailabilityCheckCoordinator` to check permissions, LLM/VLM connectivity, and Search/MCP extensions in one tap; relocated concurrency stress tests into provider/extension detail screens and enforced layering and zero-emoji static guards in `ArchitectureBoundaryTest`
- **Layout polish & upstream catalog sync**: added `V19EqualHeightRow` for aligned paired tiles, removed all emoji characters from production sources/resources, and synced the upstream `deepseek-harness` model catalog (v6)

### Quality
- Verified full unit test suite, `lintDebug`, and signed `assembleRelease`, plus visual verification across light and dark screens on Android 16 emulator and HyperOS (Android 15) physical device

## [1.9.1] - 2026-12-29

### Refactored
- **Removed v1.9 dead code & modularized oversized UI pages** (PR #15): removed obsolete settings activities, legacy pages/components, and unused string resources (net -3,176 lines); split `SettingsPage`, `HomePage`, `ExtensionsPage` / `ExtensionDetailPages`, and `ModelsTabPage` / `ModelRowEditor` into scoped submodules with `SharedFlow`-debounced overlay settings sync
- **Decoupled OpenAI API client** (PR #16): extracted `OpenAIStreamParser` (SSE parsing, null-field stripping, tool-call text sanitization, IO error mapping), `OpenAIToolLoop` (shared text/VLM multi-round tool-calling loop and per-model override resolution), and `OpenAIDiagnostics` (connectivity and concurrency stress tests) from `OpenAIClient`
- **Decoupled capture handler** (PR #17): extracted `ShizukuCaptureFlow` (Shizuku screen-read-first and silent screenshot fallback flows) and `CaptureCropCoordinator` (crop validation, batch dispatch, and `ImageCropActivity` launching) from `CaptureHandler`, deduplicating MediaProjection retry capture
- **Decoupled floating window service** (PR #18): extracted `OverlayWindowCoordinator`, `OverlayWindowPositioner`, `OverlayDismissZoneController`, and `QuickActionFactory` from `FloatingWindowService`, leaving the service focused on Android lifecycle, Android 14+ foreground service type upgrades, and wiring, with `::isInitialized` guards in `onDestroy`

### Fixed
- **Persistent tab lifecycle & recomposition isolation** (PR #19): fixed stale `pageActive` capture in `ExtensionsPage`'s `DisposableEffect` using `rememberUpdatedState`; synchronized `handledRevision` for `McpServerStorage` writes in `HomeExtensionsStepCard` and `ExtensionsPage` to prevent redundant full-page reloads; gated `HomePage`'s `ON_RESUME` refresh on active tab state; moved null-entity `onBack()` calls in `SearchProviderDetailPage` / `McpServerDetailPage` into `LaunchedEffect`; preserved Settings live sandbox preview toggles across segment switches via `SettingsSandboxState`
- **Overlay animation ownership & attach cleanup** (PR #19): consolidated Window D expand and collapse animations inside `OverlayWindowCoordinator`, removing cyclic callbacks from `OverlayWindowPositioner`; ensured `overlayHost.disposeView` and state reset when Window B/C/D attachment fails
- **Shizuku batch capture error preservation** (PR #19): `ShizukuCaptureFlow` recording and multi-image capture now return `Boolean` so error status is no longer overwritten by `FloatingStatus.Idle`, and eliminated redundant compose delay in batch screenshot fallback
- **Request null-field stripping & API namespace cleanup** (PR #16 / #19): unified `NULL_FIELD_REGEX` fixing double-escaped regex in `analyzeQuestion`, and encapsulated API helpers in `internal object`s

### Quality
- Full unit suite: 1,128 tests (1,030 passed, 98 skipped, 0 failures, including 2 new Shizuku batch error regression tests); verified `lintDebug` and signed `assembleRelease`

## [1.9.0] - 2026-12-28

### Added
- **Redesigned 4-tab Liquid Glass architecture**: restructured the bottom navigation tabs to Home / Models / Extensions / Settings and moved About into a slide-in subpage from the Settings top bar; embedded provider management, web search, and MCP server configuration directly into in-tab screens and unified full-screen slide-in detail subpages with hierarchical back-stack handling
- **Pipeline-oriented Home screen**: replaced the static status card and floating bottom CTA with a top Hero start/stop card (with live capture/model/search summary and a compact scrolled top-bar CTA), channel-aware dynamic environment readiness checks, and expandable `01 Capture / 02 Models & Modes / 03 Extensions` pipeline cards
- **5-level reasoning effort & Window B quick-bar customization**: upgraded global reasoning effort to 5 levels (`off / low / medium / high / max`, with automatic legacy boolean migration), exposed global LLM Temperature in Home drawer 02, and added persistent 6-item visibility customization for the long-press floating quick panel (Window B)
- **4-segment Settings & live floating sandbox**: organized Settings into `Float / Output / Theme / Advanced` with a live floating window preview canvas (light/dark paper background toggle, 3 quick presets, and animated long-press progress ring), in-app language switching (`zh / en`), 11-language output picker, all 5 connection & concurrency diagnostics, and safe temp-cache cleanup preserving `cacheDir/logs`
- **Direct LLM/VLM slot assignment & cross-provider disambiguation**: added inline primary (`LLM`) and vision (`VLM`) assignment buttons per model row inside `ProviderDetailPage`, persisted `llm_provider_id` and `vlm_provider_id` in `ProviderConfigResolver` to disambiguate duplicate model IDs across providers, and enabled keyless local Ollama routing
- **Extensible generic MCP client interface**: added `com.hwb.aianswerer.mcp` (`McpClient`, `McpRegistry`, `McpServerStorage` with encrypted token storage, `McpModels`) and inline MCP server / per-tool management UI in `ExtensionsPage` and `McpServerDetailPage`

### Changed
- **Refreshed 8 built-in theme presets**: aligned theme presets with the v1.9 palette (`deep_cream` default) with automatic luminance-based foreground contrast, keeping long-press JSON export and custom JSON import
- **Live cross-tab storage synchronization**: `ProviderStorage` and `WebSearchStorage` writes now bump `ConfigRevision` so inline subpage edits propagate immediately across Home, Models, and Extensions

### Quality
- Full unit suite: 1,125 tests (1,027 passed, 98 skipped, 0 failures); verified `lintDebug` and signed `assembleRelease`

## [1.8.4] - 2026-12-28

### Fixed
- **Capture data boundaries (P1)**: Shizuku fixed-crop reading now only uses text nodes fully inside the crop and flags crossing/unknown-bounds nodes for screenshot fallback; protected-screen fallback only reuses screen text that passed source, completeness and question checks; vision requests now require an explicitly saved vision model with image capability, an enabled owning provider and key (or a complete legacy standalone URL/key), so a text-only setup never uploads screenshots; rotation/fold changes invalidate old crop coordinates and validate against the actual bitmap, fixing recording and multi-image crop crashes
- **Shizuku reliability**: permission callbacks are cleaned up and delivered at most once on request failure, binder death or replacement; synchronous screen-read binder calls run on a bounded single-thread executor, the 4s timeout returns immediately and invalidates the binding, and the service fails fast when busy instead of queueing blocked calls
- **Auto-copy**: rewrote choice-answer extraction around pure option lists, option markers/parentheses and a leading-letter fallback—fixing `B. 维生素C`, `B. A型血`, `B、DNA`, `A. Apple C. Cherry` and similar cases; when any recording question fails, auto-copy is paused with an explicit missing-question hint so later answers cannot shift onto the wrong question when pasted line by line
- **Follow-up and multi-image sessions**: follow-up Q&A uses an independent session generation so late replies cannot leak into a new question or multi-image session; follow-up context is preserved independently of question/option display toggles; multi-image captures reserve session and page order at click time so mixed screen-read/screenshot paths stay ordered and isolated
- **Settings and provider migration**: settings changes refresh the running overlay with a debounce and also refresh when leaving the Settings tab; legacy MiMo Token Plan regional entries keep their names, original hosts and models, remain visible/editable/disableable for configured users under Model Providers, and never migrate keys to the `mimo` domain
- **Capture authorization**: switching to screenshot mode or enabling VLM while the running session lacks MediaProjection is blocked with clear guidance to stop and re-enter; Shizuku mode checks its own readiness
- **UI details**: the collapsed answer card's copy button now writes to the clipboard for real; per-question crop always re-selects; long-press detection uses an independent timer and no longer depends on the system animator scale
- **Docs**: synchronized Chinese/English READMEs and light/dark architecture and feature diagrams (Models → Model Providers, Kotlin 2.1.20, 69 providers / 1,430 models, `SettingsPage`)

### Changed
- **Bottom navigation**: Settings, Models and About moved into a floating glass tab bar; the home title is now FloatyAnswer with unified collapsing top bars (PR #10)
- Auto-copy now copies pure answers: choice questions copy only option letters (`B. 任天堂` → `B`), fill-in/essay answers are copied as-is; multi-question results are joined one pure answer per line without question-number prefixes; multi-image copies a single pure answer; recording copies once after all questions finish (partial results no longer overwrite the clipboard); follow-up answers and manual copy buttons are unchanged
- Auto-copy failures no longer report "copied": clipboard writes return success/failure, the status falls back to "answer ready" with a warning log (recording keeps its completion summary and appends "answer ready" on failure), and `ClipboardUtil` returns `false` when no clipboard manager is available

### Removed
- Removed the non-functional "Auto-submit" setting and its `auto_submit` config key (recognised text was always submitted automatically)
- Removed the legacy internal answer-injection broadcasts (`ACTION_SHOW_ANSWER` / `ACTION_REQUEST_ANSWER` and their extras); the service receiver now only handles crop results and settings refresh

### Quality
- Full unit suite: 1,094 tests (996 passed, 98 skipped, 0 failures); Android Lint: 0 errors, 26 warnings

## [1.8.3] - 2026-12-27

### Added
- **Shizuku Mode (consent-free silent capture + smart screen reading)**: split the home-screen capture card into Default Mode and Shizuku Mode; added a least-privilege AIDL `ShizukuCaptureUserService` (with `destroy() = 16777114` process teardown) transferring `/system/bin/screencap -p` PNG bytes over `SharedMemory` to avoid Binder's 1 MB limit, eliminating repeated MediaProjection dialogs and status-bar casting indicators
- **Short-lived Shizuku `UiAutomation` reading & automatic fallback**: reads visible text nodes first via a short-lived `UiAutomation` session (`FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`) with optional fixed-crop bounds filtering; automatically falls back to silent Shizuku screenshot + VLM (reusing single-pass same-model direct VLM) or local OCR when reading fails, text looks incomplete, or content images/diagrams/formulas are detected—supported across normal, recording, and multi-image flows
- **Android 12+ overlay screenshot exclusion**: added `AntiScreenshotHelper` using narrowed `HiddenApiBypass` exemptions to apply `SurfaceControl.Transaction.setSkipScreenshot` across overlay windows A–E on Android 12+ instead of `FLAG_SECURE` black boxes (Android 10–11 keeps the existing fallback)
- **Quick direct-capture toggle & quiet answer collapse**: added a "Direct" quick toggle in Shizuku mode to bypass screen reading on demand, plus an "Auto-expand answer card" setting so answers can stay quietly collapsed in Window C until tapped

### Fixed & Improved
- **Android 14+ foreground service type gating**: `FloatingWindowService.onCreate` now starts with `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` only and upgrades to `MEDIA_PROJECTION | SPECIAL_USE` in `onStartCommand` solely when valid MediaProjection consent data is present, fixing `SecurityException` crashes on Shizuku and pure accessibility launches
- **Overlay geometry & unified pill gesture**: introduced screen-space `rawX`/`rawY` `PillGestureStateMachine` to eliminate drag rubber-banding and long-press races, and fixed answer-card / quick-panel overlap, quick-bar spacing, and edge-flush docking
- **Runtime resilience & tests**: added Shizuku unavailable/unauthorized fallback dialogs (launch Shizuku or switch back to Default Mode), `FLAG_SECURE` solid-black frame detection with screen-text recovery, and 31 new unit tests (1,003 total passing), verified on Android 16 emulator and HyperOS (Android 15) physical device

## [1.8.2] - 2026-12-27

### Added
- **In-overlay multi-turn follow-up Q&A with dynamic keyboard focus**: added an inline "Follow up" composer and multi-turn conversation bubbles inside the answer detail card (Window D), backed by streaming SSE follow-up requests with `captureGeneration` staleness protection; dynamically toggles `FLAG_NOT_FOCUSABLE` via `FloatingWindowManager.setWindowFocusable` while editing and unconditionally restores non-focusable state on submit, blur, collapse, close, or service teardown
- **Bottom drag-to-close hotzone (Window E)**: dragging the floating pill reveals a frosted light/dark glass bottom dismiss target (`FLAG_NOT_TOUCHABLE`) with smooth proximity scaling, exit hysteresis, forgiving bottom-edge drop detection, and haptic feedback; releasing inside stops the floating service while releasing outside snaps back within safe bounds

### Architecture & Improvements
- **Compose overlay bridge & inset-aware proportional bounds**: extracted `ComposeOverlayHost` (`LifecycleOwner`, `ViewModelStoreOwner`, `SavedStateRegistryOwner`) and `OverlayBoundsResolver` (API 30+ `maximumWindowMetrics` + `windowInsets` for cutouts/status/navigation bars with API 29 fallback, plus proportional position remapping across orientation and foldable transitions)
- **Pluggable drag strategies & unified window slot manager**: introduced `OverlayDragStrategy` (`EdgeSnapDragStrategy`, `FreeDragStrategy`, `LockedDragStrategy`) and consolidated A/B/C/D/E overlay lifecycle state inside `FloatingWindowManager` using `EnumMap<WindowId, WindowSlot>` with full backward compatibility

### Fixed & Quality
- Replaced deprecated `defaultDisplay.getRealMetrics` and `getParcelableExtra` calls in `FloatingWindowService` and eliminated all 19 `AutoboxingStateValueProperty` Android Lint warnings (down to 41 warnings, 0 errors)
- Replaced timing-sensitive fixed `delay` waits in `RecordingCoordinatorTest` with deterministic condition waits and added 42 unit tests covering overlay foundation, dismiss-zone geometry, and follow-up Q&A

## [1.8.1] - 2026-12-26

### Added
- **Per-model customization & multi-custom providers**: expandable per-model editor supporting custom wire Model ID (committed on apply/blur with duplicate collision checks), display alias, context window & max output tokens (`128K` / `1M` shorthand), vision/text modality override, tool-calling toggle, reasoning effort, and temperature override; plus manual model entry and multiple user-defined custom providers
- **Single-pass same-model VLM direct answering**: when vision and language use the same model with VLM enabled, screenshots are answered directly in one multimodal call (preserving web search tool calling and visual/chart details) with automatic OCR fallback on failure
- **Upstream catalog sync & automated release workflow**: upgraded bundled single-source `provider_data.json` to `v4` (72 providers / 1,439 models) with scheduled upstream checks and dual-timezone timestamped releases

### Size Reduction & Architecture Consolidation
- **Release APK nearly halved (34.2 MB → 19.4 MB, -43.4%)**:
  - Release builds now ship `arm64-v8a` only while Debug retains `x86_64` for emulators
  - Narrowed overly broad ProGuard `-keep` rules for ML Kit, GMS, TensorFlow, OkHttp, Okio, and Gson so R8 uses each library's consumer rules to strip unused code
  - Compressed launcher foreground icon from 993 KB PNG to 12.8 KB `432×432` WebP and removed redundant Play Store icon and obsolete pre-API-26 launcher PNGs
- **Single-source provider architecture**: removed legacy `ModelWhitelistUpdater`, `ModelWhitelistConfig`, and the duplicated static provider table in `ModelsData`; unified catalog storage and sync under `ProviderStorage` + `ProviderSyncManager` and eliminated the inverted storage→UI dependency
- **Dead code & unused resource cleanup**: deleted 3 unreachable legacy Activities (`VisionProviderSettingsActivity`, `ModelSettingsActivity`, `ConfirmTextActivity` — 1,204 lines), `activity_main.xml`, and unused `constraintlayout` dependency; pruned 218+ unused strings and all obsolete SDK checks, cutting Android Lint warnings from 276 down to 60 (0 errors)
- **Repository focus**: archived standalone `gemini-floaty/` to branch `archive/floaty-gemini` and removed it from `main`

### Fixed & Platform Upgrades
- **Android 14/15 screen capture hardening & `targetSdk 35`**: bumped `compileSdk` / `targetSdk` to 35; enforced single-use `MediaProjection` token semantics on Android 14+, added in-place `VirtualDisplay.resize` + `ImageReader` swap on display rotation using `WindowManager.maximumWindowMetrics`, made `imageToBitmap` immune to negative `rowPadding`, and cleared listeners / recycled undelivered bitmaps on timeout or cancellation
- **Model picker & provider list performance**: added `@Volatile` in-memory caches and O(1) model index in `ProviderStorage`, and switched `ModelPickerDialog` and `ModelsPage` to keyed `LazyColumn`s to eliminate main-thread JSON re-parsing stalls and Compose state bleed
- **Floating quick toggles visibility & clipping**: gave the long-press 5-button quick panel a high-contrast opaque capsule surface and changed Window B to `WRAP_CONTENT` with shadow clearance so the 5th button and shadow are never clipped
- **Editor, sync & API bug fixes**: fixed decimal/capacity typing (`0.3`, `1.5M`) being cleared mid-entry; added `(version, generatedAt)` anti-downgrade protection and cancellable HTTP to catalog sync; scoped `findModelConfig` to the active enabled provider; fixed custom-provider fallback in `ProviderConfigResolver`, full `/chat/completions` URL stripping in `DynamicApiClient`, OCR fallback for unstructured VLM replies, null-answer NPE guard in `JsonAnswerExtractor`, and direct-VLM generation tracking
- **CI/CD security hardening**: split `sync_upstream_models.yml` into an unprivileged read-only `sync` job and a clean `build-and-release` job with strict semver validation, brace-balanced TypeScript parsing, exact-SHA tagging, and signed-only APK publishing guards

## [1.8.0] - 2026-12-26

### Added
- Support for `deepseek-flash` and compatible aliases `deepseek-v4-flash` / `deepseek-v4-flash-vision-exp` as VLM vision models, usable for both language and vision stages (#6)
- Added standalone companion app `gemini-floaty/` (Floaty Gemini Offline): draw-to-select floating bubble, dynamic Gemini model picker, and Online / Offline / Auto offline translation (ML Kit + optional on-device Gemma 3 1B) (#8, #9)
- Added `network_security_config.xml` (enforcing HTTPS globally with localhost/127.0.0.1 exception for local Ollama) and Android 12+ `data_extraction_rules.xml`
- Added open-source community documentation: GitHub Issue Forms, PR template, `CONTRIBUTING.md`, `SECURITY.md`, and documented `gemini-floaty/` in root READMEs

### Security
- **Removed process-wide trust-all `X509TrustManager`**: deleted custom TLS bypass in `ModelWhitelistUpdater`, restoring default system certificate validation
- **Stopped release `x-api-key` logcat leak**: guarded `DynamicApiClient`'s `HttpLoggingInterceptor` behind `BuildConfig.DEBUG`, added `x-api-key` and `api-key` header redaction, disabled redirects, and removed leftover debug `Log.e` calls
- **Hardened broadcast & temp-crop file path handling**: switched `FloatingWindowService` to `ContextCompat.registerReceiver(..., RECEIVER_NOT_EXPORTED)` and enforced canonical `cacheDir/temp_crop_*.jpg` path validation on `ACTION_CROP_RESULT`
- **Encrypted credential storage & log isolation**: encrypted `WebSearchStorage` secrets (API keys & Basic Auth passwords) via `EncryptedSharedPreferences` with automatic migration, added Vision API key migration in `ConfigStorage`, cleared legacy `tavily_api_key` after migration, and isolated file logs under `cacheDir/logs/` scoped in `file_paths.xml`

### Fixed
- **Provider ID / Host resolution mismatch**: fixed custom OpenAI-compatible providers and built-in providers whose UI IDs differed from catalog IDs (`silicon`, `moonshot`, `gemini`, `hunyuan`, etc.) losing their default API host; fixed `ProviderStorage.isAnyProviderConfigured()` ignoring disabled status
- **Multi-version & multi-provider endpoints**: updated Google Gemini default host to `/v1beta/openai` and Perplexity to `/chat/completions`; fixed `DynamicApiClient` model list path for `/v3` / `/v4` / `/v1beta/openai`, fixed Anthropic double `/v1/v1/messages` in connection test, and replaced raw JSON string interpolation with Gson serialization
- **Capture crash & invisible-bubble lockout**: caught capture exceptions in recording and multi-image flows to prevent Main-thread crashes; moved overlay alpha & `FLAG_SECURE` restoration into `finally` blocks for normal and accessibility+VLM capture paths
- **Custom theme export/import**: fixed Compose `Color.value` upper-32-bit shift bug in `SerializableThemeColors.fromTh()` and `ThemeManager.getPreviewColors()`, and added `@SerializedName` + R8 keep rules
- **Thread safety & accessibility reading**: replaced shared `SimpleDateFormat` in `AppLog` with thread-safe `DateTimeFormatter` + IO lock; synchronized `textHashes.clear()` in `RecordingCoordinator` and `ImageCollector`; filtered `ScreenReaderService` windows to `TYPE_APPLICATION` excluding our own package and fixed manifest `exported` attribute; fixed wrong `float_button_size_dp` MMKV key in `FloatingWindowViewModel` and residual old brand text in `CaptureModeCard`
- **Zero Android Lint errors**: wrapped `derivedStateOf` in `remember` (`MergedCard`), added missing English quick-toggle translations, fixed `CaptureHandler` indentation and broadcast receiver flag lint errors
- **`gemini-floaty` reliability fixes**: synchronized Keystore key creation in `SettingsStore`, fixed Back-cancel race and teardown hang in `OverlayService`, avoided eager `OfflineEngine` creation on teardown/trim, made model replacement atomic in `ModelImporter`, moved large model deletion off Main thread in `MainActivity`, and excluded `files/models` from backup/device-transfer rules

### Changed & CI/CD
- Removed timestamp from APK filenames, keeping clean versioned names (`FloatyAnswer_v1.8.0.apk`)
- Upgraded `android_build.yml` and `floaty_gemini_build.yml` to Node 24-native SHA-pinned Actions, re-enabled PR checks (lint + tests), removed `continue-on-error` from lint, fixed Kover report upload path (`reportDebug.xml`) and `workflow_dispatch` release version parsing, and attached `provider_data.json` to GitHub Releases

## [1.7.0] - 2026-08-11

### Added
- Web search now supports LLM Tool Calling mode (function calling): the request carries a `web_search` tool definition, the model decides when to search and may ask follow-up rounds, with results fed back as tool messages
- Web search unified to LLM Tool Calling mode; the legacy pre-search injection mode and its settings selector have been removed (models without function-calling support search silently disabled)
- Non-tool-mode answering requests enable `response_format: json_object` for enforced JSON output (not sent in tool mode for compatibility)
- Settings page shows a hint when the active model cannot use web search (no function-calling support)
- WebSearchToolExecutor: unified search executor shared across all 10 search providers (Tavily/Zhipu/Bocha/Exa etc.)
- Real ExaMCP provider (MCP Streamable HTTP client: initialize session handshake + tools/call JSON-RPC + SSE/JSON dual transport parsing), removing the silent Tavily fallback
- Recording guard-rails: answers already fetched are shown immediately on stop; closing the window during recording/processing only hides it while keeping data; answer cleanup skipped while processing
- Real concurrency test entry in settings (fires N concurrent requests and reports success rate) with realistic test images (720x1280 with text) so results are meaningful
- VLM timeout degradation: 120s timeout now fails over to OCR instead of silently dropping the question
- Floating window: collapsible answer cards — expand/collapse toggle with elastic collapse animation and compact answer-summary view when collapsed
- Floating window C/D: WRAP_CONTENT adaptive height
- M14 landscape/portrait rotation support
- Settings page real-time refresh support
- Four-window floating architecture: Split single floating window into A (Pill), B (Toggles), C (Status Card), D (Answer Detail) independent windows
- Constants: Added STEALTH_ALPHA, VISIBLE_ALPHA, HIDDEN_ALPHA named constants replacing hardcoded magic numbers
- WindowAContent / WindowBContent / WindowCContent / WindowDContent standalone Composables
- Configurable long-press duration slider in Settings (300ms~3000ms), user-customizable floating button hold time
- Model detection on CTA button: grays out "Configure AI Model First" when no language model is configured

### Changed
- Unified app branding and release pipeline to FloatyAnswer; lowered `minSdk` to 29 (Android 10)
- OpenAIClient: SSE parsing now handles `delta.tool_calls` (accumulated by index); in tool mode, answering requests run up to 3 rounds (2 tool rounds + final answer), each with an independent 60s timeout
- ChatMessage supports `tool_calls`/`tool_call_id` with nullable content; ChatRequest adds `tools`/`tool_choice`/`response_format` parameters
- Answer parsing hardened: tool pseudo-text is stripped block-wise preserving surrounding text (no more truncation at first `<`); question-number prefixes in answer values are stripped (e.g. `第2题：C` → `C`); Markdown answers after tool blocks are no longer discarded
- Recording mode: outer answer timeout fallback (relaxed to the tool-loop cap); progress denominator unified to max(screenshot count, recognized question count)
- Recording prompt explicitly forbids question-number prefixes in the answer/question fields (root-cause fix)
- Tool call arguments sanitized (256-char limit, control characters stripped); invalid arguments fall back to the original recognized text
- Full AI response logging downgraded to debug level to avoid unconditional log-file writes
- FloatingWindowManager fully rewritten for multi-window management: added attachA/B/C/D, detachA/B/C/D, per-window updateLayoutA/B/C/D
- FloatingWindowService heavily refactored for multi-window coordination and position synchronization
- FloatingWindowViewModel: Removed deprecated single-window methods (updateWindowPosition, updateWindowHeight, getCurrentWindowHeightPx, setCurrentWindowHeightPx, updateFloatingWindowHeight)
- RecordingResultCard refactored
- FloatingComponents: Added cardWidthDp (360.dp) as Window C/D fixed width
- Window C/D lifecycle decoupled: C for status messages only, D for answer content only
- Window D height fixed at 400% of Window C height, with vertical scrolling (capped at 560dp)
- Long-press threshold exactly aligned with animation completion progress
- HomePage model check uses `ProviderStorage.getEnabledProvidersFromUserConfigs()` to verify actual model selection
- FloatingWindowManagerTest: Added 669 lines of multi-window operation test coverage

### Fixed
- Warning log added when the tool loop hits its round cap, eliminating silent degradation
- reasoning_content is no longer promoted to content when tool_calls are present (compliant with the OpenAI requirement of content=null alongside tool_calls)
- Tool mode no longer performs duplicate pre-search injection (scheduling layer skips pre-search when tool mode is active)
- Fixed second consecutive recording not notifying results (notify idempotency flag reset on start)
- Fixed stale fallback notify coroutine stealing the new session's result after a quick stop→start (cancel leftover coroutine and reset processing flag)
- Fixed single-question outer 60s timeout leaving the floating window stuck at "fetching answer" (timeout now reports an error)
- Fixed empty answers rendering a blank answer card and clearing the clipboard (empty answers now report an error)
- Fixed late screenshots/text still processed after recording stop (late captures dropped, no more inflated counts)
- Fixed x/1 progress denominator for one-image-multi-question recordings (unified to max(screenshot count, recognized count))
- Removed plaintext API key logging in web-search settings save
- Fixed home answer button clickable in the half-configured state (model selected but API key missing); now requires both
- ThemeManager validates all 24 color fields and persists before mutating memory (import failure no longer silently lost on restart)
- Stealth mode now bypasses the D detail window for accessibility; Android 14 startForeground now passes the explicit foreground service type
- Floating window lifecycle crash chain and coordinate fixes
- Floating window recording count and drag gesture fixes
- Floating window state thread-safety and generation mechanism
- C window answer cropping (initial height, pre-measurement default, bottom crop, collapsed answer-summary invisible — multiple fixes)
- Front service notification sound removed
- POST_NOTIFICATIONS permission compatibility
- Unit test JVM explicit heap sizing and parallel limit (fixes full-suite OOM and CPU overload)
- Notification content now hidden when stealth mode is enabled — shows app name only instead of detailed content
- Stealth mode reading consolidated through AppConfig.isStealthModeEnabled(), eliminating duplicate direct MMKV access
- Window D appearing before content ready: `imageCallbacks.onResult` now sets `showAnswer` AFTER data is populated
- Window C excess blank space: initial height reduced from 200dp to 60dp, matching compact card header size
- Windows persisting after close blocking touch: snapshotFlow observer now destroys C/D when `showAnswer=false`
- Mid-release during long-press triggering scan: `Bouncy` press logic aligned with animation duration, removed 200ms hardcoded commit window
- Card alpha not applied to Window D: added `cardAlpha` parameter propagation
- Removed Success/Error badges (✓/✗) from floating pill
- `removeWindowC()` no longer cascades to destroy Window D; their lifecycles are decoupled
- Window D positioning changed to relative-to-A (instead of relative-to-C), works correctly when C is hidden
- Floating window answer card now sits flush against the main button: card positioning compensates for the button's centered transparent margin inside Window A (pillEdgeMargin), reducing the visual gap from 16dp to 0

### Removed
- PaginatedAnswerRegressionTest (obsolete after three-window architecture change)
- Deprecated ServiceContext single-window interface methods
- Floating pill Success/Error status badges (✓/✗)

## [1.6.2] - 2026-07-22

### Fixed
- **Multi-vendor page test connection bypassing model selection**: `ModelsPage` test button falls back to `availableModels.firstOrNull()` when `selectedModels` is empty, allowing testing without explicit model selection. Removed the fallback, now requires explicit model selection before testing
- **Floating pill drag freeze**: `pointerInput(pillW)` restarts gesture detector due to key change after pill's first layout measurement completes, causing `onDragCancel` to prevent re-dragging. Fixed to `pointerInput(Unit)` stable key
- **Recording progress card not showing**: `FloatingAnswerCard` extraction mistakenly used `!showCard` instead of `!showAnswer`, causing incorrect recording state judgment
- **Dark mode button theme responsiveness**: `AnimatedButton` Primary/Tonal variants now use `sandboxTheme()` `t.p` dynamic color, replacing hardcoded `PremiumPrimary`(#6C5CE7) and `darkAccentGradient`. Buttons now follow theme color changes instead of staying fixed purple
- **LLM provider URL dual-version concatenation bug**: `resolveApiUrl()` / `resolveVisionBaseUrl()` / `DynamicApiClient.testConnection()` fixed to recognize only `/v1` — now uses regex `.*/v\\d+\\w*$` to match any `/vN` version suffix (v1/v2/v3/v4/v1beta etc.), fixing incorrect `/v4/v1/chat/completions` concatenation for Zhipu(v4), Doubao(v3), Baidu Qianfan(v2)
- **DynamicApiClient URL double path**: `buildModelListUrl()` clears known endpoint suffixes before appending `/models`; `testConnection()` adds detection for hosts that are already complete chat URLs
- **SettingsPage quick test URL**: URL stripping logic upgraded to be version-aware, supporting `/v2/`, `/v3/` etc. paths
- **DynamicApiClient duplicate catch**: Removed duplicate `TimeoutCancellationException` catch block and duplicate `throw e` in `testConnection()`

### Changed
- Multi-vendor model test connection logic: Uses only explicitly selected models, no longer falls back to the first available model
- `ProviderConfigResolver.resolveApiUrl()` adds `endsWith("/chat/completions")` precondition check to avoid duplicate concatenation when URL is already complete
- Test `resolveApiUrl - host with trailing slash` case updated to match fixed expected value
- **LLM answer `maxTokens` 512 → 4096**, preventing truncation in reasoning mode / complex questions

### Refactored
- **Icon deduplication**: `IcCapture` (magnifier) merged into `LocalIcons.Search`; `IcVision` changed to `LocalIcons.Vision` alias. Removed 31 lines of duplicate path definitions
- **Theme compliance**: In `PillButtonCard.kt`, 6 hardcoded `Color(0xFF...)` values in `pillVisual()` and 3 in `StatusDot()` all replaced with theme color constants. Added `ImageCollectingPurple/Dark/Light` color constants
- **Animation testability**: Extracted `computeButtonScale()` pure function and `resolvePillClickAction()` pure function, added 8 unit tests

### Added
- `FloatingAnswerCard.kt` — independent answer card component, supporting pagination/progress/single-question three modes
- 18 regression tests (`resolvePillClickAction` 4 + `computeButtonScale` 4, expanded from original 10 to 18)

## [1.6.1] - 2026-07-19

### Added
- Multi-language output support: Home page output language dropdown expanded to 11 items, covering Chinese/English/Japanese/French/German/Spanish/Portuguese/Korean/Russian(VLM)/Arabic(VLM)/Other(VLM)
- First-launch dialog adds "Follow System" option — no longer overrides Android Locale when selected
- Added 11 language constants with full Locale/Prompt mapping
- `Constants.PROMPT_VERSION = 2`: Prompt version tracking constant + build-time AppLog logging
- `Constants.promptStr()` private helper function, unified prompt string loading entry point
- Output language dropdown marks Japanese/Korean with `(VLM)`, indicating vision mode requirement

### Changed
- LLM core system prompt restructured: Added role definition, behavior guidelines, 4 Few-shot examples
- App icon redesigned: New logo features book + AI circuit nodes + coral warm-tone question mark, brand cream background (#FAF9F5)
- Adaptive icon background changed from blue (#4A6CF7) to brand cream, unified with Claude Warm design system
- Play Store listing icon updated to 512px new logo
- Web search context instructions clarified: Added search result usage rules
- VLM vision prompts (single/multi-image) changed from hardcoded Chinese to bilingual Chinese/English resources
- `countQuestions()` prompt changed from hardcoded Chinese to bilingual resources
- Output language instruction "Please answer in X" changed from hardcoded to string resource
- SettingsCard question type labels no longer hardcoded in Chinese, uses `MyApplication.getString()` locale-aware
- LanguageUtil comments updated: from "supports Chinese/English" to "supports Chinese/English/Japanese/Korean/French/German/Spanish/Portuguese/Russian/Arabic etc."
- LanguageUtil: Skips `attachBaseContext` override in Follow System mode
- Constants: `promptLocale` supports all languages + system default
- PillButtonCard: Floating pill primary color changed to theme-responsive (`t.p→t.pe`), Idle state no longer hardcoded dark purple `#2D2B55`, fully matching DESIGN.md Claude Warm specification; shadows/glow/progress arc synced with theme palette
- **Test performance optimization**: Eliminated artificial delays (delay/sleep) in unit tests, full test suite latency reduced from ~28s to ~1.2s (24x speedup)
  - `CaptureHandlerTest` switched to `TestCoroutineScheduler` virtual time, 22 `delay()` calls replaced with `advanceUntilIdle()`
  - `RecordingCoordinatorTest` 25 `delay(500/300/100)` reduced to `delay(1)`, `coAnswers` delay retained but significantly reduced
  - `AnswerFetcherTest` 4 `Thread.sleep()` reduced to 1ms
  - `RecordingCoordinatorProgressTest` independent `delay()` reduced to 1ms, mock internal delays reduced to 50/30ms
  - `OpenAIClientTest` MockWebServer `setBodyDelay` 5s→2s, coroutine delay reduced
- All 96 tests passing, zero production code changes

### Removed
- Removed splash screen: SplashActivity removed, app launches directly to MainActivity with zero delay
- Removed old robot icon foreground (icon_foreground.png) and old mipmap webp fallback files

### Fixed
- Output language selection no longer overrides UI language: MergedCard removed `saveLanguage(code)` call, output language fully decoupled from UI language
- `promptResources` changed from lazy val to `getPromptResources()` function — prompts take effect immediately on language switch without restart
- LanguageUtil unknown language code fallback unified to ENGLISH (consistent with Constants prompt routing)
- VLM suffix `(VLM)` stripping logic extracted from 3 duplicate locations into `cleanOutputLang()` helper function
- `normalizeQuestionTypes`: Added "不定项" matching, supports locale-aware normalization for both Chinese and English question type labels
- FloatingWindowRegressionTest: `pillVisual` signature adapted for `Th` theme parameter
- LanguageUtilTest: unknown code fallback assertion updated from SIMPLIFIED_CHINESE to ENGLISH
- OpenAIClientTest: mock adapted for new `getPromptResources()` API
- Eliminated all 28 test compilation warnings: Robolectric/Android deprecated APIs, Kotlin `createTempDir`, missing `@OptIn`, redundant `is` checks
- ConfigStorageTest tautological assertion fixed: Changed to crash-free validation

## [1.6.0] - 2026-07-18

### Added
- Custom prompts: LLM system prompts and VLM vision prompts both customizable in settings page, leave empty for defaults
- Magnifier icon scaling: Settings page floating window appearance section adds icon scale slider (0.5x~2.0x), independently adjusts icon size
- Multi-image mode: Multiple screenshots automatically deduplicated and merged for LLM answering
- Theme options system: Multi-theme switching + JSON import/export interface

### Fixed
- RecordingCoordinator thread safety hardening (AtomicInteger + CopyOnWriteArrayList + synchronized)
- ImageCollector thread safety hardening
- Show answer summary instead of full question when floating window is collapsed
- Home page settings icon uses VectorDrawable instead of inaccurate inline ImageVector
- Home page dropdown cannot be closed on second click
- UIConfig hardcoded theme ID changed to constant reference

### Changed
- Vendor data source switched to OpenCode, sync manager adapted
- Added provider_data.json generation script
- Test coverage improved: Added RecordingCoordinator tests

## [1.5.1] - 2025-11

### Fixed
- Parallel mode answer order fix: Answers no longer out of order, now follow original question sequence

## [1.5.0] - 2025-10

### Changed
- Large file splitting: CommonComponents(1256 lines)→5 files, OpenAIClient(996 lines)→2 files, AppConfig(1005 lines)→8 files (Facade pattern)
- Added 38 unit tests covering JSON parsing, dialog queuing, prompt generation
- Vendor list expanded from 13 to 52
- System prompt condensed by ~80%
- maxTokens 1024→512, timeout 180s→60s
- Parallel mode enabled by default, concurrency defaults to 10

### Fixed
- Recording mode captureCount not incrementing causes results not to display
- Stealth mode / floating window appearance settings not taking effect immediately
- Floating window size slider not working
- Vendor URL / About page GitHub link unresponsive to clicks
- Search toggle state lost after restart
- Inconsistent question type translation causes AI to output wrong question types
- Answer card truncated when too long

### UI
- Custom app icon (neural network nodes + checkmark design)
- Android 12+ splash screen linked with new icon
- Floating window default size 56→40
- VLM quick toggle automatically enabled based on vision model configuration

## [1.4.1] - 2025-09

### Added
- Quick button layout setting: Arc layout / Horizontal layout

### Fixed
- Status card icon color adaptation in dark mode
- Settings page merges concurrency setting and connection test into the same card

## [1.4.0] - 2025-08

### Added
- Recording mode: Continuously capture multiple questions, auto-deduplicate, unified answer output
- Cancel search: HTTP requests switched to OkHttp async API, connections cancelled on coroutine cancellation
- Quick panel spring animation

## [1.3.1] - 2025-07

### Fixed
- 12 null-safety / thread-safety / resource leak / logic error fixes
- Security enhancements: EncryptedSharedPreferences downgrade protection, log sanitization, certificate pinning
- Build optimization: Signature fallback, abiFilters compatibility, AGP internal API replacement
- Floating window quick toggles (VLM, web search, deep thinking)
- Floating window interaction and position fixes

## [1.3.0] - 2025-06

### Changed
- Floating window UI refactored: Buttons displayed independently, unified dark gray color scheme
- Status messages integrated into title right side
- Concurrent test feedback fixes

## [1.2.1] - 2025-05

### Changed
- Global click feedback: Dark mode purple glow outline + light mode soft ripple
- CTA buttons redesigned as bright purple glow gradient
- Background color optimized (ivory warm tone)

## [1.2.0] - 2025-04

### Added
- Screen reading mode: Extracts on-screen text via AccessibilityService
- VLM vision model integration as OCR alternative

### Fixed
- Regex crash fixes, copy content optimization
- Dark mode UI fixes (double border, shadow system rewrite)
- Component rendering fixes (graphicsLayer order, icon colors, etc.)

## [1.1.0] - 2025-03

### Added
- Regex filter toggle (multi-question search control)
- Thinking mode toggle (DeepSeek-R1 and other reasoning models)

## [1.0.0] - 2025-02

### Fixed
- 10 bug fixes (VLM fallback, memory leaks, race conditions, etc.)
- Performance optimization: Global Gson instance, automatic HTTP connection closure
- JSON parsing 5-level fallback strategy

## [0.9.0] - 2025-01

### Added
- Parallel answering mode (configurable concurrency 1-10)
- API latency test button
- GitHub Actions auto-build

## [0.8.0] - 2024-12

### Changed
- Frosted glass material cards
- Gradient glow buttons
- Real-time theme switching (Follow System / Light / Dark)
- Color system refactoring

## [0.7.0] - 2024-11

### Added
- Vision Model (VLM) integration
- Multi-question mode per-question search optimization
- Image compression optimization (2048x2048 limit)
- `api/vision/` module separated

## [0.6.0] - 2024-10

### Added
- Tavily web search engine integration
- Floating window drag-and-drop + edge snap
- Floating window appearance customization (button size, opacity)

## [0.5.0] - 2024-09

### Changed
- API Key encrypted storage (EncryptedSharedPreferences)
- BaseActivity unified language configuration
- Internationalization improvements (Chinese/English switching)
- Network pre-check + auto-retry
- Removed redundant ML Kit dependencies (-10MB)

## [0.4.0] - 2024-08

### Fixed
- Prompt optimization
- GPT-5 markdown format compatibility

## [0.3.0] - 2024-07

### Added
- Pre-OCR cropping functionality

## [0.2.0] - 2024-06

### Fixed
- Release build unable to make AI API requests

## [0.1.0] - 2024-05

### Added
- Initial release
