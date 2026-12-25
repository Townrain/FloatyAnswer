plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Version can be overridden from CI (or a local shell) without editing this file.
val versionCodeOverride = System.getenv("FLOATY_VERSION_CODE")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
val versionNameOverride = System.getenv("FLOATY_VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() }

android {
    namespace = "com.floaty.gemini"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.floaty.gemini.offline"
        minSdk = 26
        targetSdk = 35
        versionCode = versionCodeOverride ?: 6
        versionName = versionNameOverride ?: "1.5.0"
    }

    signingConfigs {
        // Release keystore supplied through environment variables (CI secrets):
        // FLOATY_KEYSTORE_PATH, FLOATY_KEYSTORE_PASSWORD, FLOATY_KEY_ALIAS, FLOATY_KEY_PASSWORD.
        // Without them the release APK is unsigned; it never silently uses the debug key.
        val storePath = System.getenv("FLOATY_KEYSTORE_PATH")?.trim()
        if (!storePath.isNullOrEmpty()) {
            require(file(storePath).isFile) {
                "FLOATY_KEYSTORE_PATH is set but does not point to a file: $storePath"
            }
            create("release") {
                storeFile = file(storePath)
                storePassword = System.getenv("FLOATY_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("FLOATY_KEY_ALIAS")
                keyPassword = System.getenv("FLOATY_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // The offline engine's native libraries (ML Kit + MediaPipe) add ~100 MB across four
            // ABIs. Release builds ship 64-bit ARM only; debug builds keep all ABIs for emulators.
            ndk {
                abiFilters += "arm64-v8a"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val releaseSigning = signingConfigs.findByName("release")
            // Explicit local opt-in only: FLOATY_ALLOW_DEBUG_SIGNING=true signs the release
            // build with the debug key. Otherwise a missing keystore yields an unsigned APK.
            val allowDebugSigning =
                System.getenv("FLOATY_ALLOW_DEBUG_SIGNING")?.trim()?.equals("true", ignoreCase = true) == true
            signingConfig = when {
                releaseSigning != null -> releaseSigning
                allowDebugSigning -> signingConfigs.getByName("debug")
                else -> null
            }
            if (releaseSigning == null && !allowDebugSigning) {
                logger.warn("Floaty Gemini: no FLOATY_KEYSTORE_PATH configured; release APK will be unsigned.")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Offline mode: on-device OCR, language detection, translation and a small LLM (Gemma).
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mediapipe:tasks-genai:0.10.24")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
}
