package com.floaty.gemini

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * Foreground service that owns the MediaProjection session, a draggable floating bubble and
 * the answer panel. Tapping the bubble captures the current screen (with the overlays hidden),
 * sends it to Gemini and shows the reply in a floating card.
 */
@SuppressLint("SetTextI18n") // The UI strings are intentionally hardcoded for this single-language helper.
class OverlayService : LifecycleService() {

    private lateinit var windowManager: WindowManager
    private lateinit var settings: SettingsStore
    private val geminiClient = GeminiApiClient()
    private val offlineEngineLazy = lazy { OfflineEngine(applicationContext) }
    private val offlineEngine: OfflineEngine get() = offlineEngineLazy.value
    private val mainHandler = Handler(Looper.getMainLooper())

    // --- Screen capture state ---
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val imageLock = Any()
    private var latestImage: Image? = null
    @Volatile private var latestTimestamp: Long = 0L
    @Volatile private var frameCounter = 0L
    @Volatile private var projectionStopped = false
    private var captureWidth = 0
    private var captureHeight = 0
    private var captureDensity = 0

    // --- Overlay UI state ---
    private var bubbleView: FrameLayout? = null
    private var bubbleIcon: ImageView? = null
    private var bubbleProgress: ProgressBar? = null
    private var bubbleBadge: View? = null
    private var resultCollapsed = false
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var resultView: View? = null
    private var resultText: TextView? = null
    private var resultTitle: TextView? = null
    private var resultLoading: View? = null
    private var resultCopyButton: TextView? = null
    private var resultIsError: Boolean = false
    private var lastAnswer: String = ""

    private var analysisJob: Job? = null
    private var selectionRoot: View? = null
    private var selectionScreenshot: Bitmap? = null
    private var pendingAutoSend: Runnable? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // Set this synchronously: handleStart() may still be running and about to create the
            // VirtualDisplay on a projection that is already dead.
            projectionStopped = true
            mainHandler.post {
                Log.i(TAG, "MediaProjection stopped by the system or user")
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        settings = SettingsStore(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELEASE_OFFLINE_MODEL -> {
                // Drop the native Gemma engine if loaded, keeping the bubble and projection alive.
                if (offlineEngineLazy.isInitialized()) offlineEngine.closeWhenIdle()
                if (!isRunning) stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> handleStart(intent)
            else -> {
                // Restarted without a projection token: nothing can be captured, so shut down.
                if (mediaProjection == null) {
                    // This service is started with startForegroundService(): enter the foreground
                    // before stopping so the platform does not treat the early shutdown as a
                    // 5-second foreground-service timeout.
                    try {
                        ServiceCompat.startForeground(
                            this, NOTIFICATION_ID, buildNotification(), foregroundServiceType()
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Unable to enter foreground while shutting down", e)
                    }
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        // Must be in the foreground with the mediaProjection type before obtaining the projection.
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), foregroundServiceType())
        } catch (e: Exception) {
            Log.e(TAG, "Unable to enter foreground", e)
            toast("Could not start the foreground service: ${e.message}")
            stopSelf()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            toast("Overlay permission is required.")
            stopSelf()
            return
        }

        if (mediaProjection == null) {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            val resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
            if (resultCode != Activity.RESULT_OK || resultData == null) {
                toast("Screen capture permission was not granted.")
                stopSelf()
                return
            }
            val projectionManager =
                getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionStopped = false
            val projection = try {
                projectionManager.getMediaProjection(resultCode, resultData)
            } catch (e: Exception) {
                Log.e(TAG, "getMediaProjection failed", e)
                null
            }
            if (projection == null) {
                toast("Could not start screen capture.")
                stopSelf()
                return
            }
            mediaProjection = projection
            val started = try {
                startCapturePipeline(projection)
                true
            } catch (e: Exception) {
                // The projection can be revoked between consent and createVirtualDisplay()
                // (lock screen, another capture starting, ...). Clean up and stop instead of
                // letting the exception escape onStartCommand() and crash the process.
                Log.e(TAG, "Unable to start screen capture", e)
                toast("Could not start screen capture: ${e.message ?: e.javaClass.simpleName}")
                stopSelf()
                false
            }
            if (!started) return
        }

        if (bubbleView == null) showBubble()
        // showBubble() failed (for example the overlay permission was revoked): it already
        // called stopSelf(), so do not report the service as running.
        if (bubbleView == null) return
        isRunning = true
    }

    // ------------------------------------------------------------------------------------------
    // Screen capture
    // ------------------------------------------------------------------------------------------

    private fun foregroundServiceType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
    } else {
        0
    }

    private fun startCapturePipeline(projection: MediaProjection) {
        val thread = HandlerThread("FloatyCapture").also { it.start() }
        captureThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        // Android 14+ requires the callback to be registered before creating the virtual display.
        projection.registerCallback(projectionCallback, mainHandler)
        if (projectionStopped) {
            // The system revoked the projection while we were registering the callback.
            // onStop() has already posted stopSelf(); do not touch the dead projection.
            throw IllegalStateException("MediaProjection was stopped before capture started")
        }

        val metrics = currentScreenMetrics()
        captureWidth = metrics.widthPixels
        captureHeight = metrics.heightPixels
        captureDensity = metrics.densityDpi

        val reader = createImageReader(captureWidth, captureHeight, handler)
        synchronized(imageLock) {
            latestImage?.close()
            latestImage = null
            latestTimestamp = 0L
            imageReader = reader
        }

        virtualDisplay = projection.createVirtualDisplay(
            "FloatyGeminiCapture",
            captureWidth,
            captureHeight,
            captureDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    private fun createImageReader(width: Int, height: Int, handler: Handler): ImageReader {
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, MAX_IMAGES)
        reader.setOnImageAvailableListener({ r ->
            val image = try {
                r.acquireLatestImage()
            } catch (e: IllegalStateException) {
                null
            } ?: return@setOnImageAvailableListener
            synchronized(imageLock) {
                // A late callback from a reader that was just replaced must never touch the shared
                // state: close its image and drop it (the reader itself is closed by the caller).
                // This check runs under imageLock, the same lock resizeCaptureIfNeeded() holds
                // while it swaps imageReader and closes the old reader.
                if (r !== imageReader) {
                    image.close()
                    return@setOnImageAvailableListener
                }
                latestImage?.close()
                latestImage = image
                latestTimestamp = image.timestamp
                frameCounter++
            }
        }, handler)
        return reader
    }

    /** Rebuilds the capture surface when the screen size changes (rotation, fold, resize). */
    private fun resizeCaptureIfNeeded() {
        val display = virtualDisplay ?: return
        val handler = captureHandler ?: return
        val metrics = currentScreenMetrics()
        if (metrics.widthPixels == captureWidth && metrics.heightPixels == captureHeight) return

        captureWidth = metrics.widthPixels
        captureHeight = metrics.heightPixels
        captureDensity = metrics.densityDpi

        val newReader = createImageReader(captureWidth, captureHeight, handler)
        display.resize(captureWidth, captureHeight, captureDensity)
        synchronized(imageLock) {
            val oldReader = imageReader
            // Switch the current reader and close the old one in the same critical section as
            // the onImageAvailable listener. A late callback from oldReader sees r !== imageReader
            // and is discarded; it can no longer store an Image that oldReader.close() would
            // close underneath us.
            imageReader = newReader
            latestImage?.close()
            latestImage = null
            latestTimestamp = 0L
            oldReader?.setOnImageAvailableListener(null, null)
            oldReader?.close()
        }
        display.surface = newReader.surface
    }

    @Suppress("DEPRECATION")
    private fun currentScreenMetrics(): DisplayMetrics {
        val metrics = DisplayMetrics()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            metrics.widthPixels = bounds.width()
            metrics.heightPixels = bounds.height()
            metrics.densityDpi = resources.displayMetrics.densityDpi
        } else {
            windowManager.defaultDisplay.getRealMetrics(metrics)
        }
        return metrics
    }

    /**
     * Hides the overlays, waits for a fresh frame that no longer contains them, and converts it
     * to a Bitmap. Returns null if no frame is available.
     */
    private suspend fun captureScreen(): Bitmap? {
        // Snapshot the newest frame *before* the overlays are hidden. Any frame produced after
        // this point is composed without our windows, so its timestamp is the only reliable way
        // to tell "a frame without the overlay" from a frame that was already queued before the
        // hide took effect. Frame timestamps are in the same monotonic clock domain as
        // frameCounter's producer; fall back to the counter only when the timestamp is unknown.
        val (preHideTimestamp, frameBefore) = synchronized(imageLock) {
            Pair(latestTimestamp, frameCounter)
        }
        setOverlaysHidden(true)
        try {
            // Wait for the compositor to emit a frame without our windows in it.
            var waited = 0L
            delay(MIN_HIDE_DELAY_MS)
            waited += MIN_HIDE_DELAY_MS
            while (waited < MAX_FRAME_WAIT_MS && !hasFreshFrame(preHideTimestamp, frameBefore)) {
                delay(FRAME_POLL_MS)
                waited += FRAME_POLL_MS
            }
            if (!hasFreshFrame(preHideTimestamp, frameBefore)) {
                // A static screen may not produce a new frame after the windows disappear. The
                // latest frame would still contain our overlays, so do not send it; let the
                // caller report "Capture failed" instead.
                return null
            }
            return convertLatestImage()
        } finally {
            setOverlaysHidden(false)
        }
    }

    private fun hasFreshFrame(preHideTimestamp: Long, frameBefore: Long): Boolean =
        synchronized(imageLock) {
            if (latestTimestamp != 0L && preHideTimestamp != 0L) {
                latestTimestamp > preHideTimestamp
            } else {
                // Devices that report no frame timestamp: fall back to the arrival counter.
                frameCounter > frameBefore
            }
        }

    private suspend fun convertLatestImage(): Bitmap? {
        val handler = captureHandler ?: return null
        return suspendCancellableCoroutine { cont ->
            val posted = handler.post {
                val bitmap = synchronized(imageLock) {
                    latestImage?.let { imageToBitmap(it) }
                }
                if (cont.isActive) cont.resume(bitmap) else bitmap?.recycle()
            }
            if (!posted && cont.isActive) cont.resume(null)
        }
    }

    private fun imageToBitmap(image: Image): Bitmap? = try {
        val plane = image.planes[0]
        val buffer = plane.buffer.also { it.rewind() }
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        if (paddedWidth == image.width) {
            padded
        } else {
            Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also { padded.recycle() }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to convert frame", e)
        null
    }

    // ------------------------------------------------------------------------------------------
    // Capture + Gemini flow
    // ------------------------------------------------------------------------------------------

    private fun onBubbleClicked() {
        // A visible answer card toggles hide/show. A visible error card retries the scan, and a
        // hidden error card is shown again first. The card stays until the user closes it with ✕;
        // only then does a tap start a new scan (for non-error results).
        if (selectionRoot != null) return
        if (analysisJob?.isActive == true) {
            toast("Still working on the last screenshot…")
            return
        }
        if (resultView != null) {
            when {
                !resultIsError -> {
                    setResultCollapsed(!resultCollapsed)
                    return
                }
                resultCollapsed -> {
                    setResultCollapsed(false)
                    return
                }
                // Visible error card: fall through and take a fresh screenshot to retry.
            }
        }

        analysisJob = lifecycleScope.launch {
            removeResultPanel()
            // Reading the key decrypts it through the Android Keystore, which must not run on
            // the main thread (and may return "" when no usable key is stored).
            val apiKey = settings.loadApiKey().orEmpty()
            if (settings.engineMode == SettingsStore.MODE_ONLINE && apiKey.isBlank()) {
                showResult(
                    title = "Setup needed",
                    body = "Open Floaty Gemini and enter your Gemini API key, or switch to Offline / Auto mode.",
                    isError = true
                )
                return@launch
            }
            val bitmap = captureScreen()
            if (bitmap == null) {
                showResult(
                    title = "Capture failed",
                    body = "The screen did not refresh in time. Try again in a moment.",
                    isError = true
                )
                return@launch
            }
            if (settings.drawToSelect) {
                showSelectionOverlay(bitmap)
            } else {
                runAnalysis(bitmap, buildPrompt(isCrop = false), apiKey)
            }
        }
    }

    private suspend fun runAnalysis(image: Bitmap, prompt: String, apiKey: String) {
        setBubbleLoading(true)
        val mode = settings.engineMode
        val autoReason = when {
            mode != SettingsStore.MODE_AUTO -> null
            apiKey.isBlank() -> "no Gemini API key is set"
            !OfflineEngine.isOnline(this) -> "you are offline"
            else -> null
        }
        val goOffline = mode == SettingsStore.MODE_OFFLINE || autoReason != null
        // Show the engine that is actually about to answer; the card title changes to the
        // engine label once a result is ready.
        showLoadingPanel(if (goOffline) "Offline translation" else "Gemini")
        try {
            if (goOffline) {
                val notice = autoReason?.let {
                    "⚠️ Gemini is not available ($it). This is an offline translation, not an answer to your prompt.\n\n"
                }
                runOffline(image, notice)
            } else {
                try {
                    val answer = geminiClient.analyzeImage(
                        apiKey = apiKey,
                        model = settings.model,
                        prompt = prompt,
                        image = image
                    )
                    lastAnswer = answer
                    showResult(title = "Gemini", body = answer, isError = false)
                } catch (e: GeminiException) {
                    // In Auto mode a dropped connection falls back to the on-device engine.
                    if (mode == SettingsStore.MODE_AUTO && e.cause is java.io.IOException) {
                        runOffline(
                            image,
                            "⚠️ Could not reach Gemini. This is an offline translation, not an answer to your prompt.\n\n"
                        )
                    } else {
                        throw e
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GeminiException) {
            showResult(title = "Error", body = e.message ?: "Unknown error", isError = true)
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error", e)
            showResult(title = "Error", body = e.message ?: e.javaClass.simpleName, isError = true)
        } finally {
            image.recycle()
            setBubbleLoading(false)
        }
    }

    private suspend fun runOffline(image: Bitmap, notice: String? = null) {
        val result = offlineEngine.analyze(image)
        lastAnswer = result.text
        val body = if (notice != null) notice + result.text else result.text
        showResult(title = result.engineLabel, body = body, isError = false)
    }

    private fun buildPrompt(isCrop: Boolean): String {
        val source = if (isCrop) {
            "The image is a region the user circled on their phone screen."
        } else {
            "The image is a screenshot of the user's phone screen."
        }
        return "${settings.prompt}\n\n$source"
    }

    // ------------------------------------------------------------------------------------------
    // Draw-to-select overlay (circle / doodle what you want to ask about)
    // ------------------------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun showSelectionOverlay(screenshot: Bitmap) {
        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) dismissSelectionOverlay(recycle = true)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        root.isFocusableInTouchMode = true

        val canvasView = SelectionOverlayView(this, screenshot)
        root.addView(canvasView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Small, non-interactive hint at the top. Press Back to cancel.
        val hintPill = TextView(this).apply {
            text = "✏️  Draw around what you want to ask about"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#CC202124"))
            }
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        root.addView(hintPill, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(12) })

        root.setOnApplyWindowInsetsListener { _, insets ->
            val topInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(
                    android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()
                ).top
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop
            }
            (hintPill.layoutParams as FrameLayout.LayoutParams).topMargin = topInset + dp(12)
            hintPill.requestLayout()
            insets
        }

        // As soon as the user finishes drawing, send the selected area automatically.
        val autoSend = Runnable {
            val rect = canvasView.selectionInBitmap()
            if (rect == null) {
                // The selection vanished before the auto-send fired (for example the window was
                // resized mid-gesture). Do not leave the overlay stuck: close it and tell the user.
                dismissSelectionOverlay(recycle = true)
                toast("Selection was lost. Tap the bubble and try again.")
                return@Runnable
            }
            analysisJob = lifecycleScope.launch {
                // The selection overlay is still up: a cancellation here (e.g. the service is
                // stopped while the key is being read) must not leave it behind.
                val apiKey = try {
                    settings.loadApiKey().orEmpty()
                } catch (e: CancellationException) {
                    dismissSelectionOverlay(recycle = true)
                    throw e
                }
                // User may have cancelled the overlay (e.g. pressed Back) while loadApiKey() ran.
                if (selectionRoot == null || screenshot.isRecycled) return@launch
                val image: Bitmap? = try {
                    val cropped = Bitmap.createBitmap(screenshot, rect.left, rect.top, rect.width(), rect.height())
                    // createBitmap may return the source itself; the source is recycled below, so copy it.
                    if (cropped !== screenshot) cropped else screenshot.copy(Bitmap.Config.ARGB_8888, false)
                } catch (e: Exception) {
                    Log.e(TAG, "Unable to crop the selection", e)
                    null
                }
                dismissSelectionOverlay(recycle = true)
                if (image == null) {
                    showResult(title = "Error", body = "Could not prepare the image.", isError = true)
                    return@launch
                }
                if (settings.engineMode == SettingsStore.MODE_ONLINE && apiKey.isBlank()) {
                    image.recycle()
                    showResult(
                        title = "Setup needed",
                        body = "Open Floaty Gemini and enter your Gemini API key, or switch to Offline / Auto mode.",
                        isError = true
                    )
                    return@launch
                }
                runAnalysis(image, buildPrompt(isCrop = true), apiKey)
            }
        }
        canvasView.onTouchStarted = {
            mainHandler.removeCallbacks(autoSend)
            hintPill.animate().alpha(0f).setDuration(150).start()
        }
        canvasView.onSelectionFinished = {
            mainHandler.removeCallbacks(autoSend)
            mainHandler.postDelayed(autoSend, AUTO_SEND_DELAY_MS)
        }
        canvasView.onGestureCancelled = { hadSelection ->
            if (hadSelection) {
                // The view restored the selection that existed before the cancelled gesture
                // (e.g. a corner drag interrupted by a system gesture): re-arm the pending send.
                mainHandler.removeCallbacks(autoSend)
                mainHandler.postDelayed(autoSend, AUTO_SEND_DELAY_MS)
            } else {
                // Nothing is selected after the rollback, so the auto-send stays cancelled.
                // Bring the hint back so the user knows they can draw again.
                mainHandler.removeCallbacks(autoSend)
                hintPill.animate().cancel()
                hintPill.alpha = 1f
            }
        }
        pendingAutoSend = autoSend

        @Suppress("DEPRECATION")
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        // addView can throw (for example BadTokenException if the overlay permission was revoked
        // while the service was starting). Recover instead of crashing the service.
        try {
            windowManager.addView(root, params)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to show the selection overlay", e)
            toast("Could not show the selection overlay. Tap the bubble and try again.")
            pendingAutoSend = null
            if (!screenshot.isRecycled) screenshot.recycle()
            return
        }
        root.requestFocus()
        selectionRoot = root
        selectionScreenshot = screenshot
        bubbleView?.visibility = View.GONE
    }

    private fun dismissSelectionOverlay(recycle: Boolean) {
        pendingAutoSend?.let { mainHandler.removeCallbacks(it) }
        pendingAutoSend = null
        val root = selectionRoot ?: return
        removeViewSafely(root)
        selectionRoot = null
        if (recycle) selectionScreenshot?.let { if (!it.isRecycled) it.recycle() }
        selectionScreenshot = null
        bubbleView?.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------------------------------------
    // Floating bubble
    // ------------------------------------------------------------------------------------------

    private fun overlayType(): Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val size = dp(BUBBLE_SIZE_DP)
        val container = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(Color.parseColor("#4285F4"), Color.parseColor("#9B72CB"))
                gradientType = GradientDrawable.LINEAR_GRADIENT
                orientation = GradientDrawable.Orientation.TL_BR
                setStroke(dp(2), Color.WHITE)
            }
            elevation = dp(6).toFloat()
            contentDescription = "Ask Gemini about this screen"
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_sparkle)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        container.addView(icon, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        val progress = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            visibility = View.GONE
        }
        container.addView(progress, FrameLayout.LayoutParams(size - dp(10), size - dp(10), Gravity.CENTER))
        val badge = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#34A853"))
                setStroke(dp(2), Color.WHITE)
            }
            visibility = View.GONE
        }
        container.addView(badge, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(3)
            marginEnd = dp(3)
        })

        val metrics = currentScreenMetrics()
        val params = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = settings.bubbleX.coerceIn(0, (metrics.widthPixels - size).coerceAtLeast(0))
            y = settings.bubbleY.coerceIn(0, (metrics.heightPixels - size).coerceAtLeast(0))
        }

        attachBubbleTouchHandling(container, params)

        try {
            windowManager.addView(container, params)
        } catch (e: Exception) {
            // For example the overlay permission was revoked while the service was starting.
            Log.e(TAG, "Unable to show the floating bubble", e)
            toast("Could not show the floating bubble: ${e.message ?: e.javaClass.simpleName}")
            stopSelf()
            return
        }
        bubbleView = container
        bubbleIcon = icon
        bubbleProgress = progress
        bubbleBadge = badge
        bubbleParams = params
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachBubbleTouchHandling(view: View, params: WindowManager.LayoutParams) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong() + 300L
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var longPressed = false
        val longPressRunnable = Runnable {
            longPressed = true
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            toast("Floaty Gemini stopped")
            stopSelf()
        }

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    longPressed = false
                    v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).start()
                    mainHandler.postDelayed(longPressRunnable, longPressTimeout)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    if (dragging) {
                        val metrics = currentScreenMetrics()
                        params.x = (startX + dx.toInt()).coerceIn(0, metrics.widthPixels - v.width)
                        params.y = (startY + dy.toInt()).coerceIn(0, metrics.heightPixels - v.height)
                        if (v.isAttachedToWindow) windowManager.updateViewLayout(v, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    v.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    when {
                        longPressed -> Unit
                        dragging -> snapBubbleToEdge(v, params)
                        else -> {
                            v.performClick()
                            onBubbleClicked()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    v.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    if (dragging) snapBubbleToEdge(v, params)
                    true
                }
                else -> false
            }
        }
    }

    private fun snapBubbleToEdge(view: View, params: WindowManager.LayoutParams) {
        val metrics = currentScreenMetrics()
        val targetX = if (params.x + view.width / 2 < metrics.widthPixels / 2) 0 else metrics.widthPixels - view.width
        params.x = targetX
        params.y = params.y.coerceIn(0, (metrics.heightPixels - view.height).coerceAtLeast(0))
        if (view.isAttachedToWindow) windowManager.updateViewLayout(view, params)
        settings.bubbleX = params.x
        settings.bubbleY = params.y
    }

    private fun setBubbleLoading(loading: Boolean) {
        bubbleProgress?.visibility = if (loading) View.VISIBLE else View.GONE
        bubbleIcon?.alpha = if (loading) 0.5f else 1f
    }

    private fun setOverlaysHidden(hidden: Boolean) {
        bubbleView?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        resultView?.visibility = if (hidden || resultCollapsed) View.GONE else View.VISIBLE
    }

    /** Hides or shows the answer card without discarding it. */
    private fun setResultCollapsed(collapsed: Boolean) {
        val view = resultView ?: return
        resultCollapsed = collapsed
        if (collapsed) {
            view.animate().alpha(0f).setDuration(120).withEndAction {
                if (resultCollapsed) view.visibility = View.GONE
            }.start()
        } else {
            view.animate().cancel()
            view.alpha = 0f
            view.visibility = View.VISIBLE
            view.animate().alpha(1f).setDuration(120).start()
        }
        // A small dot on the bubble shows that a hidden answer is waiting.
        bubbleBadge?.visibility = if (collapsed) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------------------------------------
    // Result overlay
    // ------------------------------------------------------------------------------------------

    private fun isDarkMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun ensureResultPanel(): Boolean {
        if (resultView != null) return true

        val dark = isDarkMode()
        val bg = if (dark) Color.parseColor("#F01F1F1F") else Color.parseColor("#F7FFFFFF")
        val fg = if (dark) Color.parseColor("#E8EAED") else Color.parseColor("#202124")
        val accent = Color.parseColor("#1A73E8")

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(bg)
                setStroke(dp(1), if (dark) Color.parseColor("#3C4043") else Color.parseColor("#DADCE0"))
            }
            elevation = dp(10).toFloat()
            setPadding(dp(16), dp(12), dp(16), dp(14))
        }

        // Header: title + copy + close
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Gemini"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        }
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val copy = headerButton("Copy", accent).apply {
            setOnClickListener { copyAnswer() }
        }
        header.addView(copy)
        val close = headerButton("✕", fg).apply {
            contentDescription = "Close"
            setOnClickListener { removeResultPanel() }
        }
        header.addView(close)
        card.addView(header)

        val loading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(4))
            addView(ProgressBar(context).apply {
                isIndeterminate = true
                indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(TextView(context).apply {
                text = "Analyzing your screen…"
                setTextColor(fg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(12), 0, 0, 0)
            })
            visibility = View.GONE
        }
        card.addView(loading)

        val maxScrollHeight = (currentScreenMetrics().heightPixels * 0.45f).toInt()
        val scroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val capped = MeasureSpec.makeMeasureSpec(maxScrollHeight, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, capped)
            }
        }.apply {
            isVerticalScrollBarEnabled = true
            setPadding(0, dp(8), 0, 0)
        }
        val body = TextView(this).apply {
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        scroll.addView(body)
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val metrics = currentScreenMetrics()
        val panelWidth = (metrics.widthPixels - dp(24)).coerceAtMost(dp(520))
        val params = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        positionPanel(params, metrics)

        try {
            windowManager.addView(card, params)
        } catch (e: Exception) {
            // addView can fail after a permission revoke or window-token loss. Never let it
            // escape into the coroutine / main thread: report and keep the service alive.
            Log.e(TAG, "Unable to show the result panel", e)
            toast("Could not show the result: ${e.message ?: e.javaClass.simpleName}")
            return false
        }
        resultView = card
        resultTitle = title
        resultText = body
        resultLoading = loading
        resultCopyButton = copy
        return true
    }

    private fun positionPanel(params: WindowManager.LayoutParams, metrics: DisplayMetrics) {
        val bubble = bubbleParams
        val bubbleSize = dp(BUBBLE_SIZE_DP)
        params.x = 0
        if (bubble == null || bubble.y + bubbleSize / 2 < metrics.heightPixels / 2) {
            params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            params.y = (bubble?.y ?: dp(80)) + bubbleSize + dp(8)
        } else {
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.y = metrics.heightPixels - bubble.y + dp(8)
        }
    }

    private fun headerButton(label: String, color: Int): TextView = TextView(this).apply {
        text = label
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(12), dp(6), dp(8), dp(6))
        isClickable = true
        isFocusable = true
    }

    private fun showLoadingPanel(title: String = "Gemini") {
        if (!ensureResultPanel()) return
        resultTitle?.text = title
        resultLoading?.visibility = View.VISIBLE
        resultText?.visibility = View.GONE
        resultCopyButton?.visibility = View.GONE
        resultIsError = false
    }

    private fun showResult(title: String, body: String, isError: Boolean) {
        resultIsError = isError
        // A new result replaces the previous answer. If this one is an error there is nothing
        // to copy; clearing lastAnswer also stops Copy from ever exposing a stale answer.
        if (isError) lastAnswer = ""
        if (!ensureResultPanel()) return
        // A new answer always shows itself, even if the card was hidden while loading.
        if (resultCollapsed) setResultCollapsed(false)
        resultTitle?.text = title
        resultTitle?.setTextColor(if (isError) Color.parseColor("#D93025") else Color.parseColor("#1A73E8"))
        resultLoading?.visibility = View.GONE
        resultText?.visibility = View.VISIBLE
        resultText?.text = if (isError) body else renderMarkdown(body)
        resultCopyButton?.visibility = if (isError) View.GONE else View.VISIBLE
        (resultText?.parent as? ScrollView)?.scrollTo(0, 0)
    }

    private fun removeResultPanel() {
        resultCollapsed = false
        bubbleBadge?.visibility = View.GONE
        removeViewSafely(resultView)
        resultView = null
        resultText = null
        resultTitle = null
        resultLoading = null
        resultCopyButton = null
        resultIsError = false
    }

    /** Removes an overlay window without letting a race with the system (window already gone,
     *  permission revoked) throw out of a UI callback or onDestroy. */
    private fun removeViewSafely(view: View?) {
        if (view == null) return
        try {
            if (view.isAttachedToWindow) windowManager.removeViewImmediate(view)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to remove overlay view", e)
        }
    }

    private fun copyAnswer() {
        if (lastAnswer.isBlank()) return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Gemini answer", lastAnswer))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast("Copied")
    }

    /** Minimal Markdown rendering: headings, **bold**, *italic*, `code` and bullet lists. */
    private fun renderMarkdown(markdown: String): CharSequence {
        val out = SpannableStringBuilder()
        val lines = markdown.replace("\r\n", "\n").split('\n')
        lines.forEachIndexed { index, rawLine ->
            var line = rawLine
            var headingLevel = 0
            while (headingLevel < line.length && line[headingLevel] == '#') headingLevel++
            if (headingLevel in 1..6 && line.getOrNull(headingLevel) == ' ') {
                line = line.substring(headingLevel + 1)
            } else {
                headingLevel = 0
            }

            val trimmedStart = line.trimStart()
            val indent = line.length - trimmedStart.length
            if (trimmedStart.startsWith("* ") || trimmedStart.startsWith("- ") || trimmedStart.startsWith("+ ")) {
                line = " ".repeat(indent) + "• " + trimmedStart.substring(2)
            }

            val lineStart = out.length
            appendInline(out, line)
            if (headingLevel > 0) {
                out.setSpan(StyleSpan(Typeface.BOLD), lineStart, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(RelativeSizeSpan(if (headingLevel <= 2) 1.15f else 1.05f), lineStart, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (index < lines.lastIndex) out.append('\n')
        }
        return out
    }

    private fun appendInline(out: SpannableStringBuilder, text: String) {
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("**", i) -> {
                    val end = text.indexOf("**", i + 2)
                    if (end > i + 2) {
                        val start = out.length
                        out.append(text, i + 2, end)
                        out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        i = end + 2
                    } else {
                        out.append("**"); i += 2
                    }
                }
                text[i] == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i + 1) {
                        val start = out.length
                        out.append(text, i + 1, end)
                        out.setSpan(android.text.style.TypefaceSpan("monospace"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        i = end + 1
                    } else {
                        out.append('`'); i++
                    }
                }
                text[i] == '*' && i + 1 < text.length && text[i + 1] != ' ' -> {
                    val end = text.indexOf('*', i + 1)
                    if (end > i + 1) {
                        val start = out.length
                        out.append(text, i + 1, end)
                        out.setSpan(StyleSpan(Typeface.ITALIC), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        i = end + 1
                    } else {
                        out.append('*'); i++
                    }
                }
                else -> {
                    out.append(text[i]); i++
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Lifecycle, notification, helpers
    // ------------------------------------------------------------------------------------------

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        resizeCaptureIfNeeded()
        val view = bubbleView
        val params = bubbleParams
        if (view != null && params != null) snapBubbleToEdge(view, params)
        // Recreate the panel so its width/colors match the new configuration.
        if (resultView != null) {
            val wasLoading = resultLoading?.visibility == View.VISIBLE
            val title = resultTitle?.text?.toString().orEmpty()
            val body = resultText?.text
            val isError = resultIsError
            val wasCollapsed = resultCollapsed
            removeResultPanel()
            if (wasLoading) {
                showLoadingPanel(title.ifEmpty { "Gemini" })
            } else if (body != null) {
                if (!ensureResultPanel()) return
                resultTitle?.text = title
                resultTitle?.setTextColor(
                    if (isError) Color.parseColor("#D93025") else Color.parseColor("#1A73E8")
                )
                resultLoading?.visibility = View.GONE
                resultText?.text = body
                resultIsError = isError
                resultCopyButton?.visibility = if (!isError && lastAnswer.isNotBlank()) View.VISIBLE else View.GONE
            }
            if (wasCollapsed) {
                resultView?.visibility = View.GONE
                resultCollapsed = true
                bubbleBadge?.visibility = View.VISIBLE
            }
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notif_stop), stopIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // On a 4 GB phone the offline LLM is the biggest thing we hold; drop it under pressure
        // and skip Gemma for the rest of this service session so the next answer does not OOM.
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            if (offlineEngineLazy.isInitialized()) offlineEngine.releaseForLowMemory()
        }
    }

    override fun onDestroy() {
        if (offlineEngineLazy.isInitialized()) offlineEngine.closeWhenIdle()
        isRunning = false
        // Stop listening for projection revocation before tearing the session down, so an
        // onStop() delivered by our own mediaProjection.stop() below cannot re-enter stopSelf().
        mediaProjection?.unregisterCallback(projectionCallback)
        analysisJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)

        dismissSelectionOverlay(recycle = true)
        removeResultPanel()
        removeViewSafely(bubbleView)
        bubbleView = null
        bubbleBadge = null

        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to release the virtual display", e)
        }
        virtualDisplay = null
        synchronized(imageLock) {
            // Clear the listener, close the outstanding Image and the reader under the same lock
            // the onImageAvailable callback uses. A callback that is already waiting on the lock
            // will then see r !== imageReader and drop its (already closed) Image.
            imageReader?.setOnImageAvailableListener(null, null)
            latestImage?.close()
            latestImage = null
            imageReader?.close()
            imageReader = null
        }
        mediaProjection?.let {
            it.stop()
        }
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun toast(message: String) {
        mainHandler.post { Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show() }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    companion object {
        private const val TAG = "OverlayService"
        const val ACTION_START = "com.floaty.gemini.action.START"
        const val ACTION_STOP = "com.floaty.gemini.action.STOP"
        const val ACTION_RELEASE_OFFLINE_MODEL = "com.floaty.gemini.action.RELEASE_OFFLINE_MODEL"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "floaty_gemini_service"
        private const val NOTIFICATION_ID = 1001
        private const val BUBBLE_SIZE_DP = 56
        private const val MAX_IMAGES = 3
        private const val MIN_HIDE_DELAY_MS = 150L
        private const val MAX_FRAME_WAIT_MS = 600L
        private const val FRAME_POLL_MS = 30L

        private const val AUTO_SEND_DELAY_MS = 450L

        @Volatile
        var isRunning: Boolean = false
            private set

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, OverlayService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)

        fun stopIntent(context: Context): Intent =
            Intent(context, OverlayService::class.java).setAction(ACTION_STOP)
    }
}
