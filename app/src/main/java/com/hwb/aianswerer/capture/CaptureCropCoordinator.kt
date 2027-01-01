package com.hwb.aianswerer.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import com.hwb.aianswerer.CaptureHandlerCallbacks
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.ImageCropActivity
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.CropRect
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.ImageCropUtil
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * 裁剪校验、三种模式（普通 / 录制 / 多图采集）的裁剪分发及 [ImageCropActivity] 调度器。
 */
internal class CaptureCropCoordinator(
    private val context: Context,
    private val callbacks: CaptureHandlerCallbacks,
    private val onProcessBitmap: suspend (request: CaptureRequest, bitmap: Bitmap, forceUseVlm: Boolean?) -> Unit
) {
    // 主线程管理。截图协程结束后，待确认的原图仍由本次服务会话持有。
    private var pendingImagePath: String? = null

    fun hasPendingCrop(): Boolean {
        val path = pendingImagePath ?: return false
        if (File(path).isFile) return true
        // 裁剪页取消、返回或解码失败时会自行删图。
        pendingImagePath = null
        return false
    }

    /** 只允许当前页面交付一次。交付后由对应的识别任务负责清理。 */
    fun takePendingCrop(path: String): Boolean {
        if (path != pendingImagePath || !hasPendingCrop()) return false
        pendingImagePath = null
        return true
    }

    fun cancelPendingCrop() {
        val path = pendingImagePath ?: return
        pendingImagePath = null
        ImageCropUtil.deleteTempFile(path)
        notifyCropActivity(ImageCropActivity.ACTION_DISMISS_CROP, path)
    }

    fun resumePendingCrop(): Boolean {
        if (!hasPendingCrop()) return false
        notifyCropActivity(ImageCropActivity.ACTION_RESUME_CROP, checkNotNull(pendingImagePath))
        return true
    }

    private fun notifyCropActivity(action: String, path: String) {
        try {
            context.sendBroadcast(Intent(action).apply {
                setPackage(context.packageName)
                putExtra(ImageCropActivity.EXTRA_IMAGE_PATH, path)
            })
        } catch (e: SecurityException) {
            AppLog.w("CaptureHandler", "Unable to notify crop activity", e)
        }
    }

    /** 普通模式：按裁剪模式分发整图、复用固定选区或拉起裁剪页。 */
    suspend fun dispatchForNormal(request: CaptureRequest, bitmap: Bitmap, forceUseVlm: Boolean? = null) {
        try {
            when (callbacks.getCropMode()) {
                AppConfig.CROP_MODE_FULL -> onProcessBitmap(request, bitmap, forceUseVlm)
                // 逐题裁剪必须每次重新框选，不能复用首次选区。
                AppConfig.CROP_MODE_EACH -> launchCropActivity(bitmap, null)
                AppConfig.CROP_MODE_ONCE -> {
                    val rect = validSavedCrop(callbacks.getSavedCropRect(), bitmap)
                    if (rect != null) {
                        val cropped = cropSafely(bitmap, rect) ?: return
                        try {
                            onProcessBitmap(request, cropped, forceUseVlm)
                        } finally {
                            if (!cropped.isRecycled) cropped.recycle()
                        }
                    } else {
                        if (callbacks.getSavedCropRect() != null) callbacks.setSavedCropRect(null)
                        launchCropActivity(bitmap, null)
                    }
                }
                else -> {
                    AppLog.d("CaptureHandler", "unknown cropMode, fallback to full")
                    onProcessBitmap(request, bitmap, forceUseVlm)
                }
            }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /** 录制模式裁剪分发。 */
    fun dispatchForRecording(bitmap: Bitmap) {
        dispatchForBatchTarget(
            bitmap = bitmap,
            pageTicket = 0L,
            onReadyBitmap = { callbacks.onRecordingBitmap(it) }
        )
    }

    /** 多图采集模式裁剪分发（携带 click-time 预占的 [pageTicket]）。 */
    fun dispatchForImageCollecting(bitmap: Bitmap, pageTicket: Long = 0L) {
        dispatchForBatchTarget(
            bitmap = bitmap,
            pageTicket = pageTicket,
            onReadyBitmap = { callbacks.onImageBitmap(it, pageTicket) }
        )
    }

    private fun dispatchForBatchTarget(
        bitmap: Bitmap,
        pageTicket: Long,
        onReadyBitmap: (Bitmap) -> Unit
    ) {
        when (callbacks.getCropMode()) {
            AppConfig.CROP_MODE_FULL -> onReadyBitmap(bitmap)
            AppConfig.CROP_MODE_EACH -> launchCropActivity(bitmap, null, pageTicket)
            AppConfig.CROP_MODE_ONCE -> {
                val rect = validSavedCrop(callbacks.getSavedCropRect(), bitmap)
                if (rect != null) {
                    val cropped = cropSafely(bitmap, rect)
                    if (cropped == null) {
                        if (!bitmap.isRecycled) bitmap.recycle()
                        return
                    }
                    if (bitmap !== cropped) bitmap.recycle()
                    onReadyBitmap(cropped)
                } else {
                    if (callbacks.getSavedCropRect() != null) callbacks.setSavedCropRect(null)
                    launchCropActivity(bitmap, null, pageTicket)
                }
            }
            else -> onReadyBitmap(bitmap)
        }
    }

    /** [ImageCropActivity] 返回后的普通模式裁剪处理。 */
    suspend fun handleCroppedImage(request: CaptureRequest, imagePath: String, cropRect: CropRect) {
        try {
            val cropped = ImageCropUtil.loadCroppedBitmap(imagePath, cropRect)
            try {
                onProcessBitmap(request, cropped, null)
            } finally {
                if (!cropped.isRecycled) cropped.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            request.ensureCurrent()
            callbacks.showError("裁剪失败: ${e.message ?: ""}")
        }
    }

    private fun validSavedCrop(rect: CropRect?, bitmap: Bitmap): CropRect? =
        rect?.takeIf { it.isValid(bitmap.width, bitmap.height) }

    private fun cropSafely(bitmap: Bitmap, rect: CropRect): Bitmap? = try {
        ImageCropUtil.cropBitmap(bitmap, rect)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        callbacks.showError("裁剪失败: ${e.message ?: ""}")
        null
    }

    private fun launchCropActivity(bitmap: Bitmap, previousCropRect: CropRect?, pageTicket: Long = 0L) {
        if (hasPendingCrop()) {
            bitmap.recycle()
            return
        }
        try {
            val imagePath = ImageCropUtil.saveBitmapToTempFile(bitmap, context.cacheDir)
            pendingImagePath = imagePath
            val intent = Intent(context, ImageCropActivity::class.java).apply {
                putExtra(ImageCropActivity.EXTRA_IMAGE_PATH, imagePath)
                putExtra(FloatingWindowService.EXTRA_CAPTURE_SESSION, callbacks.captureSessionId())
                previousCropRect?.let {
                    putExtra(ImageCropActivity.EXTRA_PREVIOUS_TOP_LEFT_X, it.topLeft.x)
                    putExtra(ImageCropActivity.EXTRA_PREVIOUS_TOP_LEFT_Y, it.topLeft.y)
                    putExtra(ImageCropActivity.EXTRA_PREVIOUS_BOTTOM_RIGHT_X, it.bottomRight.x)
                    putExtra(ImageCropActivity.EXTRA_PREVIOUS_BOTTOM_RIGHT_Y, it.bottomRight.y)
                }
                if (pageTicket != 0L) {
                    putExtra(FloatingWindowService.EXTRA_PAGE_TICKET, pageTicket)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            callbacks.setHasContent(false)
            callbacks.updateWindowHeight()
            context.startActivity(intent)
        } catch (e: CancellationException) {
            cancelPendingCrop()
            throw e
        } catch (e: Exception) {
            cancelPendingCrop()
            callbacks.showError("启动裁剪失败: ${e.message ?: ""}")
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }
}
