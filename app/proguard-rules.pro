# Project ProGuard / R8 rules
# Note: Google ML Kit, Play Services, OkHttp, Okio, Gson, Coroutines, and Compose
# all ship their own consumer ProGuard rules inside their AARs/JARs.
# Avoid blanket `-keep class <third-party>.** { *; }` rules so R8 can shrink unused code.

# ========================================
# 通用规则
# ========================================

# 保留源文件名和行号信息，便于调试崩溃堆栈
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 保留注解、泛型签名与异常信息（Gson / Compose / 协程必需）
-keepattributes *Annotation*,Signature,Exceptions

# ========================================
# MMKV 相关规则
# ========================================
# MMKV 使用 JNI 和反射，保护其核心绑定类
-keep class com.tencent.mmkv.** { *; }
-dontwarn com.tencent.mmkv.**

# ========================================
# 第三方库警告抑制（由各库自带 consumer rules 精确 keep）
# ========================================
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn org.tensorflow.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn kotlin.reflect.**
-dontwarn javax.annotation.**
-dontwarn javax.inject.**
-dontwarn sun.misc.**

# ========================================
# Gson 序列化模型保护
# ========================================
# 仅保护应用自身的 Gson 序列化/反序列化模型类，允许 R8 裁剪其余逻辑
-keep class com.hwb.aianswerer.api.** { *; }
-keep class com.hwb.aianswerer.config.** { *; }
-keep class com.hwb.aianswerer.mcp.** { *; }
-keep class com.hwb.aianswerer.models.** { *; }
-keep class com.hwb.aianswerer.providers.** { *; }
-keep enum com.hwb.aianswerer.overlay.StealthVerdict { *; }
-keep enum com.hwb.aianswerer.overlay.StealthProbeChannel { *; }
-keep class com.hwb.aianswerer.ui.theme.CustomThemeDefinition { *; }
-keep class com.hwb.aianswerer.ui.theme.SerializableThemeColors { *; }

-keep,allowobfuscation,allowshrinking class com.google.gson.reflect.TypeToken
-keep class * extends com.google.gson.reflect.TypeToken
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer

# ========================================
# Kotlin 协程与元数据
# ========================================
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-keep class kotlin.Metadata { *; }

# ========================================
# Android 平台组件
# ========================================
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver

-keep public class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# ========================================
# 项目入口与显式反射组件
# ========================================
-keep class com.hwb.aianswerer.MainActivity { *; }
-keep class com.hwb.aianswerer.FloatingWindowService { *; }
-keep class com.hwb.aianswerer.MyApplication { *; }
-keep class com.hwb.aianswerer.ScreenReaderService { *; }
-keep class com.hwb.aianswerer.ImageCropActivity { *; }
-keep class com.hwb.aianswerer.Constants { *; }
-keep class com.hwb.aianswerer.api.vision.VisionProviderFactory { *; }
-keep class com.hwb.aianswerer.api.vision.OpenAIVisionProvider { *; }

# ========================================
# Shizuku UserService 与 AIDL 保护
# ========================================
# Shizuku 远程进程通过反射构造 UserService，必须保留类名、无参构造和全部 AIDL 方法
-keep class com.hwb.aianswerer.capture.shizuku.ShizukuCaptureUserService {
    public <init>();
    public *;
}
-keep class com.hwb.aianswerer.capture.shizuku.IShizukuCaptureService { *; }
-keep class com.hwb.aianswerer.capture.shizuku.IShizukuCaptureService$Stub { *; }
-keep class com.hwb.aianswerer.capture.shizuku.IShizukuCaptureService$Stub$Proxy { *; }
-keep class com.hwb.aianswerer.capture.root.RootCaptureMain { public static void main(java.lang.String[]); *; }
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**

# ========================================
# LSPosed HiddenApiBypass 保护
# ========================================
-keep class org.lsposed.hiddenapibypass.** { *; }
-dontwarn org.lsposed.hiddenapibypass.**
