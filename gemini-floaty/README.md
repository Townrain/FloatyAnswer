# Floaty Gemini

Floaty Gemini puts a floating bubble on top of every app. Tap the bubble and the app takes a screenshot (it hides its own overlays first), sends it to Google Gemini with your prompt, and shows the answer in a floating card.

## Files

| File | Purpose |
|---|---|
| `app/src/main/AndroidManifest.xml` | Permissions (INTERNET, SYSTEM_ALERT_WINDOW, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PROJECTION, POST_NOTIFICATIONS) and the `mediaProjection` foreground service |
| `app/build.gradle.kts` | App module config and dependencies (OkHttp, coroutines, Material, AndroidX) |
| `MainActivity.kt` | Settings screen (API key, model, prompt) and the overlay, notification and screen-capture permission launchers |
| `OverlayService.kt` | Foreground service: MediaProjection capture, the draggable bubble and the result card |
| `GeminiApiClient.kt` | OkHttp client that posts the JPEG and prompt to `generateContent` and parses the reply |
| `SettingsStore.kt` | Settings storage. The API key is encrypted with an Android Keystore AES-GCM key. |

## Using the app

1. Install the APK and open **Floaty Gemini**.
2. Paste your Gemini API key from <https://aistudio.google.com/app/apikey>. You can also change the model and the prompt.
3. Tap **Start floating bubble**. Allow "Display over other apps", then allow notifications, then allow screen capture. When asked, choose **Entire screen**.
4. Tap the bubble in any app to get an answer. Drag the bubble to move it. Long-press it, or use the notification's **Stop** action, to close it.

## Building

The APK is built by `.github/workflows/floaty_gemini_build.yml`. Each run uploads it as an artifact and publishes it as a pre-release. To build it yourself, install JDK 17 and the Android SDK (API 35), then run:

```bash
cd gemini-floaty
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

When no release keystore is configured, the release APK is signed with the debug key. To sign it with your own key, set `FLOATY_KEYSTORE_PATH`, `FLOATY_KEYSTORE_PASSWORD`, `FLOATY_KEY_ALIAS` and `FLOATY_KEY_PASSWORD`.
