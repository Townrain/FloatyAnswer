package com.hwb.aianswerer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import com.hwb.aianswerer.capture.ScreenCaptureBackend
import com.hwb.aianswerer.capture.audio.PlaybackAudioBackend
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 截图管理器（完整适配 Android 10–15+）。
 *
 * MediaProjection 生命周期：
 * - 调用方通过 createScreenCaptureIntent() 获取权限 Intent，拿到结果后调用 initMediaProjection()。
 * - Android 14+ (API 34+) 中 MediaProjection 授权 Token 严格单次有效，消费后立即清除且绝不复用，
 *   投影失效（onStop）后明确提示用户重新授权，避免重复调用 getMediaProjection() 触发 SecurityException。
 *
 * VirtualDisplay 复用与横竖屏旋转重建：
 * - 常规截图复用 VirtualDisplay 与 ImageReader，避免频繁创建带来的开销和闪烁；
 * - 每次截图前实时读取当前屏幕宽高与密度（API 30+ 使用 WindowManager.maximumWindowMetrics），
 *   检测到横竖屏旋转或捕获内容尺寸变化时，优先就地 resize VirtualDisplay 并替换 ImageReader，
 *   彻底避免尺寸错配导致的负 rowPadding 崩溃；
 * - imageToBitmap 始终以 Image 自身宽高为准，且在超时/取消时及时注销监听并回收未交付 Bitmap。
 */
class ScreenCaptureManager(
    private val context: Context,
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val onReadinessChanged: (Boolean) -> Unit = {}
) : ScreenCaptureBackend {

    internal data class DisplaySpec(
        val width: Int,
        val height: Int,
        val densityDpi: Int
    )

    private val projectionLock = Any()

    /** Audio playback capture shares the projection and is stopped when it is revoked. */
    private var playbackAudioBackend: PlaybackAudioBackend? = null

    @Volatile
    private var mediaProjection: MediaProjection? = null

    private fun updateMediaProjection(next: MediaProjection?) {
        synchronized(projectionLock) {
            val previouslyReady = mediaProjection != null
            mediaProjection = next
            if (previouslyReady != (next != null)) onReadinessChanged(next != null)
        }
    }

    private fun clearMediaProjectionIfSame(expected: MediaProjection): Boolean =
        synchronized(projectionLock) {
            if (mediaProjection !== expected) return false
            mediaProjection = null
            onReadinessChanged(false)
            true
        }

    private fun takeMediaProjection(): MediaProjection? = synchronized(projectionLock) {
        val taken = mediaProjection
        mediaProjection = null
        if (taken != null) onReadinessChanged(false)
        taken
    }
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplayWidth: Int = 0
    private var virtualDisplayHeight: Int = 0
    private var virtualDisplayDensity: Int = 0

    private val projectionManager: MediaProjectionManager by lazy {
        context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }

    /**
     * 创建截图Intent，用于请求权限
     */
    fun createScreenCaptureIntent(): Intent {
        return projectionManager.createScreenCaptureIntent()
    }

    /**
     * Whether MediaProjection is currently active and ready to capture.
     * 无副作用检查：绝不在只读属性中消费单次权限 Token。
     */
    override val isReady: Boolean
        get() = mediaProjection != null

    /** Creates a playback backend while holding the projection lifecycle lock. */
    internal fun createPlaybackAudioBackend(): PlaybackAudioBackend? = synchronized(projectionLock) {
        val projection = mediaProjection ?: return@synchronized null
        playbackAudioBackend?.releaseAll()
        PlaybackAudioBackend(projection).also { playbackAudioBackend = it }
    }

    /** Releases the current playback backend, optionally only when it matches [backend]. */
    internal fun releasePlaybackAudioBackend(backend: PlaybackAudioBackend? = null) {
        val toRelease = synchronized(projectionLock) {
            val current = playbackAudioBackend ?: return
            if (backend != null && backend !== current) return
            playbackAudioBackend = null
            current
        }
        toRelease.releaseAll()
    }

    // Android 13- 可在投影被系统释放后尝试重建；Android 14+ 单次消费后立即清空
    private var savedResultCode: Int? = null
    private var savedData: Intent? = null
    private var tokenConsumed: Boolean = false
    private val captureMutex = Mutex()

    /**
     * 初始化MediaProjection（保存权限数据并立即创建）
     */
    fun initMediaProjection(resultCode: Int, data: Intent?) {
        // 先清理旧实例，再写入新权限数据，确保新旧状态不混淆
        release()
        savedResultCode = resultCode
        savedData = data
        tokenConsumed = false
        createMediaProjection()
    }

    /**
     * 创建MediaProjection实例
     */
    private fun createMediaProjection() {
        val isSingleUseTokenApi = sdkIntProvider() >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        if (isSingleUseTokenApi && tokenConsumed) {
            AppLog.w("CAP", "Android 14+ MediaProjection token 已消费，不能复用，需要重新授权")
            savedResultCode = null
            savedData = null
            updateMediaProjection(null)
            return
        }

        val resultCode = savedResultCode
        val data = savedData
        if (resultCode == null || data == null) {
            return
        }

        tokenConsumed = true
        if (isSingleUseTokenApi) {
            // Android 14+ 单次 Token 立即清除引用，杜绝再次调用 getMediaProjection() 触发 SecurityException
            savedResultCode = null
            savedData = null
        }

        try {
            val projection = projectionManager.getMediaProjection(resultCode, data)
            if (projection == null) {
                AppLog.e("CAP", "getMediaProjection 返回 null，权限可能已失效")
                updateMediaProjection(null)
                return
            }
            // 注册回调以管理资源（Android 14+ 强制要求先 registerCallback 再 createVirtualDisplay）
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    super.onStop()
                    // 旧投影的异步回调不得清除已经重新授权的新投影。
                    if (!clearMediaProjectionIfSame(projection)) return
                    releasePlaybackAudioBackend()
                    AppLog.w("CAP", "MediaProjection onStop fired")
                    cleanUpVirtualDisplay()
                }

                override fun onCapturedContentResize(width: Int, height: Int) {
                    super.onCapturedContentResize(width, height)
                    AppLog.d("CAP", "MediaProjection onCapturedContentResize: ${width}x$height")
                }
            }, Handler(Looper.getMainLooper()))
            updateMediaProjection(projection)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("CAP", "创建MediaProjection失败", e)
            updateMediaProjection(null)
        }
    }

    /**
     * 读取当前屏幕真实分辨率与密度（API 30+ 使用 WindowManager.maximumWindowMetrics）
     */
    internal fun resolveDisplaySpec(): DisplaySpec {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && sdkIntProvider() >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            val density = context.resources.configuration.densityDpi
                .takeIf { it > 0 } ?: context.resources.displayMetrics.densityDpi
            return DisplaySpec(
                width = bounds.width().coerceAtLeast(1),
                height = bounds.height().coerceAtLeast(1),
                densityDpi = density.coerceAtLeast(1)
            )
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return DisplaySpec(
            width = metrics.widthPixels.coerceAtLeast(1),
            height = metrics.heightPixels.coerceAtLeast(1),
            densityDpi = metrics.densityDpi.coerceAtLeast(1)
        )
    }

    /**
     * 确保 VirtualDisplay 与 ImageReader 与目标屏幕尺寸一致：
     * - 尚未创建时直接创建；
     * - 旋转/尺寸变化时优先就地 resize VirtualDisplay 并替换 ImageReader，
     *   避免在 Android 14/15 上重复 createVirtualDisplay 或遗留旧尺寸缓冲区。
     */
    private fun ensureVirtualDisplayForSpec(spec: DisplaySpec) {
        val projection = mediaProjection
            ?: throw Exception("截图权限已失效，请在主页重新授权截图权限")

        val existingVd = virtualDisplay
        val existingReader = imageReader

        if (existingVd != null && existingReader != null) {
            if (virtualDisplayWidth == spec.width &&
                virtualDisplayHeight == spec.height &&
                virtualDisplayDensity == spec.densityDpi
            ) {
                return
            }

            AppLog.i(
                "CAP",
                "Display changed: ${virtualDisplayWidth}x${virtualDisplayHeight}@$virtualDisplayDensity " +
                    "-> ${spec.width}x${spec.height}@${spec.densityDpi}, resizing VirtualDisplay"
            )
            val newReader = ImageReader.newInstance(spec.width, spec.height, PixelFormat.RGBA_8888, 2)
            try {
                existingReader.setOnImageAvailableListener(null, null)
                existingVd.resize(spec.width, spec.height, spec.densityDpi)
                existingVd.surface = newReader.surface
                existingReader.close()
                imageReader = newReader
                virtualDisplayWidth = spec.width
                virtualDisplayHeight = spec.height
                virtualDisplayDensity = spec.densityDpi
                return
            } catch (e: RuntimeException) {
                AppLog.w("CAP", "VirtualDisplay resize failed, rebuilding: ${e.message}")
                newReader.close()
                cleanUpVirtualDisplay()
            }
        }

        val reader = ImageReader.newInstance(spec.width, spec.height, PixelFormat.RGBA_8888, 2)
        AppLog.d("CAP", "creating VirtualDisplay (${spec.width}x${spec.height}@${spec.densityDpi})...")
        try {
            val vd = projection.createVirtualDisplay(
                "ScreenCapture",
                spec.width,
                spec.height,
                spec.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )
            if (vd == null) {
                reader.close()
                throw Exception("VirtualDisplay创建失败，MediaProjection可能已失效")
            }
            imageReader = reader
            virtualDisplay = vd
            virtualDisplayWidth = spec.width
            virtualDisplayHeight = spec.height
            virtualDisplayDensity = spec.densityDpi
        } catch (e: RuntimeException) {
            reader.close()
            if (clearMediaProjectionIfSame(projection)) {
                cleanUpVirtualDisplay()
            }
            projection.stop()
            throw Exception("截图权限已失效，请在主页重新授权截图权限", e)
        }
    }

    /**
     * 执行截图
     */
    override suspend fun captureScreen(): Bitmap {
        val _start = System.currentTimeMillis()
        AppLog.enter("CAP", "captureScreen")
        return captureMutex.withLock {
            AppLog.d("CAP", "captureScreen entered, mp=${mediaProjection != null} vd=${virtualDisplay != null}")
            withTimeout(10_000L) {
                suspendCancellableCoroutine { continuation ->
                    try {
                        // 检查 MediaProjection 是否可用
                        if (mediaProjection == null) {
                            if (sdkIntProvider() < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                AppLog.d("CAP", "mediaProjection null on API <34, trying recreate...")
                                createMediaProjection()
                            }
                            if (mediaProjection == null) {
                                val msg = if (tokenConsumed) {
                                    "截图权限已失效，请在主页重新授权截图权限"
                                } else {
                                    "MediaProjection未初始化，请先授权截图权限"
                                }
                                if (continuation.isActive) {
                                    continuation.resumeWithException(Exception(msg))
                                }
                                return@suspendCancellableCoroutine
                            }
                        }

                        val spec = resolveDisplaySpec()
                        ensureVirtualDisplayForSpec(spec)

                        val activeReader = imageReader
                        if (activeReader == null) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(Exception("ImageReader初始化失败"))
                            }
                            return@suspendCancellableCoroutine
                        }

                        // 清除 ImageReader 缓冲区中的旧帧，避免 acquireLatestImage 返回过时画面
                        while (true) {
                            val old = activeReader.acquireLatestImage() ?: break
                            old.close()
                        }

                        // 移除旧的 listener，避免泄漏
                        activeReader.setOnImageAvailableListener(null, null)

                        // 超时或协程取消时立即注销监听，防止延迟回调分配并泄漏 ~10MB Bitmap
                        continuation.invokeOnCancellation {
                            activeReader.setOnImageAvailableListener(null, null)
                        }

                        activeReader.setOnImageAvailableListener({ reader ->
                            AppLog.d("CAP", "listener fired")
                            if (!continuation.isActive) {
                                reader.setOnImageAvailableListener(null, null)
                                try {
                                    reader.acquireLatestImage()?.close()
                                } catch (_: Exception) {}
                                return@setOnImageAvailableListener
                            }
                            try {
                                val image: Image? = reader.acquireLatestImage() ?: reader.acquireLatestImage()
                                if (image != null) {
                                    val bitmap = try {
                                        imageToBitmap(image)
                                    } finally {
                                        image.close()
                                    }
                                    reader.setOnImageAvailableListener(null, null)
                                    if (continuation.isActive) {
                                        continuation.resume(bitmap)
                                    } else {
                                        bitmap.recycle()
                                    }
                                } else {
                                    reader.setOnImageAvailableListener(null, null)
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(Exception("截图失败：无法获取图像"))
                                    }
                                }
                            } catch (e: CancellationException) {
                                reader.setOnImageAvailableListener(null, null)
                                throw e
                            } catch (e: Exception) {
                                reader.setOnImageAvailableListener(null, null)
                                if (continuation.isActive) {
                                    continuation.resumeWithException(e)
                                }
                            }
                        }, null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(e)
                        }
                    }
                }
            }
        }.also {
            AppLog.leave("CAP", "captureScreen", _start)
        }
    }

    /**
     * Image → Bitmap 转换。
     * 始终以 Image 自身实际宽高为准，并防止异常设备的负 rowPadding 导致崩溃。
     */
    internal fun imageToBitmap(image: Image): Bitmap {
        val imgWidth = image.width
        val imgHeight = image.height
        val planes = image.planes
        val buffer = planes[0].buffer
        val pixelStride = planes[0].pixelStride.coerceAtLeast(1)
        val rowStride = planes[0].rowStride
        val rowPadding = (rowStride - pixelStride * imgWidth).coerceAtLeast(0)

        val bitmapWidth = imgWidth + rowPadding / pixelStride
        val bitmap = Bitmap.createBitmap(bitmapWidth, imgHeight, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(buffer)

        return if (rowPadding == 0 || bitmapWidth == imgWidth) {
            bitmap
        } else {
            val croppedBitmap = Bitmap.createBitmap(bitmap, 0, 0, imgWidth, imgHeight)
            bitmap.recycle()
            croppedBitmap
        }
    }

    /**
     * 清理VirtualDisplay和ImageReader（保留MediaProjection）
     */
    private fun cleanUpVirtualDisplay() {
        imageReader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        imageReader?.close()
        virtualDisplay = null
        imageReader = null
        virtualDisplayWidth = 0
        virtualDisplayHeight = 0
        virtualDisplayDensity = 0
    }

    /**
     * 释放所有资源（保留旧版 API <34 权限数据）
     */
    suspend fun releaseSafely() {
        captureMutex.withLock {
            release()
        }
    }

    /**
     * 释放所有资源（无锁版本，仅在确保没有并发截图时调用）
     */
    fun release() {
        releasePlaybackAudioBackend()
        cleanUpVirtualDisplay()
        takeMediaProjection()?.stop()
    }

    /**
     * 完全清理（包括权限数据与 Token 状态）
     */
    override fun releaseAll() {
        release()
        savedResultCode = null
        savedData = null
        tokenConsumed = false
    }
}
