package com.touchboundary.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class ZoneEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var isLandscape: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var onZoneChanged: ((left: Float, top: Float, right: Float, bottom: Float) -> Unit)? = null

    private var zoneLeft = 0.08f
    private var zoneTop = 0.22f
    private var zoneRight = 0.92f
    private var zoneBottom = 0.90f
    private var palmGuard = true

    private val screenRect = RectF()
    private val zoneRect = RectF()

    private enum class Handle { NONE, MOVE, LEFT, TOP, RIGHT, BOTTOM, NW, NE, SW, SE }
    private var activeHandle = Handle.NONE
    private var lastX = 0f
    private var lastY = 0f

    private val frameBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0A0F1A") }
    private val frameStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2A3750")
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }
    private val blockedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#28EF4444") }
    private val hatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38EF4444")
        strokeWidth = dp(1f)
    }
    private val safeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#14FF7A1A") }
    private val safeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF7A1A")
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }
    private val palmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#70F87171")
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
        pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f)
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF7A1A") }
    private val centerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EE0E131E") }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFB37A")
        textSize = dp(11f)
        textAlign = Paint.Align.CENTER
    }

    fun setZone(left: Float, top: Float, right: Float, bottom: Float, edgePalmGuard: Boolean) {
        zoneLeft = left
        zoneTop = top
        zoneRight = right
        zoneBottom = bottom
        palmGuard = edgePalmGuard
        invalidate()
    }

    private fun computeScreenRect() {
        val pad = dp(12f)
        val availW = max(width - pad * 2, 1f)
        val availH = max(height - pad * 2, 1f)
        val targetAspect = if (isLandscape) 19.5f / 9.2f else 9.2f / 19.5f
        val drawW: Float
        val drawH: Float
        if (availW / availH > targetAspect) {
            drawH = availH
            drawW = drawH * targetAspect
        } else {
            drawW = availW
            drawH = drawW / targetAspect
        }
        val cx = width / 2f
        val cy = height / 2f
        screenRect.set(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f)
        zoneRect.set(
            screenRect.left + zoneLeft * screenRect.width(),
            screenRect.top + zoneTop * screenRect.height(),
            screenRect.left + zoneRight * screenRect.width(),
            screenRect.top + zoneBottom * screenRect.height()
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeScreenRect()
        val cornerRadius = dp(20f)

        canvas.save()
        val clipPath = android.graphics.Path().apply {
            addRoundRect(screenRect, cornerRadius, cornerRadius, android.graphics.Path.Direction.CW)
        }
        canvas.clipPath(clipPath)

        // Background
        canvas.drawRect(screenRect, frameBgPaint)

        // Blocked regions (top, bottom, left, right strips)
        canvas.drawRect(screenRect.left, screenRect.top, screenRect.right, zoneRect.top, blockedPaint)
        canvas.drawRect(screenRect.left, zoneRect.bottom, screenRect.right, screenRect.bottom, blockedPaint)
        canvas.drawRect(screenRect.left, zoneRect.top, zoneRect.left, zoneRect.bottom, blockedPaint)
        canvas.drawRect(zoneRect.right, zoneRect.top, screenRect.right, zoneRect.bottom, blockedPaint)

        // Subtle diagonal hatch across screen, cleared inside zoneRect
        canvas.save()
        val outerPath = android.graphics.Path().apply {
            addRect(screenRect, android.graphics.Path.Direction.CW)
            addRect(zoneRect, android.graphics.Path.Direction.CCW)
        }
        canvas.clipPath(outerPath)
        val step = dp(12f)
        var offset = -screenRect.height()
        while (offset < screenRect.width() + screenRect.height()) {
            canvas.drawLine(
                screenRect.left + offset,
                screenRect.bottom,
                screenRect.left + offset + screenRect.height(),
                screenRect.top,
                hatchPaint
            )
            offset += step
        }
        canvas.restore()

        // Optional palm guard outline
        if (palmGuard) {
            val inset = 0.04f
            canvas.drawRect(
                screenRect.left + inset * screenRect.width(),
                screenRect.top + inset * screenRect.height(),
                screenRect.right - inset * screenRect.width(),
                screenRect.bottom - inset * screenRect.height(),
                palmPaint
            )
        }

        // Safe zone fill & border
        canvas.drawRect(zoneRect, safeFillPaint)
        canvas.drawRect(zoneRect, safeBorderPaint)

        // Corner handles
        val cr = dp(6f)
        canvas.drawCircle(zoneRect.left, zoneRect.top, cr, handleFillPaint)
        canvas.drawCircle(zoneRect.right, zoneRect.top, cr, handleFillPaint)
        canvas.drawCircle(zoneRect.left, zoneRect.bottom, cr, handleFillPaint)
        canvas.drawCircle(zoneRect.right, zoneRect.bottom, cr, handleFillPaint)

        // Center move pill & percentage readout
        val cx = zoneRect.centerX()
        val cy = zoneRect.centerY()
        canvas.drawCircle(cx, cy, dp(16f), centerBgPaint)
        canvas.drawCircle(cx, cy, dp(16f), safeBorderPaint)
        canvas.drawLine(cx - dp(6f), cy, cx + dp(6f), cy, safeBorderPaint)
        canvas.drawLine(cx, cy - dp(6f), cx, cy + dp(6f), safeBorderPaint)

        val wPct = ((zoneRight - zoneLeft) * 100).toInt()
        val hPct = ((zoneBottom - zoneTop) * 100).toInt()
        canvas.drawText("$wPct% × $hPct%", cx, cy + dp(32f), textPaint)

        canvas.restore()
        canvas.drawRoundRect(screenRect, cornerRadius, cornerRadius, frameStrokePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        computeScreenRect()
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeHandle = detectHandle(x, y)
                if (activeHandle != Handle.NONE) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    lastX = x
                    lastY = y
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeHandle != Handle.NONE && screenRect.width() > 0 && screenRect.height() > 0) {
                    val dx = (x - lastX) / screenRect.width()
                    val dy = (y - lastY) / screenRect.height()
                    lastX = x
                    lastY = y
                    applyDrag(dx, dy)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeHandle = Handle.NONE
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun detectHandle(x: Float, y: Float): Handle {
        val tol = dp(24f)
        if (hypot(x - zoneRect.left, y - zoneRect.top) <= tol) return Handle.NW
        if (hypot(x - zoneRect.right, y - zoneRect.top) <= tol) return Handle.NE
        if (hypot(x - zoneRect.left, y - zoneRect.bottom) <= tol) return Handle.SW
        if (hypot(x - zoneRect.right, y - zoneRect.bottom) <= tol) return Handle.SE
        if (abs(y - zoneRect.top) <= tol && x in zoneRect.left..zoneRect.right) return Handle.TOP
        if (abs(y - zoneRect.bottom) <= tol && x in zoneRect.left..zoneRect.right) return Handle.BOTTOM
        if (abs(x - zoneRect.left) <= tol && y in zoneRect.top..zoneRect.bottom) return Handle.LEFT
        if (abs(x - zoneRect.right) <= tol && y in zoneRect.top..zoneRect.bottom) return Handle.RIGHT
        if (zoneRect.contains(x, y)) return Handle.MOVE
        return Handle.NONE
    }

    private fun applyDrag(dx: Float, dy: Float) {
        val minSpan = 0.12f
        when (activeHandle) {
            Handle.MOVE -> {
                val w = zoneRight - zoneLeft
                val h = zoneBottom - zoneTop
                val nextLeft = min(max(zoneLeft + dx, 0f), 1f - w)
                val nextTop = min(max(zoneTop + dy, 0f), 1f - h)
                zoneLeft = nextLeft
                zoneRight = nextLeft + w
                zoneTop = nextTop
                zoneBottom = nextTop + h
            }
            Handle.LEFT -> zoneLeft = min(max(zoneLeft + dx, 0f), zoneRight - minSpan)
            Handle.RIGHT -> zoneRight = max(min(zoneRight + dx, 1f), zoneLeft + minSpan)
            Handle.TOP -> zoneTop = min(max(zoneTop + dy, 0f), zoneBottom - minSpan)
            Handle.BOTTOM -> zoneBottom = max(min(zoneBottom + dy, 1f), zoneTop + minSpan)
            Handle.NW -> {
                zoneLeft = min(max(zoneLeft + dx, 0f), zoneRight - minSpan)
                zoneTop = min(max(zoneTop + dy, 0f), zoneBottom - minSpan)
            }
            Handle.NE -> {
                zoneRight = max(min(zoneRight + dx, 1f), zoneLeft + minSpan)
                zoneTop = min(max(zoneTop + dy, 0f), zoneBottom - minSpan)
            }
            Handle.SW -> {
                zoneLeft = min(max(zoneLeft + dx, 0f), zoneRight - minSpan)
                zoneBottom = max(min(zoneBottom + dy, 1f), zoneTop + minSpan)
            }
            Handle.SE -> {
                zoneRight = max(min(zoneRight + dx, 1f), zoneLeft + minSpan)
                zoneBottom = max(min(zoneBottom + dy, 1f), zoneTop + minSpan)
            }
            Handle.NONE -> return
        }
        invalidate()
        onZoneChanged?.invoke(zoneLeft, zoneTop, zoneRight, zoneBottom)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
