import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kover)
}

// 读取local.properties
val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    FileInputStream(localPropertiesFile).use(localProperties::load)
}

// Helper to read properties while providing a default fallback
fun getProperty(key: String, defaultValue: String = ""): String =
    localProperties.getProperty(key) ?: defaultValue

android {
    namespace = "com.hwb.aianswerer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hwb.aianswerer"
        minSdk = 29
        targetSdk = 35
        versionCode = 28
        versionName = "1.9.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Allow Android framework calls in JUnit tests (e.g., android.util.Log)
        testOptions {
            unitTests {
                isReturnDefaultValues = true
                isIncludeAndroidResources = true
                // Robolectric 测试 JVM：显式堆大小防止 OOM（GC 风暴吃满 CPU），
                // 限制并行 fork 数避免多 JVM 同时初始化打满 CPU
                all { test ->
                    test.maxHeapSize = "2g"
                    test.maxParallelForks = 2
                }
            }
        }

        // BuildConfig字段 - 从local.properties读取
        val apiUrl = getProperty("api.url", "https://api.openai.com/v1/chat/completions")
        val apiKey = getProperty("api.key", "")
        val apiModel = getProperty("api.model", "gpt-4")
        buildConfigField("String", "API_URL", "\"$apiUrl\"")
        buildConfigField("String", "API_KEY", "\"$apiKey\"")
        buildConfigField("String", "API_MODEL", "\"$apiModel\"")
    }

    // Release签名配置
    signingConfigs {
        create("release") {
            val storeFile = getProperty("signing.storeFile")
            val storePassword = getProperty("signing.storePassword")
            val keyAlias = getProperty("signing.keyAlias")
            val keyPassword = getProperty("signing.keyPassword")

            if (storeFile.isNotEmpty() && storePassword.isNotEmpty() && keyAlias.isNotEmpty() && keyPassword.isNotEmpty()) {
                this.storeFile = file(storeFile)
                this.storePassword = storePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
                println("Release signing configuration loaded from local.properties")
            }
        }
    }

    // APK命名规则
    applicationVariants.all {
        val versionNameValue = versionName
        outputs.all {
            // 使用安全的方式重命名APK，避免依赖AGP内部API
            try {
                val outputImpl = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
                outputImpl.outputFileName = "FloatyAnswer_v${versionNameValue}.apk"
            } catch (e: Exception) {
                println("Warning: Could not rename APK output: ${e.message}")
            }
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            ndk {
                // Debug 保留 arm64-v8a (真机) 与 x86_64 (模拟器)
                //noinspection ChromeOsAbiSupport
                abiFilters += setOf("arm64-v8a", "x86_64")
            }
        }
        release {
            isMinifyEnabled = true  // 启用R8代码混淆和优化
            isShrinkResources = true  // 启用资源压缩
            ndk {
                // Release 仅保留 64 位真机架构，减少 ~11.6 MB 模拟器原生库体积
                //noinspection ChromeOsAbiSupport
                abiFilters += setOf("arm64-v8a")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Release签名：未提供完整签名配置时保持未签名，不静默降级到 debug 密钥
            val releaseSigningConfig = signingConfigs.getByName("release")
            if (releaseSigningConfig.storeFile != null) {
                signingConfig = releaseSigningConfig
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.robolectric)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)

    // ML Kit for text recognition (Chinese recognizer supports Latin text)
    implementation(libs.mlkit.text.recognition.chinese)

    // OkHttp for HTTP requests
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)

    // Gson for JSON parsing
    implementation(libs.gson)

    // Kotlin Coroutines
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.core)
    testImplementation(libs.coroutines.test)

    // Lifecycle components
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)

    // Jetpack Compose
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.animation)
    // implementation("androidx.compose.material:material-icons-extended") // 移除：使用本地图标定义，减少13.1 MB
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.test.manifest)

    implementation(libs.mmkv)

    // Security - EncryptedSharedPreferences for API Key storage
    implementation(libs.security.crypto)

    // Shizuku (shell-privilege silent screen capture & UiAutomation screen reading)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    // HiddenApiBypass (Android 12+ SurfaceControl.Transaction.setSkipScreenshot & UiAutomation reflection)
    implementation(libs.hiddenapibypass)
}

// Kover code coverage configuration
kover {
    reports {
        filters {
            excludes {
                classes("com.hwb.aianswerer.ui.theme.*")
                classes("com.hwb.aianswerer.BuildConfig")
            }
        }
    }
}
