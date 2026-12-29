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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 裁剪校验、三种模式（普通 / 录制 / 多图采集）的裁剪分发及 [ImageCropActivity] 调度器。
 */
internal class CaptureCropCoordinator(
    private val context: Context,
    private val serviceScope: CoroutineScope,
    private val callbacks: CaptureHandlerCallbacks,
    private val onProcessBitmap: suspend (bitmap: Bitmap, forceUseVlm: Boolean?) -> Unit
) {

    /** 普通模式：按裁剪模式分发整图、复用固定选区或拉起裁剪页。 */
    suspend fun dispatchForNormal(bitmap: Bitmap, forceUseVlm: Boolean? = null) {
        try {
            when (callbacks.getCropMode()) {
                AppConfig.CROP_MODE_FULL -> onProcessBitmap(bitmap, forceUseVlm)
                // 逐题裁剪必须每次重新框选，不能复用首次选区。
                AppConfig.CROP_MODE_EACH -> launchCropActivity(bitmap, null)
                AppConfig.CROP_MODE_ONCE -> {
                    val rect = validSavedCrop(callbacks.getSavedCropRect(), bitmap)
                    if (rect != null) {
                        val cropped = cropSafely(bitmap, rect) ?: return
                        try {
                            onProcessBitmap(cropped, forceUseVlm)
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
                    onProcessBitmap(bitmap, forceUseVlm)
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
                    bitmap.recycle()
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
    fun handleCroppedImage(imagePath: String, cropRect: CropRect) {
        callbacks.getCurrentFetchJob()?.cancel()
        val job = serviceScope.launch {
            try {
                val bitmap = ImageCropUtil.loadBitmapFromFile(imagePath)
                try {
                    val croppedBitmap = ImageCropUtil.cropBitmap(bitmap, cropRect)
                    onProcessBitmap(croppedBitmap, null)
                } finally {
                    bitmap.recycle()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                callbacks.showError("裁剪失败: ${e.message ?: ""}")
            } finally {
                ImageCropUtil.deleteTempFile(imagePath)
            }
        }
        callbacks.setCurrentFetchJob(job)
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
        try {
            val imagePath = ImageCropUtil.saveBitmapToTempFile(bitmap, context.cacheDir)
            bitmap.recycle()
            val intent = Intent(context, ImageCropActivity::class.java).apply {
                putExtra(ImageCropActivity.EXTRA_IMAGE_PATH, imagePath)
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
            throw e
        } catch (e: Exception) {
            if (!bitmap.isRecycled) bitmap.recycle()
            callbacks.showError("启动裁剪失败: ${e.message ?: ""}")
        }
    }
}
