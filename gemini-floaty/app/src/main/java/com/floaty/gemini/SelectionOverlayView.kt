package com.floaty.gemini

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen view that shows a screenshot and lets the user pick a region by doodling over it
 * (circle, scribble or swipe across). The bounds of the stroke become the selection, which is
 * framed with corner brackets that can be dragged to fine-tune it.
 */
@SuppressLint("ViewConstructor") // Always constructed in code with the screenshot argument.
class SelectionOverlayView(context: Context, private val screenshot: Bitmap) : View(context) {

    /** Called when a finger touches down (a new stroke or a corner drag begins). */
    var onTouchStarted: (() -> Unit)? = null

    /** Called when a stroke or corner drag has finished and a selection exists. */
    var onSelectionFinished: (() -> Unit)? = null

    /**
     * Called when a gesture is cancelled by the system (screen rotation, incoming call, system
     * gesture, window losing focus). [hadSelectionBeforeDown] is the selection at the time the
     * gesture started (if any); the caller decides whether to re-arm the pending auto-send.
     */
    var onGestureCancelled: ((hadSelectionBeforeDown: Boolean) -> Unit)? = null

    private val imageMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val imageRect = RectF()

    private val strokePath = Path()
    private val strokePoints = ArrayList<FloatArray>()
    private var strokeAlpha = 255
    private var fadeAnimator: ValueAnimator? = null

    /** Selection in view coordinates. */
    private var selection: RectF? = null

    private var mode = Mode.NONE
    private var activeCorner = -1
    private var lastX = 0f
    private var lastY = 0f

    /** Pointer that started the current gesture; extra fingers must not move the stroke. */
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    /** Selection as it was when the current gesture began, so a cancelled gesture can be rolled back. */
    private var selectionBeforeDown: RectF? = null

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dimPaint = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(7f)
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(16f)
        color = Color.argb(70, 255, 255, 255)
    }
    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(4f)
        color = Color.WHITE
    }
    private val bracketLength = dp(26f)
    private val bracketRadius = dp(14f)
    private val cornerTouchRadius = dp(40f)
    private val minSelectionSize = dp(48f)
    private val selectionPadding = dp(14f)

    private enum class Mode { NONE, DRAWING, DRAG_CORNER }

    init {
        isFocusable = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // A gesture in progress cannot survive a change of coordinate space: roll it back to what
        // was selected when the finger went down, drop the in-flight stroke and tell the host.
        val gestureWasInProgress = mode != Mode.NONE
        var hadSelectionAfterRollback = false
        if (gestureWasInProgress) {
            fadeAnimator?.cancel()
            strokePath.reset()
            strokePoints.clear()
            strokeAlpha = 0
            selection = selectionBeforeDown
            selectionBeforeDown = null
            hadSelectionAfterRollback = selection != null
            mode = Mode.NONE
            activeCorner = -1
            activePointerId = MotionEvent.INVALID_POINTER_ID
        }
        // Keep an existing selection when the view is laid out again (e.g. a window resize).
        // Store it in screenshot pixels so it survives the change of scale and centering.
        val selectionInBitmap = if (oldw > 0 && oldh > 0) {
            selection?.let { rect ->
                val mapped = RectF(rect)
                inverseMatrix.mapRect(mapped)
                mapped
            }
        } else {
            null
        }

        // Fit the screenshot to the view while keeping its aspect ratio.
        val scale = min(w.toFloat() / screenshot.width, h.toFloat() / screenshot.height)
        val dx = (w - screenshot.width * scale) / 2f
        val dy = (h - screenshot.height * scale) / 2f
        imageMatrix.reset()
        imageMatrix.setScale(scale, scale)
        imageMatrix.postTranslate(dx, dy)
        imageMatrix.invert(inverseMatrix)
        imageRect.set(dx, dy, dx + screenshot.width * scale, dy + screenshot.height * scale)

        selection = selectionInBitmap?.let { mapped ->
            val rect = RectF(mapped)
            imageMatrix.mapRect(rect)
            rect
        }

        strokePaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(
                Color.parseColor("#4285F4"),
                Color.parseColor("#9B72CB"),
                Color.parseColor("#D96570"),
                Color.parseColor("#F4B400")
            ),
            null,
            Shader.TileMode.CLAMP
        )
        invalidate()
        if (gestureWasInProgress) {
            // The host had removed the pending auto-send on touch-down; re-arm it for whatever
            // selection remains after the resize so a rotated mid-gesture screen still sends.
            onGestureCancelled?.invoke(hadSelectionAfterRollback && selectionInBitmap() != null)
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(screenshot, imageMatrix, bitmapPaint)

        val sel = selection
        if (sel == null) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
        } else {
            // Dim everything except the selection.
            canvas.drawRect(0f, 0f, width.toFloat(), sel.top, dimPaint)
            canvas.drawRect(0f, sel.bottom, width.toFloat(), height.toFloat(), dimPaint)
            canvas.drawRect(0f, sel.top, sel.left, sel.bottom, dimPaint)
            canvas.drawRect(sel.right, sel.top, width.toFloat(), sel.bottom, dimPaint)
            drawBrackets(canvas, sel)
        }

        if (strokeAlpha > 0 && !strokePath.isEmpty) {
            glowPaint.alpha = (70 * strokeAlpha) / 255
            strokePaint.alpha = strokeAlpha
            canvas.drawPath(strokePath, glowPaint)
            canvas.drawPath(strokePath, strokePaint)
        }
    }

    private fun drawBrackets(canvas: Canvas, r: RectF) {
        val len = min(bracketLength, min(r.width(), r.height()) / 2f)
        val rad = min(bracketRadius, len)
        val path = Path()
        // Top-left
        path.moveTo(r.left, r.top + len)
        path.lineTo(r.left, r.top + rad)
        path.quadTo(r.left, r.top, r.left + rad, r.top)
        path.lineTo(r.left + len, r.top)
        // Top-right
        path.moveTo(r.right - len, r.top)
        path.lineTo(r.right - rad, r.top)
        path.quadTo(r.right, r.top, r.right, r.top + rad)
        path.lineTo(r.right, r.top + len)
        // Bottom-right
        path.moveTo(r.right, r.bottom - len)
        path.lineTo(r.right, r.bottom - rad)
        path.quadTo(r.right, r.bottom, r.right - rad, r.bottom)
        path.lineTo(r.right - len, r.bottom)
        // Bottom-left
        path.moveTo(r.left + len, r.bottom)
        path.lineTo(r.left + rad, r.bottom)
        path.quadTo(r.left, r.bottom, r.left, r.bottom - rad)
        path.lineTo(r.left, r.bottom - len)
        canvas.drawPath(path, bracketPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                activePointerId = event.getPointerId(0)
                // Remember what was selected before this gesture so a system-cancelled gesture
                // (call, notification shade, system back gesture…) can be rolled back.
                selectionBeforeDown = selection?.let { RectF(it) }
                onTouchStarted?.invoke()
                val x = event.x
                val y = event.y
                val corner = findCorner(x, y)
                if (corner >= 0) {
                    mode = Mode.DRAG_CORNER
                    activeCorner = corner
                } else {
                    mode = Mode.DRAWING
                    fadeAnimator?.cancel()
                    strokeAlpha = 255
                    strokePath.reset()
                    strokePoints.clear()
                    strokePath.moveTo(x, y)
                    strokePoints.add(floatArrayOf(x, y))
                }
                lastX = x
                lastY = y
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                // Only the pointer that started the gesture drives the stroke; extra fingers are ignored.
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (pointerIndex < 0) return true
                val x = event.getX(pointerIndex)
                val y = event.getY(pointerIndex)
                when (mode) {
                    Mode.DRAWING -> {
                        for (i in 0 until event.historySize) {
                            addStrokePoint(
                                event.getHistoricalX(pointerIndex, i),
                                event.getHistoricalY(pointerIndex, i)
                            )
                        }
                        addStrokePoint(x, y)
                    }
                    Mode.DRAG_CORNER -> moveCorner(x, y)
                    Mode.NONE -> Unit
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // If the finger that owns the gesture lifts while others remain, finish it now.
                // The remaining pointers must not jump the stroke or trigger a second completion.
                val actionIndex = event.actionIndex
                if (event.getPointerId(actionIndex) == activePointerId) {
                    finishGesture()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (activePointerId != MotionEvent.INVALID_POINTER_ID) finishGesture()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) return true
                fadeAnimator?.cancel()
                strokePath.reset()
                strokePoints.clear()
                strokeAlpha = 0
                selection = selectionBeforeDown
                selectionBeforeDown = null
                val hadSelectionBeforeDown = selection != null
                mode = Mode.NONE
                activeCorner = -1
                activePointerId = MotionEvent.INVALID_POINTER_ID
                onGestureCancelled?.invoke(hadSelectionBeforeDown)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** Ends the gesture that owns [activePointerId] and tells the host whether to send it. */
    private fun finishGesture() {
        val finishedMode = mode
        when (finishedMode) {
            Mode.DRAWING -> finishStroke()
            Mode.DRAG_CORNER -> Unit
            Mode.NONE -> Unit
        }
        if (finishedMode != Mode.NONE && selection != null) onSelectionFinished?.invoke()
        mode = Mode.NONE
        activeCorner = -1
        activePointerId = MotionEvent.INVALID_POINTER_ID
        selectionBeforeDown = null
        performClick()
        invalidate()
    }

    override fun performClick(): Boolean = super.performClick()

    private fun addStrokePoint(x: Float, y: Float) {
        val dx = x - lastX
        val dy = y - lastY
        if (abs(dx) < 1f && abs(dy) < 1f) return
        strokePath.quadTo(lastX, lastY, (x + lastX) / 2f, (y + lastY) / 2f)
        strokePoints.add(floatArrayOf(x, y))
        lastX = x
        lastY = y
    }

    private fun finishStroke() {
        if (strokePoints.size < 2) {
            // A simple tap: keep any existing selection, drop the dot.
            strokePath.reset()
            strokePoints.clear()
            return
        }
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        var length = 0f
        var prev: FloatArray? = null
        for (p in strokePoints) {
            left = min(left, p[0]); top = min(top, p[1])
            right = max(right, p[0]); bottom = max(bottom, p[1])
            prev?.let { length += hypot(p[0] - it[0], p[1] - it[1]) }
            prev = p
        }
        if (length < dp(12f)) {
            strokePath.reset()
            strokePoints.clear()
            return
        }

        val rect = RectF(left, top, right, bottom)
        rect.inset(-selectionPadding, -selectionPadding)
        enforceMinimumSize(rect)
        clampToImage(rect)
        selection = rect

        fadeAnimator?.cancel()
        fadeAnimator = ValueAnimator.ofInt(255, 0).apply {
            duration = 450
            startDelay = 150
            addUpdateListener {
                strokeAlpha = it.animatedValue as Int
                invalidate()
            }
            start()
        }
    }

    private fun findCorner(x: Float, y: Float): Int {
        val r = selection ?: return -1
        val corners = arrayOf(
            floatArrayOf(r.left, r.top),
            floatArrayOf(r.right, r.top),
            floatArrayOf(r.right, r.bottom),
            floatArrayOf(r.left, r.bottom)
        )
        var best = -1
        var bestDist = cornerTouchRadius
        corners.forEachIndexed { i, c ->
            val d = hypot(x - c[0], y - c[1])
            if (d <= bestDist) {
                best = i
                bestDist = d
            }
        }
        return best
    }

    private fun moveCorner(x: Float, y: Float) {
        val r = selection ?: return
        val cx = x.coerceIn(imageRect.left, imageRect.right)
        val cy = y.coerceIn(imageRect.top, imageRect.bottom)
        when (activeCorner) {
            0 -> { r.left = min(cx, r.right - minSelectionSize); r.top = min(cy, r.bottom - minSelectionSize) }
            1 -> { r.right = max(cx, r.left + minSelectionSize); r.top = min(cy, r.bottom - minSelectionSize) }
            2 -> { r.right = max(cx, r.left + minSelectionSize); r.bottom = max(cy, r.top + minSelectionSize) }
            3 -> { r.left = min(cx, r.right - minSelectionSize); r.bottom = max(cy, r.top + minSelectionSize) }
        }
        clampToImage(r)
    }

    private fun enforceMinimumSize(r: RectF) {
        if (r.width() < minSelectionSize) {
            val c = r.centerX()
            r.left = c - minSelectionSize / 2f
            r.right = c + minSelectionSize / 2f
        }
        if (r.height() < minSelectionSize) {
            val c = r.centerY()
            r.top = c - minSelectionSize / 2f
            r.bottom = c + minSelectionSize / 2f
        }
    }

    private fun clampToImage(r: RectF) {
        r.left = r.left.coerceIn(imageRect.left, imageRect.right)
        r.right = r.right.coerceIn(imageRect.left, imageRect.right)
        r.top = r.top.coerceIn(imageRect.top, imageRect.bottom)
        r.bottom = r.bottom.coerceIn(imageRect.top, imageRect.bottom)
    }

    /** Current selection mapped to screenshot pixels, or null when nothing is selected. */
    fun selectionInBitmap(): Rect? {
        val sel = selection ?: return null
        val mapped = RectF(sel)
        inverseMatrix.mapRect(mapped)
        val rect = Rect(
            mapped.left.toInt().coerceIn(0, screenshot.width),
            mapped.top.toInt().coerceIn(0, screenshot.height),
            mapped.right.toInt().coerceIn(0, screenshot.width),
            mapped.bottom.toInt().coerceIn(0, screenshot.height)
        )
        return if (rect.width() >= 8 && rect.height() >= 8) rect else null
    }

    override fun onDetachedFromWindow() {
        fadeAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
}
