# Floaty Gemini

Floaty Gemini puts a floating bubble on top of every app. Tap the bubble and the app takes a screenshot (it hides its own overlays first), sends it to Google Gemini with your prompt, and shows the answer in a floating card. An optional on-device mode translates Latin-script text to Tagalog (or Tagalog to English) without internet.

This folder builds the **Floaty Gemini Offline** edition (application id `com.floaty.gemini.offline`). It installs alongside the original `com.floaty.gemini` app; see [Install and upgrades](#install-and-upgrades).

## Files

| File | Purpose |
|---|---|
| `app/src/main/AndroidManifest.xml` | Permissions (INTERNET, ACCESS_NETWORK_STATE, SYSTEM_ALERT_WINDOW, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PROJECTION, POST_NOTIFICATIONS) and the `mediaProjection` foreground service |
| `app/build.gradle.kts` | App module config and dependencies (OkHttp, coroutines, Material, AndroidX, ML Kit, MediaPipe) |
| `MainActivity.kt` | Settings screen (API key, model picker, prompt, Online / Offline mode, translation model download, Gemma import) and the overlay, notification and screen-capture permission launchers |
| `OverlayService.kt` | Foreground service: MediaProjection capture, the draggable bubble, the draw-to-select screen, the result card, and the Online / Offline routing |
| `SelectionOverlayView.kt` | Full-screen view for doodling a selection, with corner brackets you can drag |
| `GeminiApiClient.kt` | OkHttp client that lists models, posts the JPEG and prompt to `generateContent` and parses the reply |
| `OfflineEngine.kt` | On-device translator: ML Kit OCR + language ID + translation, optional Gemma 3 1B via MediaPipe LLM Inference |
| `ModelImporter.kt` | Application-scoped copy of a picked `.task` model into app storage (progress, `.part` file, completion state) |
| `SettingsStore.kt` | Settings storage. The API key is encrypted with an Android Keystore AES-GCM key. |

## Using the app

1. Install the APK and open **Floaty Gemini Offline**.
2. Paste your Gemini API key from <https://aistudio.google.com/app/apikey>. You can also change the model and the prompt. **Choose model** lists every model your key can call with `generateContent` and lets you pick one. Only **Online** mode requires a key.
3. Tap **Start floating bubble**. Allow "Display over other apps", then allow notifications, then allow screen capture. When asked, choose **Entire screen**.
4. Tap the bubble in any app. The screen freezes. **Circle or doodle** over the part you want to ask about, and it is sent to Gemini automatically about half a second after you lift your finger (grab a corner and drag within that moment to fine-tune the selection). Press Back to cancel. While an answer card is open, tapping the bubble hides it (a green dot on the bubble shows a hidden answer is waiting) and tapping again shows it. The card stays until you press **✕**; after that, the next tap scans again. If the card shows an error, tapping the bubble retries the scan (a hidden error card is shown again first). While a request is still running, a tap just says it is still working. To send the whole screen with one tap instead, turn off **Draw to select** in the app. Drag the bubble to move it. Long-press it, or use the notification's **Stop** action, to close it (allow notifications to see the notification; the Permissions card has an **Allow notifications** button that opens the system settings if you previously denied them).

## Install and upgrades

This module builds **Floaty Gemini Offline** with application id `com.floaty.gemini.offline`; the previous app used `com.floaty.gemini`. Android treats them as two separate apps: the new one installs alongside the old one, but settings, the encrypted API key and downloaded models are **not** migrated, and if both are running you get two bubbles and two foreground services. If you do not want both, uninstall the old app before installing this edition. The debug build uses `com.floaty.gemini.offline.debug` and installs alongside the release build.

## Building

The APK is built by `.github/workflows/floaty_gemini_build.yml`. It runs on pushes to `main`/`master` that touch `gemini-floaty/**` or the workflow file, and on manual **workflow_dispatch**. Each run uploads the APKs as a workflow artifact (30 days). A pre-release is published only for a `main`/`master` push or a manual run **and** only when the release APK was signed with your keystore; other branches build artifacts but never publish.

To build it yourself, install JDK 17 and the Android SDK (API 35), then run:

```bash
cd gemini-floaty
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk (or app-release-unsigned.apk)
```

### ABIs and APK size

ML Kit and MediaPipe ship large native libraries for every ABI. The **release** build is therefore filtered to `arm64-v8a` only and is about 45 MB (unsigned); the **debug** build keeps all four ABIs for emulators and is about 167 MB. A 64-bit ARM phone is required for the release APK. If you need a release build for x86_64/ChromeOS or 32-bit devices, add the ABI to the `ndk { abiFilters }` block in `app/build.gradle.kts` for that build.

### Release signing

The release build **no longer falls back to the debug signing key**. With no release keystore configured, `assembleRelease` produces an **unsigned** APK (`app/build/outputs/apk/release/app-release-unsigned.apk`) instead of a debug-signed one. For local testing only, you can opt in explicitly:

```bash
FLOATY_ALLOW_DEBUG_SIGNING=true ./gradlew assembleRelease   # debug-signed, local testing only
```

To sign with your own key locally, set `FLOATY_KEYSTORE_PATH`, `FLOATY_KEYSTORE_PASSWORD`, `FLOATY_KEY_ALIAS` and `FLOATY_KEY_PASSWORD`. In CI the workflow reads these GitHub Actions secrets: `FLOATY_KEYSTORE_BASE64` (base64-encoded keystore file), `FLOATY_KEYSTORE_PASSWORD`, `FLOATY_KEY_ALIAS` and `FLOATY_KEY_PASSWORD`; it decodes the keystore into `$RUNNER_TEMP` with mode 600 and exports the `FLOATY_*` environment variables to the build. The workflow verifies the release APK with `apksigner` and rejects an unsigned APK or one signed with the Android debug key.

If the `FLOATY_KEYSTORE_*` secrets are not configured (for example in a fork), the run still succeeds and uploads an unsigned release APK plus the debug APK, the signing check is skipped, and no pre-release is published; a note is written to the step summary. Configure all four secrets to enable publishing pre-releases.

### Version

The version defaults to `versionCode` 6 / `versionName` 1.5.0. Override them with the environment variables `FLOATY_VERSION_CODE` (positive integer) and `FLOATY_VERSION_NAME`. The workflow sets `FLOATY_VERSION_CODE=${{ github.run_number }}` and `FLOATY_VERSION_NAME=1.5.0-build.${{ github.run_number }}` and names the artifacts `FloatyGemini-v<versionName>.apk`, `FloatyGemini-v<versionName>-unsigned.apk` and `FloatyGemini-v<versionName>-debug.apk`. Pre-release tags remain `floaty-gemini-build-<run_number>`.

## Offline mode

Offline mode is a **translator, not an answer engine**. It reads text from the selection with ML Kit OCR and translates it on the phone. It does **not** read your prompt, answer questions or describe pictures.

- OCR is Latin script only (`com.google.mlkit:text-recognition`, `TextRecognizerOptions.DEFAULT_OPTIONS`). English, Tagalog and other Latin-script languages work; Chinese, Japanese, Korean, Devanagari and other writing systems are not recognized and the card says "No text was found in the selection". For those, use **Online** mode (Gemini reads the screenshot itself).
- Direction: Tagalog text is translated to English; any other detected Latin-script language is translated to Tagalog (ML Kit pivots through English). English ↔ Tagalog is the main pair.
- Text longer than 2000 characters is cut at 2000 code points (never inside an emoji) and the result ends with a note saying so.
- If language detection returns `und` (very short or ambiguous text), the source is assumed to be English. If the detected language is not supported by ML Kit Translate, the card explains that instead of silently translating from English.

The **Online / Offline** card picks the engine:

- **Auto** (default): uses the Gemini API when there is internet and an API key. Otherwise it falls back to offline translation, and the card starts with a warning that says so ("Gemini is not available … This is an offline translation, not an answer to your prompt"). If the connection drops during a request, the same offline translation is used and labelled the same way.
- **Online**: always uses the Gemini API (needs an API key and internet).
- **Offline**: always uses the on-device translator, with no warning banner.

### Translation models

1. While online, tap **Download Tagalog translation model** (about 30 MB, ML Kit English ↔ Tagalog). This is the only model needed for English ↔ Tagalog; English is built into ML Kit and is not downloaded.
2. Other Latin-script source languages are downloaded automatically the first time ML Kit sees them, so that first translation needs internet. The download button only fetches the Tagalog model.
3. The status line reads "Offline translator (English ↔ Tagalog): ready" once the Tagalog model is on the device.
4. If a needed model is missing and the phone has no validated internet connection, the card reports the missing model right away instead of waiting for ML Kit's downloader. A download that is attempted (automatically or from the button) gives up after 45 seconds and reports a timeout, so a broken connection cannot leave the card spinning.

### Optional Gemma 3 1B

Gemma is optional. Without it, ML Kit Translate answers (literal but quick). With it, a small on-device LLM translates the text and usually sounds more natural.

- Download `gemma3-1b-it-int4.task` (529 MB, 2048-token context) from <https://huggingface.co/litert-community/Gemma3-1B-IT> (free Hugging Face account; accept the Gemma licence) and pick it with **Choose Gemma model file (.task)**. Only `.task` files are accepted; the file is copied into app-private storage, so the original download can be deleted afterwards.
- **Requirements:** 4 GB RAM is the minimum and 6 GB+ is more comfortable; Google recommends at least 4 GB for Gemma 3 1B. The first translation can take 10–30 seconds. The model stays loaded until the service stops, the model is removed, or Android reports memory pressure.
- The app sets MediaPipe's token budget to 2048 to match the recommended `.task`. Other variants (1280- or 4096-token context) are not tuned for and may fail or be cut off.
- A `.task` file is a zip archive. On load the app reads its `METADATA` entry: when the bundle embeds a `<start_of_turn>` prompt template (as the recommended Gemma 3 task does), MediaPipe adds the chat wrapper itself and the app sends only the instruction and text; otherwise the app adds the Gemma chat markers itself.
- **Low memory:** if Android reports memory pressure (`onTrimMemory` at or above `TRIM_MEMORY_RUNNING_LOW`) or Gemma runs out of memory, the engine is unloaded and Gemma is skipped for the rest of this service session (ML Kit is used). Start the bubble again to retry Gemma.
- Any other Gemma failure (bad or unsupported file, empty reply) falls back to ML Kit and the result ends with a short note. Out-of-memory is reported as an error instead of immediately allocating again for ML Kit.
- **Remove Gemma model** asks for confirmation, deletes the ~550 MB file and tells a running bubble to drop the loaded engine. Re-importing a different file replaces the old one and reloads the engine on the next translation.

### Notes and limits

- The offline path does not use the prompt or the chosen Gemini model.
- Auto never sends the screenshot to Gemini when there is no key or no validated internet connection.
- The **Download Tagalog translation model** button only covers English ↔ Tagalog; other source languages need one online translation first.
- Offline translation is a best-effort helper: ML Kit is documented for casual translations, and Gemma 3 1B is a small model that can be wrong.
