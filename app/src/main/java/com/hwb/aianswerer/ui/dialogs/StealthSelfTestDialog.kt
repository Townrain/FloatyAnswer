package com.hwb.aianswerer.ui.dialogs

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.R
import com.hwb.aianswerer.StealthProbeService
import com.hwb.aianswerer.capture.root.RootCaptureBackend
import com.hwb.aianswerer.capture.shizuku.ShizukuCaptureBackend
import com.hwb.aianswerer.overlay.AntiScreenshotHelper
import com.hwb.aianswerer.overlay.CapturedStealthFrame
import com.hwb.aianswerer.overlay.StealthFrameCapturer
import com.hwb.aianswerer.overlay.StealthMarkerHandle
import com.hwb.aianswerer.overlay.StealthProbeChannel
import com.hwb.aianswerer.overlay.StealthProbeResult
import com.hwb.aianswerer.overlay.StealthProtectionSelfTest
import com.hwb.aianswerer.overlay.StealthSamplePoints
import com.hwb.aianswerer.overlay.StealthVerdict
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.solidCardSurface
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.abs

internal data class StealthSelfTestRequest(
    val channel: StealthProbeChannel,
    val mediaProjectionResultCode: Int? = null,
    val mediaProjectionData: Intent? = null,
    val useActiveServiceProjection: Boolean = false
)

/**
 * 极简防截屏实测弹窗（约 200–400ms 自动关闭）：
 * - 弹窗本身明确关闭 FLAG_SECURE（[SecureFlagPolicy.SecureOff]），避免触发全黑帧误判；
 * - 中央提供纯蓝参考区（220dp × 140dp），在其几何中心用独立 `WindowManager.addView`
 *   挂载 56dp × 56dp 纯红受保护标记浮窗（不碰 `FloatingWindowManager` 的 A~E 槽位）；
 * - 采样坐标全部读取 `View.getLocationOnScreen`，兼容分屏、小窗、刘海屏与缩放抓帧。
 */
@Composable
internal fun StealthSelfTestDialog(
    t: Th,
    request: StealthSelfTestRequest,
    onCompleted: (StealthProbeResult) -> Unit
) {
    val context = LocalContext.current
    val currentOnCompleted by rememberUpdatedState(onCompleted)
    var blueTargetView by remember(request) { mutableStateOf<View?>(null) }
    val delivered = remember(request) { AtomicBoolean(false) }

    LaunchedEffect(request, blueTargetView) {
        val blueView = blueTargetView ?: return@LaunchedEffect
        val result = try {
            // 等待弹窗首次布局并完成 2 帧合成，确保纯蓝区域已在屏幕稳定落位
            awaitViewReadyOnScreen(blueView)
            withFrameNanos { }
            withFrameNanos { }

            val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val (displayW, displayH) = resolveDisplaySize(windowManager, context)
            val markerHandle = AndroidStealthMarkerHandle(
                context = context,
                windowManager = windowManager,
                blueTargetView = blueView,
                displayWidth = displayW,
                displayHeight = displayH
            )
            var capturer: StealthFrameCapturer? = null
            try {
                capturer = openProbeCapturer(context, request)
                StealthProtectionSelfTest.runPixelProbe(
                    marker = markerHandle,
                    capturer = capturer
                )
            } finally {
                runCatching { markerHandle.detach() }
                runCatching { capturer?.release() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("StealthSelfTestDialog", "Self-test setup failed: ${e.message}")
            StealthProbeResult(
                verdict = StealthVerdict.INCONCLUSIVE,
                channel = request.channel,
                detailReason = e.message?.take(120)
            )
        }
        if (delivered.compareAndSet(false, true)) {
            currentOnCompleted(result)
        }
    }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOff
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (t.isLight) 0.36f else 0.56f)),
            contentAlignment = Alignment.Center
        ) {
            val shape = RoundedCornerShape(22.dp)
            Column(
                modifier = Modifier
                    .width(260.dp)
                    .clip(shape)
                    .background(t.solidCardSurface())
                    .border(1.dp, t.hairlineBorder(), shape)
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = t.p
                    )
                    Text(
                        text = stringResource(R.string.stealth_self_test_title),
                        style = DW.TitleMedium.copy(
                            color = t.ob,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }

                Spacer(Modifier.height(12.dp))

                // 纯蓝参考画布：内部不叠加任何文字或圆角遮罩，保证参考点与标记底色 100% 纯净
                Box(
                    modifier = Modifier.size(width = 220.dp, height = 140.dp)
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            View(ctx).apply {
                                setBackgroundColor(android.graphics.Color.BLUE)
                                blueTargetView = this
                            }
                        },
                        update = { view ->
                            if (blueTargetView !== view) {
                                blueTargetView = view
                            }
                        }
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = stringResource(
                        R.string.stealth_self_test_running_channel,
                        request.channel.displayLabel
                    ),
                    style = DW.LabelSmall.copy(
                        color = t.osv,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    ),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

private suspend fun openProbeCapturer(
    context: Context,
    request: StealthSelfTestRequest
): StealthFrameCapturer {
    val appCtx = context.applicationContext
    return when (request.channel) {
        StealthProbeChannel.SHIZUKU -> {
            // 使用独立 tag 与进程后缀隔离临时实测服务，避免 releaseAll() 卸载运行中主服务的 UserService
            val backend = ShizukuCaptureBackend(
                serviceTag = ShizukuCaptureBackend.PROBE_USER_SERVICE_TAG,
                processNameSuffix = ShizukuCaptureBackend.PROBE_PROCESS_NAME_SUFFIX
            )
            try {
                backend.prepareService()
            } catch (t: Throwable) {
                backend.releaseAll()
                throw t
            }
            object : StealthFrameCapturer {
                override val channel: StealthProbeChannel = StealthProbeChannel.SHIZUKU
                override suspend fun captureFrame(): CapturedStealthFrame {
                    return CapturedStealthFrame.fromBitmap(backend.captureScreen())
                }

                override fun release() {
                    backend.releaseAll()
                }
            }
        }

        StealthProbeChannel.ROOT -> {
            // revokeGrantOnRelease = false：仅释放本次临时 app_process，绝不撤销主服务正在使用的 Root 授权；
            // includeSystemOverlays = true：禁止通过 setIncludeSystemOverlays(false) 误跳过测试标记浮窗。
            val backend = RootCaptureBackend(
                context = appCtx,
                revokeGrantOnRelease = false,
                includeSystemOverlays = true
            )
            try {
                backend.prepareServer()
            } catch (t: Throwable) {
                backend.releaseAll()
                throw t
            }
            object : StealthFrameCapturer {
                override val channel: StealthProbeChannel = StealthProbeChannel.ROOT
                override suspend fun captureFrame(): CapturedStealthFrame {
                    return CapturedStealthFrame.fromBitmap(backend.captureScreen())
                }

                override fun release() {
                    backend.releaseAll()
                }
            }
        }

        StealthProbeChannel.MEDIA_PROJECTION -> {
            if (request.useActiveServiceProjection) {
                object : StealthFrameCapturer {
                    override val channel: StealthProbeChannel = StealthProbeChannel.MEDIA_PROJECTION
                    override suspend fun captureFrame(): CapturedStealthFrame? {
                        val bmp = FloatingWindowService.captureSingleFrameForSelfTest() ?: return null
                        return CapturedStealthFrame.fromBitmap(bmp)
                    }

                    override fun release() = Unit
                }
            } else {
                val resultCode = request.mediaProjectionResultCode
                val data = request.mediaProjectionData
                if (resultCode != Activity.RESULT_OK || data == null) {
                    throw IllegalStateException("MediaProjection 授权无效")
                }
                StealthProbeService.openSession(appCtx, resultCode, data)
            }
        }
    }
}

private class AndroidStealthMarkerHandle(
    private val context: Context,
    private val windowManager: WindowManager,
    private val blueTargetView: View,
    private val displayWidth: Int,
    private val displayHeight: Int
) : StealthMarkerHandle {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val detached = AtomicBoolean(false)

    @Volatile
    private var markerView: View? = null

    override suspend fun attachAndMeasure(): StealthSamplePoints? = withContext(Dispatchers.Main) {
        if (!blueTargetView.isAttachedToWindow) return@withContext null
        val blueLoc = IntArray(2)
        blueTargetView.getLocationOnScreen(blueLoc)
        val blueW = blueTargetView.width
        val blueH = blueTargetView.height
        if (blueW < 40 || blueH < 40) return@withContext null

        val density = context.resources.displayMetrics.density
        val markerSizePx = (56f * density).toInt().coerceIn(24, minOf(blueW, blueH) / 2)
        val expectedX = blueLoc[0] + (blueW - markerSizePx) / 2
        val expectedY = blueLoc[1] + (blueH - markerSizePx) / 2

        val marker = View(context).apply {
            setBackgroundColor(android.graphics.Color.RED)
        }
        val params = WindowManager.LayoutParams(
            markerSizePx,
            markerSizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = expectedX
            y = expectedY
            alpha = Constants.STEALTH_ALPHA
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        windowManager.addView(marker, params)
        markerView = marker
        detached.set(false)

        if (!awaitViewReadyOnScreen(marker)) return@withContext null

        val markerLoc = IntArray(2)
        marker.getLocationOnScreen(markerLoc)
        val dx = expectedX - markerLoc[0]
        val dy = expectedY - markerLoc[1]
        if (abs(dx) > 4 || abs(dy) > 4) {
            params.x += dx
            params.y += dy
            runCatching { windowManager.updateViewLayout(marker, params) }
            awaitViewReadyOnScreen(marker)
            marker.getLocationOnScreen(markerLoc)
            blueTargetView.getLocationOnScreen(blueLoc)
        }

        val markerW = marker.width.takeIf { it > 0 } ?: markerSizePx
        val markerH = marker.height.takeIf { it > 0 } ?: markerSizePx
        val centerX = markerLoc[0] + markerW / 2
        val centerY = markerLoc[1] + markerH / 2
        val inBlueBounds = centerX in blueLoc[0] until (blueLoc[0] + blueW) &&
            centerY in blueLoc[1] until (blueLoc[1] + blueH)
        if (!inBlueBounds) return@withContext null

        val leftRefX = blueLoc[0] + blueW / 5
        val rightRefX = blueLoc[0] + (blueW * 4) / 5
        val refY = blueLoc[1] + blueH / 2
        val referenceX = if (leftRefX < markerLoc[0] - 8) leftRefX else rightRefX
        val gridStepPx = maxOf(2, minOf(markerW, markerH) / 8)

        StealthSamplePoints(
            referenceX = referenceX,
            referenceY = refY,
            centerX = centerX,
            centerY = centerY,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            gridStepPx = gridStepPx
        )
    }

    override fun applySkipScreenshot(): String? {
        val view = markerView ?: return "Marker view unavailable"
        if (!view.isAttachedToWindow) return "Marker view detached"
        return AntiScreenshotHelper.applyImmediateWithReason(view, skipScreenshot = true)
    }

    override fun detach() {
        val view = markerView ?: return
        if (!detached.compareAndSet(false, true)) return
        markerView = null
        val removeAction = Runnable {
            runCatching { windowManager.removeView(view) }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            removeAction.run()
        } else {
            mainHandler.post(removeAction)
        }
    }
}

private suspend fun awaitViewReadyOnScreen(view: View): Boolean {
    return withTimeoutOrNull(1_000L) {
        suspendCancellableCoroutine<Boolean> { cont ->
            if (view.isAttachedToWindow && view.width > 0 && view.height > 0) {
                view.post {
                    if (cont.isActive) cont.resume(view.isAttachedToWindow && view.width > 0 && view.height > 0)
                }
                return@suspendCancellableCoroutine
            }
            val preDrawListener = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (view.isAttachedToWindow && view.width > 0 && view.height > 0) {
                        val vto = view.viewTreeObserver
                        if (vto.isAlive) vto.removeOnPreDrawListener(this)
                        view.post {
                            if (cont.isActive) cont.resume(view.isAttachedToWindow)
                        }
                    }
                    return true
                }
            }
            val attachListener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    if (v.width > 0 && v.height > 0) {
                        val vto = v.viewTreeObserver
                        if (vto.isAlive) vto.removeOnPreDrawListener(preDrawListener)
                        v.post {
                            if (cont.isActive) cont.resume(v.isAttachedToWindow)
                        }
                    } else if (v.viewTreeObserver.isAlive) {
                        v.viewTreeObserver.addOnPreDrawListener(preDrawListener)
                    }
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            }
            if (view.isAttachedToWindow) {
                view.viewTreeObserver.addOnPreDrawListener(preDrawListener)
            } else {
                view.addOnAttachStateChangeListener(attachListener)
            }
            cont.invokeOnCancellation {
                runCatching { view.removeOnAttachStateChangeListener(attachListener) }
                runCatching {
                    val vto = view.viewTreeObserver
                    if (vto.isAlive) vto.removeOnPreDrawListener(preDrawListener)
                }
            }
        }
    } ?: false
}

private fun resolveDisplaySize(windowManager: WindowManager, context: Context): Pair<Int, Int> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = windowManager.maximumWindowMetrics.bounds
        return bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
    }
    val metrics = DisplayMetrics()
    @Suppress("DEPRECATION")
    windowManager.defaultDisplay.getRealMetrics(metrics)
    val w = metrics.widthPixels.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
    val h = metrics.heightPixels.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
    return w.coerceAtLeast(1) to h.coerceAtLeast(1)
}
