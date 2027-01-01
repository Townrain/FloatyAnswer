package com.hwb.aianswerer.overlay

import android.graphics.Bitmap
import android.os.Build
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * 悬浮窗隐身防截屏实测结论。
 */
enum class StealthVerdict {
    /** setSkipScreenshot 真生效：截屏/录屏直接省略悬浮层，不留黑块。 */
    OMITTED_NO_BLACK_BOX,

    /** setSkipScreenshot 被系统静默忽略：回退由 FLAG_SECURE 遮黑保护。 */
    MASKED_BLACK_BOX,

    /** 悬浮层直接出现在截图中：未拦截，存在暴露风险。 */
    EXPOSED_VISIBLE,

    /** setSkipScreenshot 反射/接口调用失败：由 FLAG_SECURE 兜底保护。 */
    API_UNSUPPORTED,

    /** 参考画面无效、超时或中断：未得出有效结论。 */
    INCONCLUSIVE
}

/**
 * 实测所使用的抓帧通道。
 */
enum class StealthProbeChannel(val displayLabel: String) {
    MEDIA_PROJECTION("MediaProjection"),
    SHIZUKU("Shizuku"),
    ROOT("Root")
}

/**
 * 持久化到 MMKV 的防截屏实测缓存。
 * 随系统版本（[sdkInt] / [osFingerprint]）变更自动失效。
 */
data class StealthSelfTestCache(
    val verdict: StealthVerdict,
    val channel: StealthProbeChannel,
    val osFingerprint: String,
    val sdkInt: Int,
    val testedAtMs: Long,
    val detailReason: String? = null
) {
    fun isValidFor(
        currentOsFingerprint: String,
        currentSdkInt: Int
    ): Boolean = sdkInt == currentSdkInt && osFingerprint == currentOsFingerprint

    fun toJson(): String {
        val obj = JsonObject().apply {
            addProperty(KEY_VERDICT, verdict.name)
            addProperty(KEY_CHANNEL, channel.name)
            addProperty(KEY_OS_FINGERPRINT, osFingerprint)
            addProperty(KEY_SDK_INT, sdkInt)
            addProperty(KEY_TESTED_AT_MS, testedAtMs)
            if (!detailReason.isNullOrBlank()) {
                addProperty(KEY_DETAIL_REASON, detailReason)
            }
        }
        return obj.toString()
    }

    companion object {
        private const val KEY_VERDICT = "verdict"
        private const val KEY_CHANNEL = "channel"
        private const val KEY_OS_FINGERPRINT = "osFingerprint"
        private const val KEY_SDK_INT = "sdkInt"
        private const val KEY_TESTED_AT_MS = "testedAtMs"
        private const val KEY_DETAIL_REASON = "detailReason"

        fun fromJson(raw: String?): StealthSelfTestCache? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JsonParser.parseString(raw).asJsonObject
                val verdictName = obj.get(KEY_VERDICT)?.takeIf { !it.isJsonNull }?.asString ?: return null
                val channelName = obj.get(KEY_CHANNEL)?.takeIf { !it.isJsonNull }?.asString ?: return null
                val verdict = StealthVerdict.entries.firstOrNull { it.name == verdictName } ?: return null
                val channel = StealthProbeChannel.entries.firstOrNull { it.name == channelName } ?: return null
                val osFingerprint = obj.get(KEY_OS_FINGERPRINT)?.takeIf { !it.isJsonNull }?.asString ?: ""
                val sdkInt = obj.get(KEY_SDK_INT)?.takeIf { !it.isJsonNull }?.asInt ?: 0
                val testedAtMs = obj.get(KEY_TESTED_AT_MS)?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                val detailReason = obj.get(KEY_DETAIL_REASON)?.takeIf { !it.isJsonNull }?.asString
                    ?.takeIf { it.isNotBlank() }
                StealthSelfTestCache(
                    verdict = verdict,
                    channel = channel,
                    osFingerprint = osFingerprint,
                    sdkInt = sdkInt,
                    testedAtMs = testedAtMs,
                    detailReason = detailReason
                )
            }.getOrNull()
        }
    }
}

/**
 * 纯 JVM 可测的像素读取抽象，避免像素分类器直接绑定 Android Bitmap/Color。
 */
interface PixelSource {
    val width: Int
    val height: Int
    fun pixelAt(x: Int, y: Int): Int
}

/**
 * 带一次性安全回收句柄的采集帧包装。
 */
class CapturedStealthFrame(
    val source: PixelSource,
    private val onRecycle: () -> Unit = {}
) {
    private val recycled = AtomicBoolean(false)

    val isRecycled: Boolean
        get() = recycled.get()

    fun recycle() {
        if (recycled.compareAndSet(false, true)) {
            runCatching { onRecycle() }
        }
    }

    companion object {
        fun fromBitmap(bitmap: Bitmap): CapturedStealthFrame {
            val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                bitmap.config == Bitmap.Config.HARDWARE
            ) {
                val copied = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                bitmap.recycle()
                copied ?: throw IllegalStateException("Failed to copy hardware bitmap")
            } else {
                bitmap
            }
            val source = object : PixelSource {
                override val width: Int = readable.width
                override val height: Int = readable.height
                override fun pixelAt(x: Int, y: Int): Int = readable.getPixel(x, y)
            }
            return CapturedStealthFrame(source) {
                if (!readable.isRecycled) readable.recycle()
            }
        }
    }
}

/**
 * 屏幕采样点与显示尺寸元数据（均使用真实屏幕像素坐标，避免分屏/小窗硬编码居中偏移）。
 */
data class StealthSamplePoints(
    val referenceX: Int,
    val referenceY: Int,
    val centerX: Int,
    val centerY: Int,
    val displayWidth: Int,
    val displayHeight: Int,
    val gridStepPx: Int = 4
)

/**
 * 纯函数三色像素分类器（纯 JVM 可单测）：
 * - 使用相对通道差值容忍护眼模式/色域转换带来的轻微偏色；
 * - 对参考点与标记中心分别做 3×3 网格多数投票，抗抗锯齿与压缩噪点；
 * - 越界坐标或非法尺寸一律安全返回 [StealthVerdict.INCONCLUSIVE]。
 */
object StealthFrameClassifier {

    enum class SampleColor { BLUE, BLACK, RED, OTHER }

    internal fun classifyPixel(argb: Int): SampleColor {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return when {
            r < 50 && g < 50 && b < 50 -> SampleColor.BLACK
            b > 150 && (b - r) > 80 && (b - g) > 80 -> SampleColor.BLUE
            r > 150 && (r - b) > 80 && (r - g) > 80 -> SampleColor.RED
            else -> SampleColor.OTHER
        }
    }

    internal fun dominantColor(pixels: IntArray): SampleColor {
        if (pixels.isEmpty()) return SampleColor.OTHER
        var blueCount = 0
        var blackCount = 0
        var redCount = 0
        for (px in pixels) {
            when (classifyPixel(px)) {
                SampleColor.BLUE -> blueCount++
                SampleColor.BLACK -> blackCount++
                SampleColor.RED -> redCount++
                SampleColor.OTHER -> Unit
            }
        }
        val majority = (pixels.size / 2) + 1
        return when {
            blueCount >= majority -> SampleColor.BLUE
            blackCount >= majority -> SampleColor.BLACK
            redCount >= majority -> SampleColor.RED
            else -> SampleColor.OTHER
        }
    }

    fun classifySamples(referencePixels: IntArray, centerPixels: IntArray): StealthVerdict {
        if (dominantColor(referencePixels) != SampleColor.BLUE) {
            return StealthVerdict.INCONCLUSIVE
        }
        return when (dominantColor(centerPixels)) {
            SampleColor.BLUE -> StealthVerdict.OMITTED_NO_BLACK_BOX
            SampleColor.BLACK -> StealthVerdict.MASKED_BLACK_BOX
            SampleColor.RED -> StealthVerdict.EXPOSED_VISIBLE
            SampleColor.OTHER -> StealthVerdict.INCONCLUSIVE
        }
    }

    fun classify(source: PixelSource, samplePoints: StealthSamplePoints): StealthVerdict {
        if (source.width <= 0 || source.height <= 0 ||
            samplePoints.displayWidth <= 0 || samplePoints.displayHeight <= 0
        ) {
            return StealthVerdict.INCONCLUSIVE
        }
        if (samplePoints.referenceX !in 0 until samplePoints.displayWidth ||
            samplePoints.referenceY !in 0 until samplePoints.displayHeight ||
            samplePoints.centerX !in 0 until samplePoints.displayWidth ||
            samplePoints.centerY !in 0 until samplePoints.displayHeight
        ) {
            return StealthVerdict.INCONCLUSIVE
        }

        val scaleX = source.width.toDouble() / samplePoints.displayWidth.toDouble()
        val scaleY = source.height.toDouble() / samplePoints.displayHeight.toDouble()
        val refBx = (samplePoints.referenceX * scaleX).roundToInt()
        val refBy = (samplePoints.referenceY * scaleY).roundToInt()
        val centerBx = (samplePoints.centerX * scaleX).roundToInt()
        val centerBy = (samplePoints.centerY * scaleY).roundToInt()
        if (refBx !in 0 until source.width || refBy !in 0 until source.height ||
            centerBx !in 0 until source.width || centerBy !in 0 until source.height
        ) {
            return StealthVerdict.INCONCLUSIVE
        }

        val step = (samplePoints.gridStepPx.coerceAtLeast(1) * minOf(scaleX, scaleY))
            .roundToInt()
            .coerceAtLeast(1)
        val refGrid = sampleGrid3x3(source, refBx, refBy, step)
        val centerGrid = sampleGrid3x3(source, centerBx, centerBy, step)
        return classifySamples(refGrid, centerGrid)
    }

    internal fun sampleGrid3x3(
        source: PixelSource,
        cx: Int,
        cy: Int,
        step: Int
    ): IntArray {
        val safeStep = step.coerceAtLeast(1)
        val pixels = IntArray(9)
        var count = 0
        for (dy in -1..1) {
            val y = cy + dy * safeStep
            if (y !in 0 until source.height) continue
            for (dx in -1..1) {
                val x = cx + dx * safeStep
                if (x !in 0 until source.width) continue
                pixels[count++] = source.pixelAt(x, y)
            }
        }
        return if (count == pixels.size) pixels else pixels.copyOf(count)
    }
}

/**
 * 单帧抓图抽象，由 MediaProjection / Shizuku / Root 临时通道实现。
 */
interface StealthFrameCapturer {
    val channel: StealthProbeChannel
    suspend fun captureFrame(): CapturedStealthFrame?
    fun release()
}

/**
 * 临时红色标记悬浮窗句柄抽象（便于纯 JVM 单测验证资源清理与时序）。
 */
interface StealthMarkerHandle {
    /** 挂载并等待首次绘制完成，随后返回实际屏幕采样坐标；失败返回 null。 */
    suspend fun attachAndMeasure(): StealthSamplePoints?

    /** 同步尝试应用 setSkipScreenshot(true)，成功返回 null，失败返回原因。 */
    fun applySkipScreenshot(): String?

    /** 从 WindowManager 移除测试标记浮窗（幂等，必须可安全重复调用）。 */
    fun detach()
}

data class StealthProbeConfig(
    val maxApplyAttempts: Int = AntiScreenshotHelper.MAX_APPLY_ATTEMPTS,
    val applyRetryDelayMs: Long = 50L,
    val postApplySettleDelayMs: Long = 150L,
    val maxCaptureAttempts: Int = 3,
    val captureRetryDelayMs: Long = 80L,
    val totalTimeoutMs: Long = 3_000L
)

data class StealthProbeResult(
    val verdict: StealthVerdict,
    val channel: StealthProbeChannel,
    val detailReason: String? = null
)

/**
 * 防截屏实测协调器：
 * 负责挂载标记浮窗、执行反射预检与重试、等待合成后抓帧分类，
 * 并在 `finally` 中严格保证标记移除、Bitmap 回收与临时采集通道释放。
 */
object StealthProtectionSelfTest {
    private const val TAG = "StealthSelfTest"

    suspend fun runPixelProbe(
        marker: StealthMarkerHandle,
        capturer: StealthFrameCapturer,
        config: StealthProbeConfig = StealthProbeConfig(),
        delayFn: suspend (Long) -> Unit = { delay(it) }
    ): StealthProbeResult {
        return try {
            withTimeout(config.totalTimeoutMs) {
                val samplePoints = marker.attachAndMeasure()
                    ?: return@withTimeout StealthProbeResult(
                        verdict = StealthVerdict.INCONCLUSIVE,
                        channel = capturer.channel,
                        detailReason = "测试浮窗未就绪"
                    )

                // 1. 反射预检并提交 setSkipScreenshot 事务（最多重试 maxApplyAttempts 次）
                var applyFailure: String? = "SurfaceControl unavailable"
                val attempts = config.maxApplyAttempts.coerceAtLeast(1)
                for (attempt in 1..attempts) {
                    applyFailure = marker.applySkipScreenshot()
                    if (applyFailure == null) break
                    if (attempt < attempts && config.applyRetryDelayMs > 0L) {
                        delayFn(config.applyRetryDelayMs)
                    }
                }

                // 2. 等待 SurfaceFlinger 完成合成（覆盖 view.post + 2~3 帧 VSync）
                if (config.postApplySettleDelayMs > 0L) {
                    delayFn(config.postApplySettleDelayMs)
                }

                // 3. 若接口预检失败，仍尝试抓 1 帧验证 FLAG_SECURE 未失效（若直接暴露则优先报红）
                if (applyFailure != null) {
                    val verificationVerdict = tryCaptureAndClassify(capturer, samplePoints).first
                    if (verificationVerdict == StealthVerdict.EXPOSED_VISIBLE) {
                        return@withTimeout StealthProbeResult(
                            verdict = StealthVerdict.EXPOSED_VISIBLE,
                            channel = capturer.channel,
                            detailReason = applyFailure
                        )
                    }
                    return@withTimeout StealthProbeResult(
                        verdict = StealthVerdict.API_UNSUPPORTED,
                        channel = capturer.channel,
                        detailReason = applyFailure
                    )
                }

                // 4. 抓帧与三色像素判定（最多采样 maxCaptureAttempts 次）
                var lastError: String? = null
                val captureAttempts = config.maxCaptureAttempts.coerceAtLeast(1)
                for (attempt in 1..captureAttempts) {
                    val (verdict, error) = tryCaptureAndClassify(capturer, samplePoints)
                    if (verdict != StealthVerdict.INCONCLUSIVE) {
                        return@withTimeout StealthProbeResult(
                            verdict = verdict,
                            channel = capturer.channel
                        )
                    }
                    if (!error.isNullOrBlank()) {
                        lastError = error
                    }
                    if (attempt < captureAttempts && config.captureRetryDelayMs > 0L) {
                        delayFn(config.captureRetryDelayMs)
                    }
                }

                StealthProbeResult(
                    verdict = StealthVerdict.INCONCLUSIVE,
                    channel = capturer.channel,
                    detailReason = lastError
                )
            }
        } catch (_: TimeoutCancellationException) {
            StealthProbeResult(
                verdict = StealthVerdict.INCONCLUSIVE,
                channel = capturer.channel,
                detailReason = "实测超时"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Stealth self-test failed: ${e.message}")
            StealthProbeResult(
                verdict = StealthVerdict.INCONCLUSIVE,
                channel = capturer.channel,
                detailReason = e.message?.take(120)
            )
        } finally {
            runCatching { marker.detach() }
            runCatching { capturer.release() }
        }
    }

    private suspend fun tryCaptureAndClassify(
        capturer: StealthFrameCapturer,
        samplePoints: StealthSamplePoints
    ): Pair<StealthVerdict, String?> {
        var frame: CapturedStealthFrame? = null
        return try {
            frame = capturer.captureFrame()
            if (frame == null) {
                StealthVerdict.INCONCLUSIVE to "未获取到截屏画面"
            } else {
                StealthFrameClassifier.classify(frame.source, samplePoints) to null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            StealthVerdict.INCONCLUSIVE to (e.message?.take(120) ?: e.javaClass.simpleName)
        } finally {
            frame?.recycle()
        }
    }
}
