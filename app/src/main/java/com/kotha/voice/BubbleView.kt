package com.kotha.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The floating control.
 *  IDLE        round mic button
 *  RECORDING   pill, same height as the button:  ( ✕  ● ▂▅▇▅▂ 0:07  ✓ )
 *  PROCESSING  ( ✕   ◌ লিখছি… )
 *  DONE        ( ✓  কপি হয়েছে · পেস্ট করুন )
 *  HIDDEN      a thin strip on the screen edge, invisible by default; tap it to bring the mic back
 */
class BubbleView(context: Context) : View(context) {

    enum class State { IDLE, RECORDING, PROCESSING, DONE, HIDDEN }
    enum class Hit { MAIN, LEFT, MIDDLE, RIGHT }

    var state: State = State.IDLE
        set(value) {
            field = value
            if (value == State.RECORDING) {
                history.fill(0f)
                startTime = SystemClock.uptimeMillis()
            }
            requestLayout()
            invalidate()
        }

    var levelProvider: (() -> Float)? = null
    var doneMessage: String = ""
    var doneSuccess: Boolean = true
    /** Which screen edge the hidden strip sits on. */
    var hiddenOnRight = true
    /** 0..1 visibility of the hidden strip's little handle. */
    var hiddenHandleAlpha = 0f

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private fun dpi(v: Int) = (v * density).toInt()

    var bubbleSizePx: Int = dpi(52)
        set(value) { field = value; requestLayout(); invalidate() }

    val pad = dpi(5)
    // The pill is deliberately small: a bit shorter than the round button and narrow.
    private val pillH get() = max(dpi(36), (bubbleSizePx * 0.76f).toInt())
    private val pillW get() = max(dpi(150), (pillH * 4.1f).toInt())
    private val stripW = dpi(30)

    fun windowWidth() = when (state) {
        State.IDLE -> bubbleSizePx + pad * 2
        State.HIDDEN -> stripW
        else -> pillW + pad * 2
    }
    fun windowHeight() = when (state) {
        State.IDLE -> bubbleSizePx + pad * 2
        State.HIDDEN -> (bubbleSizePx * 1.5f).toInt() + pad * 2
        else -> pillH + pad * 2
    }

    private var startTime = 0L
    private val history = FloatArray(48)
    private var lastPush = 0L

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 0, 0, 0) }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val timerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 255, 255)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }
    private val rect = RectF()
    private val path = Path()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(windowWidth(), windowHeight())
    }

    fun hit(x: Float): Hit {
        if (state == State.IDLE || state == State.HIDDEN) return Hit.MAIN
        return when {
            x < pad + pillH -> Hit.LEFT
            x > width - pad - pillH -> Hit.RIGHT
            else -> Hit.MIDDLE
        }
    }

    override fun onDraw(canvas: Canvas) {
        when (state) {
            State.IDLE -> drawIdle(canvas)
            State.HIDDEN -> drawHidden(canvas)
            else -> drawPill(canvas)
        }
    }

    // ---------------------------------------------------------------- idle / hidden

    private fun drawIdle(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = bubbleSizePx / 2f
        canvas.drawCircle(cx, cy + dp(1.5f), r, shadow)
        fill.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, ACCENT_1, ACCENT_2, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, fill)
        fill.shader = null
        stroke.color = Color.argb(55, 255, 255, 255)
        stroke.strokeWidth = dp(1f)
        canvas.drawCircle(cx, cy, r - dp(0.5f), stroke)
        drawMic(canvas, cx, cy, r)
    }

    /** A small tab peeking out of the screen edge. The whole strip around it is tappable. */
    private fun drawHidden(canvas: Canvas) {
        val a = (255 * hiddenHandleAlpha.coerceIn(0.15f, 1f)).toInt()
        val w = dp(13f)
        val h = bubbleSizePx * 0.85f
        val top = (height - h) / 2f
        val r = w
        // Draw a capsule that is wider than the tab and let the screen edge cut it in half.
        val left = if (hiddenOnRight) width - w else -w
        val right = if (hiddenOnRight) width + w else w
        rect.set(left, top, right, top + h)
        fill.shader = LinearGradient(0f, top, 0f, top + h, ACCENT_1, ACCENT_2, Shader.TileMode.CLAMP)
        fill.alpha = a
        canvas.drawRoundRect(rect, r, r, fill)
        fill.shader = null
        // tiny mic dot so it reads as "Voxa"
        val cx = if (hiddenOnRight) width - w / 2f else w / 2f
        icon.style = Paint.Style.FILL
        icon.alpha = (a * 1.4f).toInt().coerceAtMost(255)
        val mw = dp(2.2f)
        rect.set(cx - mw, height / 2f - dp(6f), cx + mw, height / 2f + dp(2f))
        canvas.drawRoundRect(rect, mw, mw, icon)
        icon.style = Paint.Style.STROKE
        icon.strokeWidth = dp(1.4f)
        canvas.drawLine(cx, height / 2f + dp(4f), cx, height / 2f + dp(6.5f), icon)
        icon.alpha = 255
        fill.alpha = 255
    }

    private fun drawMic(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val w = r * 0.21f
        icon.style = Paint.Style.FILL
        rect.set(cx - w, cy - r * 0.44f, cx + w, cy + r * 0.08f)
        canvas.drawRoundRect(rect, w, w, icon)
        icon.style = Paint.Style.STROKE
        icon.strokeWidth = max(dp(1.8f), r * 0.085f)
        val cw = r * 0.36f
        rect.set(cx - cw, cy - r * 0.29f, cx + cw, cy + r * 0.25f)
        canvas.drawArc(rect, 15f, 150f, false, icon)
        canvas.drawLine(cx, cy + r * 0.26f, cx, cy + r * 0.42f, icon)
        canvas.drawLine(cx - r * 0.15f, cy + r * 0.42f, cx + r * 0.15f, cy + r * 0.42f, icon)
    }

    // ---------------------------------------------------------------- pill

    private fun drawPill(canvas: Canvas) {
        val left = pad.toFloat()
        val top = pad.toFloat()
        val right = width - pad.toFloat()
        val bottom = height - pad.toFloat()
        val h = bottom - top
        val cy = (top + bottom) / 2f
        val radius = h / 2f

        rect.set(left, top + dp(1.5f), right, bottom + dp(1.5f))
        canvas.drawRoundRect(rect, radius, radius, shadow)
        rect.set(left, top, right, bottom)
        fill.shader = null
        fill.color = PILL_BG
        canvas.drawRoundRect(rect, radius, radius, fill)
        stroke.color = Color.argb(38, 255, 255, 255)
        stroke.strokeWidth = dp(1f)
        canvas.drawRoundRect(rect, radius, radius, stroke)

        val btnR = h / 2f - dp(4f)
        val leftCx = left + h / 2f
        val rightCx = right - h / 2f
        val now = SystemClock.uptimeMillis()
        val scale = (h / dp(40f)).coerceIn(0.85f, 1.25f)
        textPaint.textSize = dp(12f) * scale
        timerPaint.textSize = dp(10f) * scale

        when (state) {
            State.RECORDING -> {
                drawCancel(canvas, leftCx, cy, btnR)
                drawConfirm(canvas, rightCx, cy, btnR)
                val timerRight = rightCx - btnR - dp(6f)
                val secs = (now - startTime) / 1000
                canvas.drawText(String.format("%d:%02d", secs / 60, secs % 60), timerRight, cy + timerPaint.textSize * 0.35f, timerPaint)

                val areaStart = leftCx + btnR + dp(7f)
                val pulse = 0.55f + 0.45f * ((sin(now / 250.0) + 1) / 2).toFloat()
                fill.color = Color.argb((255 * pulse).toInt(), 244, 63, 94)
                canvas.drawCircle(areaStart + dp(2.5f), cy, dp(2.5f), fill)

                val level = levelProvider?.invoke() ?: 0f
                if (now - lastPush >= 55) {
                    System.arraycopy(history, 1, history, 0, history.size - 1)
                    history[history.size - 1] = sqrt(level.coerceIn(0f, 1f))
                    lastPush = now
                }
                val barsStart = areaStart + dp(10f)
                val barsEnd = timerRight - timerPaint.measureText("0:00") - dp(6f)
                val step = dp(4f)
                val count = min(history.size, ((barsEnd - barsStart) / step).toInt()).coerceAtLeast(0)
                icon.style = Paint.Style.STROKE
                icon.strokeWidth = dp(2f)
                for (i in 0 until count) {
                    val v = history[history.size - count + i]
                    val bh = max(dp(2f), v * h * 0.55f)
                    val x = barsStart + i * step
                    icon.alpha = (110 + 145 * v).toInt().coerceAtMost(255)
                    canvas.drawLine(x, cy - bh / 2f, x, cy + bh / 2f, icon)
                }
                icon.alpha = 255
                postInvalidateOnAnimation()
            }
            State.PROCESSING -> {
                drawCancel(canvas, leftCx, cy, btnR)
                val a = dp(6f)
                val sx = leftCx + btnR + dp(10f) + a
                icon.style = Paint.Style.STROKE
                icon.strokeWidth = dp(2.4f)
                icon.color = ACCENT_2
                rect.set(sx - a, cy - a, sx + a, cy + a)
                canvas.drawArc(rect, (now % 900L) / 900f * 360f, 270f, false, icon)
                icon.color = Color.WHITE
                textPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(L.t("লিখছি…", "Writing…"), sx + a + dp(8f), cy + textPaint.textSize * 0.36f, textPaint)
                postInvalidateOnAnimation()
            }
            State.DONE -> {
                fill.color = if (doneSuccess) OK_GREEN else WARN_AMBER
                canvas.drawCircle(leftCx, cy, btnR, fill)
                if (doneSuccess) drawCheck(canvas, leftCx, cy, btnR, Color.parseColor("#062E1F"))
                else {
                    textPaint.textAlign = Paint.Align.CENTER
                    textPaint.color = Color.parseColor("#3A2600")
                    canvas.drawText("!", leftCx, cy + textPaint.textSize * 0.36f, textPaint)
                    textPaint.color = Color.WHITE
                }
                textPaint.textAlign = Paint.Align.LEFT
                val tx = leftCx + btnR + dp(8f)
                val maxW = right - tx - dp(10f)
                val base = textPaint.textSize
                var msg = doneMessage
                while (textPaint.measureText(msg) > maxW && textPaint.textSize > base * 0.8f) textPaint.textSize -= dp(0.5f)
                while (msg.length > 4 && textPaint.measureText(msg) > maxW) msg = msg.dropLast(2) + "…"
                canvas.drawText(msg, tx, cy + textPaint.textSize * 0.36f, textPaint)
            }
            else -> {}
        }
    }

    private fun drawCancel(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        fill.shader = null
        fill.color = Color.parseColor("#2E2C3D")
        canvas.drawCircle(cx, cy, r, fill)
        icon.style = Paint.Style.STROKE
        icon.strokeWidth = dp(1.8f)
        val s = r * 0.34f
        canvas.drawLine(cx - s, cy - s, cx + s, cy + s, icon)
        canvas.drawLine(cx + s, cy - s, cx - s, cy + s, icon)
    }

    private fun drawConfirm(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        fill.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, ACCENT_1, ACCENT_2, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, fill)
        fill.shader = null
        drawCheck(canvas, cx, cy, r, Color.WHITE)
    }

    private fun drawCheck(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        icon.style = Paint.Style.STROKE
        icon.strokeWidth = dp(2f)
        icon.color = color
        val s = r * 0.42f
        path.reset()
        path.moveTo(cx - s, cy + s * 0.05f)
        path.lineTo(cx - s * 0.25f, cy + s * 0.75f)
        path.lineTo(cx + s, cy - s * 0.65f)
        canvas.drawPath(path, icon)
        icon.color = Color.WHITE
    }

    companion object {
        val ACCENT_1 = Color.parseColor("#7C5CFF")
        val ACCENT_2 = Color.parseColor("#4F8BFF")
        val PILL_BG = Color.parseColor("#B3181722") // see-through dark
        val OK_GREEN = Color.parseColor("#34D399")
        val WARN_AMBER = Color.parseColor("#FBBF24")
    }
}
