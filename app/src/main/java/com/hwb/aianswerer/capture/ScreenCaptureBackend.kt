package com.hwb.aianswerer.capture

import android.graphics.Bitmap

/**
 * 统一截屏后端抽象。
 *
 * 允许在系统 MediaProjection（默认）与 Shizuku 静默截屏之间无缝切换，
 * 上层 CaptureHandler、裁剪、录制与多图管线均只面向该接口编程。
 */
interface ScreenCaptureBackend {
    /** 当前截屏会话是否已就绪 */
    val isReady: Boolean

    /** 抓取一帧当前屏幕画面 */
    suspend fun captureScreen(): Bitmap

    /** 释放所有会话与底层资源 */
    fun releaseAll() {}
}

/**
 * 纯像素裁剪矩形（不依赖 android.graphics.Rect，便于纯 JVM 单元测试）。
 */
data class ScreenCropPixels(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val isValid: Boolean get() = right > left && bottom > top
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

/**
 * Shizuku 屏幕节点读取状态。
 */
enum class ScreenReadStatus {
    OK,
    EMPTY,
    UNAVAILABLE,
    ERROR
}

/**
 * Shizuku UiAutomation 读屏结果：包含提取文本与主体区图片检测信号。
 */
data class ShizukuScreenReadResult(
    val status: ScreenReadStatus,
    val text: String = "",
    val hasContentImage: Boolean = false,
    val imageReason: String = "",
    val nodeCount: Int = 0,
    val errorMessage: String = "",
    /** 固定裁剪时存在跨框/边界不明的文本节点；此结果不能作为完整题干直接发送。 */
    val textSelectionIncomplete: Boolean = false
)

/**
 * Shizuku 读屏接口，供 CaptureHandler 在 Shizuku 模式下优先读取屏幕文字并检测题图。
 */
interface ShizukuScreenReader {
    suspend fun readScreen(
        excludedPackage: String,
        cropRectPx: ScreenCropPixels? = null
    ): ShizukuScreenReadResult
}
