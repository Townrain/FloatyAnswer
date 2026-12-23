# Floaty Gemini

Floaty Gemini puts a floating bubble on top of every app. Tap the bubble and the app takes a screenshot (it hides its own overlays first), sends it to Google Gemini with your prompt, and shows the answer in a floating card.

## Files

| File | Purpose |
|---|---|
| `app/src/main/AndroidManifest.xml` | Permissions (INTERNET, SYSTEM_ALERT_WINDOW, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PROJECTION, POST_NOTIFICATIONS) and the `mediaProjection` foreground service |
| `app/build.gradle.kts` | App module config and dependencies (OkHttp, coroutines, Material, AndroidX) |
| `MainActivity.kt` | Settings screen (API key, model, prompt) and the overlay, notification and screen-capture permission launchers |
| `OverlayService.kt` | Foreground service: MediaProjection capture, the draggable bubble, the draw-to-select screen and the result card |
| `SelectionOverlayView.kt` | Full-screen view for doodling a selection, with corner brackets you can drag |
| `GeminiApiClient.kt` | OkHttp client that posts the JPEG and prompt to `generateContent` and parses the reply |
| `SettingsStore.kt` | Settings storage. The API key is encrypted with an Android Keystore AES-GCM key. |

## Using the app

1. Install the APK and open **Floaty Gemini**.
2. Paste your Gemini API key from <https://aistudio.google.com/app/apikey>. You can also change the model and the prompt.
3. Tap **Start floating bubble**. Allow "Display over other apps", then allow notifications, then allow screen capture. When asked, choose **Entire screen**.
4. Tap the bubble in any app. The screen freezes. **Circle or doodle** over the part you want to ask about, and it is sent to Gemini automatically about half a second after you lift your finger (grab a corner and drag within that moment to fine-tune the selection). Press Back to cancel. While an answer card is open, tapping the bubble hides it (a green dot on the bubble shows a hidden answer is waiting) and tapping again shows it. The card stays until you press **✕**; after that, the next tap scans again. To send the whole screen with one tap instead, turn off **Draw to select** in the app. Drag the bubble to move it. Long-press it, or use the notification's **Stop** action, to close it (allow notifications to see the notification; the Permissions card has an **Allow notifications** button that opens the system settings if you previously denied them).

## Building

The APK is built by `.github/workflows/floaty_gemini_build.yml`. It runs on pushes to `main`/`master` that touch `gemini-floaty/**` or the workflow file, and on manual **workflow_dispatch**. Each run uploads the APKs as a workflow artifact (30 days). A pre-release is published only for a `main`/`master` push or a manual run **and** only when the release APK was signed with your keystore; other branches build artifacts but never publish.

To build it yourself, install JDK 17 and the Android SDK (API 35), then run:

```bash
cd gemini-floaty
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk (or app-release-unsigned.apk)
```

### Release signing

The release build **no longer falls back to the debug signing key**. With no release keystore configured, `assembleRelease` produces an **unsigned** APK (`app/build/outputs/apk/release/app-release-unsigned.apk`) instead of a debug-signed one. For local testing only, you can opt in explicitly:

```bash
FLOATY_ALLOW_DEBUG_SIGNING=true ./gradlew assembleRelease   # debug-signed, local testing only
```

To sign with your own key locally, set `FLOATY_KEYSTORE_PATH`, `FLOATY_KEYSTORE_PASSWORD`, `FLOATY_KEY_ALIAS` and `FLOATY_KEY_PASSWORD`. In CI the workflow reads these GitHub Actions secrets: `FLOATY_KEYSTORE_BASE64` (base64-encoded keystore file), `FLOATY_KEYSTORE_PASSWORD`, `FLOATY_KEY_ALIAS` and `FLOATY_KEY_PASSWORD`; it decodes the keystore into `$RUNNER_TEMP` with mode 600 and exports the `FLOATY_*` environment variables to the build. The workflow verifies the release APK with `apksigner` and rejects an unsigned APK or one signed with the Android debug key.

If the `FLOATY_KEYSTORE_*` secrets are not configured (for example in a fork), the run still succeeds and uploads an unsigned release APK plus the debug APK, the signing check is skipped, and no pre-release is published; a note is written to the step summary. Configure all four secrets to enable publishing pre-releases.

### Version

The version defaults to `versionCode` 3 / `versionName` 1.2.0. Override them with the environment variables `FLOATY_VERSION_CODE` (positive integer) and `FLOATY_VERSION_NAME`. The workflow sets `FLOATY_VERSION_CODE=${{ github.run_number }}` and `FLOATY_VERSION_NAME=1.2.0-build.${{ github.run_number }}` and names the artifacts `FloatyGemini-v<versionName>.apk`, `FloatyGemini-v<versionName>-unsigned.apk` and `FloatyGemini-v<versionName>-debug.apk`. Pre-release tags remain `floaty-gemini-build-<run_number>`.

## Offline mode

The **Online / Offline** card picks which engine answers:

- **Auto** (default): uses the Gemini API when there is internet and an API key. Otherwise it uses the on-device engine. If the connection drops during a request, it also falls back to the on-device engine.
- **Online**: always uses the Gemini API.
- **Offline**: always uses the on-device engine.

The on-device engine reads the text in the selection with ML Kit OCR. It translates that text to Tagalog, or to English if the text is already Tagalog.

1. While online, tap **Download offline translator** (about 30 MB, ML Kit English ↔ Tagalog). This alone is enough for offline translation, but it sounds literal.
2. Optional: import **Gemma 3 1B** (`gemma3-1b-it-int4.task`, about 550 MB, from <https://huggingface.co/litert-community/Gemma3-1B-IT>) with **Choose Gemma model file**. Gemma runs on the phone through MediaPipe LLM Inference. It gives natural, emotional translations rather than robotic ones, and it fits a 4 GB phone. If Gemma fails or the phone runs low on memory, ML Kit is used instead.
