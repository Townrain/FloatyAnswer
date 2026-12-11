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
4. Tap the bubble in any app. The screen freezes so you can **circle or doodle** over the part you want to ask about, like Gemini's Circle to Search. Drag the corner brackets to adjust the selection. Then tap a quick action (Answer it, Explain, Translate, Summarize, What is this?) or type your own question in **Ask Gemini** and send. If you don't draw anything, the whole screen is sent. To send the whole screen right away, turn off **Draw to select** in the app. Drag the bubble to move it. Long-press it, or use the notification's **Stop** action, to close it.

## Building

The APK is built by `.github/workflows/floaty_gemini_build.yml`. Each run uploads it as an artifact and publishes it as a pre-release. To build it yourself, install JDK 17 and the Android SDK (API 35), then run:

```bash
cd gemini-floaty
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

When no release keystore is configured, the release APK is signed with the debug key. To sign it with your own key, set `FLOATY_KEYSTORE_PATH`, `FLOATY_KEYSTORE_PASSWORD`, `FLOATY_KEY_ALIAS` and `FLOATY_KEY_PASSWORD`.
