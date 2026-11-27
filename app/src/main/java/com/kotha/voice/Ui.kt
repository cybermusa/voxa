package com.kotha.voice

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.sin

/** Colors of the app: warm, light and calm, with the Voxa violet as accent. */
object C {
    val BG = Color.parseColor("#F6F3EE")
    val SURFACE = Color.WHITE
    val SURFACE2 = Color.parseColor("#F1EDE6")
    val STROKE = Color.parseColor("#E9E3D9")
    val TEXT = Color.parseColor("#1B1916")
    val SUB = Color.parseColor("#6E675C")
    val MUTED = Color.parseColor("#A39C90")
    val ACC1 = Color.parseColor("#6D4CFF")
    val ACC2 = Color.parseColor("#4F8BFF")
    val ACC_SOFT = Color.parseColor("#EEEAFF")
    val OK = Color.parseColor("#15803D")
    val OK_SOFT = Color.parseColor("#E6F5EB")
    val WARN = Color.parseColor("#B45309")
    val WARN_SOFT = Color.parseColor("#FCF1DF")
    val RED = Color.parseColor("#DC2626")
}

/** Small set of line icons drawn in code, so they are crisp at any size. */
class IconView(context: Context, var kind: Kind, var color: Int) : View(context) {
    enum class Kind {
        HOME, HISTORY, SETTINGS, MIC, EYE_OFF, GLOBE, SPARKLE, KEY, SHIELD, HELP, TILE, COPY, TRASH,
        RETRY, CHEVRON, BACK, PALETTE, INFO, BOLT, CHECK, CLOCK, WORDS, PEN
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val r = RectF()
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) / 24f
        canvas.save()
        canvas.translate((width - 24 * s) / 2f, (height - 24 * s) / 2f)
        canvas.scale(s, s)
        p.color = color
        p.strokeWidth = 1.8f
        p.style = Paint.Style.STROKE
        when (kind) {
            Kind.HOME -> {
                path.reset(); path.moveTo(3.5f, 11f); path.lineTo(12f, 4f); path.lineTo(20.5f, 11f); canvas.drawPath(path, p)
                path.reset(); path.moveTo(6f, 9.5f); path.lineTo(6f, 19.5f); path.lineTo(18f, 19.5f); path.lineTo(18f, 9.5f); canvas.drawPath(path, p)
                path.reset(); path.moveTo(10f, 19.5f); path.lineTo(10f, 14.5f); path.lineTo(14f, 14.5f); path.lineTo(14f, 19.5f); canvas.drawPath(path, p)
            }
            Kind.HISTORY, Kind.CLOCK -> {
                canvas.drawCircle(12f, 12f, 8.5f, p)
                path.reset(); path.moveTo(12f, 7.5f); path.lineTo(12f, 12f); path.lineTo(15f, 14f); canvas.drawPath(path, p)
            }
            Kind.SETTINGS -> {
                canvas.drawCircle(12f, 12f, 3f, p)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    canvas.drawLine(12 + 6.2f * cos(a).toFloat(), 12 + 6.2f * sin(a).toFloat(),
                        12 + 8.6f * cos(a).toFloat(), 12 + 8.6f * sin(a).toFloat(), p)
                }
                canvas.drawCircle(12f, 12f, 6.2f, p)
            }
            Kind.MIC -> {
                r.set(9f, 3.5f, 15f, 14f); canvas.drawRoundRect(r, 3f, 3f, p)
                r.set(5.5f, 6f, 18.5f, 17f); canvas.drawArc(r, 10f, 160f, false, p)
                canvas.drawLine(12f, 17f, 12f, 20.5f, p); canvas.drawLine(9f, 20.5f, 15f, 20.5f, p)
            }
            Kind.EYE_OFF -> {
                path.reset(); path.moveTo(2.5f, 12f); path.quadTo(12f, 3f, 21.5f, 12f); path.quadTo(12f, 21f, 2.5f, 12f); canvas.drawPath(path, p)
                canvas.drawCircle(12f, 12f, 2.8f, p)
                canvas.drawLine(4f, 4f, 20f, 20f, p)
            }
            Kind.GLOBE -> {
                canvas.drawCircle(12f, 12f, 8.5f, p)
                r.set(8f, 3.5f, 16f, 20.5f); canvas.drawOval(r, p)
                canvas.drawLine(3.5f, 12f, 20.5f, 12f, p)
            }
            Kind.SPARKLE -> {
                path.reset()
                path.moveTo(12f, 3f); path.quadTo(13f, 11f, 21f, 12f); path.quadTo(13f, 13f, 12f, 21f)
                path.quadTo(11f, 13f, 3f, 12f); path.quadTo(11f, 11f, 12f, 3f); canvas.drawPath(path, p)
            }
            Kind.KEY -> {
                canvas.drawCircle(8f, 12f, 4f, p)
                canvas.drawLine(12f, 12f, 21f, 12f, p)
                canvas.drawLine(17f, 12f, 17f, 15f, p); canvas.drawLine(20f, 12f, 20f, 14.5f, p)
            }
            Kind.SHIELD -> {
                path.reset(); path.moveTo(12f, 3f); path.lineTo(19.5f, 6f); path.lineTo(19.5f, 11.5f)
                path.quadTo(19.5f, 18f, 12f, 21f); path.quadTo(4.5f, 18f, 4.5f, 11.5f); path.lineTo(4.5f, 6f); path.close()
                canvas.drawPath(path, p)
                path.reset(); path.moveTo(8.8f, 12f); path.lineTo(11f, 14.2f); path.lineTo(15.3f, 9.8f); canvas.drawPath(path, p)
            }
            Kind.HELP -> {
                canvas.drawCircle(12f, 12f, 8.5f, p)
                path.reset(); path.moveTo(9.6f, 9.6f); path.quadTo(9.8f, 7.2f, 12f, 7.2f); path.quadTo(14.4f, 7.2f, 14.4f, 9.4f)
                path.quadTo(14.4f, 11f, 12f, 12f); path.lineTo(12f, 13.4f); canvas.drawPath(path, p)
                p.style = Paint.Style.FILL; canvas.drawCircle(12f, 16.6f, 1.1f, p)
            }
            Kind.INFO -> {
                canvas.drawCircle(12f, 12f, 8.5f, p)
                canvas.drawLine(12f, 11f, 12f, 16.5f, p)
                p.style = Paint.Style.FILL; canvas.drawCircle(12f, 7.8f, 1.1f, p)
            }
            Kind.TILE -> {
                r.set(4f, 4f, 11f, 11f); canvas.drawRoundRect(r, 2.2f, 2.2f, p)
                r.set(13f, 4f, 20f, 11f); canvas.drawRoundRect(r, 2.2f, 2.2f, p)
                r.set(4f, 13f, 11f, 20f); canvas.drawRoundRect(r, 2.2f, 2.2f, p)
                r.set(13f, 13f, 20f, 20f); canvas.drawRoundRect(r, 2.2f, 2.2f, p)
            }
            Kind.COPY -> {
                r.set(8.5f, 8.5f, 19.5f, 19.5f); canvas.drawRoundRect(r, 2.5f, 2.5f, p)
                path.reset(); path.moveTo(15.5f, 5.5f); path.lineTo(15.5f, 5f); path.quadTo(15.5f, 4.5f, 15f, 4.5f)
                path.lineTo(5f, 4.5f); path.quadTo(4.5f, 4.5f, 4.5f, 5f); path.lineTo(4.5f, 15f); path.quadTo(4.5f, 15.5f, 5f, 15.5f)
                path.lineTo(5.5f, 15.5f); canvas.drawPath(path, p)
            }
            Kind.TRASH -> {
                canvas.drawLine(4.5f, 6.5f, 19.5f, 6.5f, p)
                path.reset(); path.moveTo(9f, 6.5f); path.lineTo(9f, 4.5f); path.lineTo(15f, 4.5f); path.lineTo(15f, 6.5f); canvas.drawPath(path, p)
                path.reset(); path.moveTo(6.5f, 6.5f); path.lineTo(7.5f, 19.5f); path.lineTo(16.5f, 19.5f); path.lineTo(17.5f, 6.5f); canvas.drawPath(path, p)
                canvas.drawLine(10.3f, 10f, 10.3f, 16f, p); canvas.drawLine(13.7f, 10f, 13.7f, 16f, p)
            }
            Kind.RETRY -> {
                r.set(4.5f, 4.5f, 19.5f, 19.5f); canvas.drawArc(r, -60f, 300f, false, p)
                path.reset(); path.moveTo(15.8f, 3.6f); path.lineTo(16.2f, 6.6f); path.lineTo(13.2f, 7f); canvas.drawPath(path, p)
            }
            Kind.CHEVRON -> { path.reset(); path.moveTo(9.5f, 6f); path.lineTo(15.5f, 12f); path.lineTo(9.5f, 18f); canvas.drawPath(path, p) }
            Kind.BACK -> {
                path.reset(); path.moveTo(11f, 5.5f); path.lineTo(4.5f, 12f); path.lineTo(11f, 18.5f); canvas.drawPath(path, p)
                canvas.drawLine(4.5f, 12f, 19.5f, 12f, p)
            }
            Kind.PALETTE -> {
                path.reset(); path.moveTo(12f, 3.5f); path.quadTo(20.5f, 3.5f, 20.5f, 11f); path.quadTo(20.5f, 15f, 16.5f, 15f)
                path.lineTo(14.5f, 15f); path.quadTo(13f, 15f, 13f, 16.5f); path.quadTo(13f, 17.5f, 13.6f, 18.2f)
                path.quadTo(14.2f, 20.5f, 12f, 20.5f); path.quadTo(3.5f, 20.5f, 3.5f, 12f); path.quadTo(3.5f, 3.5f, 12f, 3.5f)
                canvas.drawPath(path, p)
                p.style = Paint.Style.FILL
                canvas.drawCircle(8f, 11f, 1.3f, p); canvas.drawCircle(11.5f, 7.5f, 1.3f, p); canvas.drawCircle(16f, 9f, 1.3f, p)
            }
            Kind.BOLT -> {
                path.reset(); path.moveTo(13.5f, 3f); path.lineTo(5.5f, 13.5f); path.lineTo(11.5f, 13.5f); path.lineTo(10.5f, 21f)
                path.lineTo(18.5f, 10.5f); path.lineTo(12.5f, 10.5f); path.close(); canvas.drawPath(path, p)
            }
            Kind.CHECK -> { path.reset(); path.moveTo(5f, 12.5f); path.lineTo(10f, 17.5f); path.lineTo(19f, 7f); canvas.drawPath(path, p) }
            Kind.WORDS -> {
                canvas.drawLine(4.5f, 7f, 19.5f, 7f, p); canvas.drawLine(4.5f, 12f, 19.5f, 12f, p); canvas.drawLine(4.5f, 17f, 13.5f, 17f, p)
            }
            Kind.PEN -> {
                path.reset(); path.moveTo(4.5f, 19.5f); path.lineTo(5.3f, 15.5f); path.lineTo(15.5f, 5.3f); path.quadTo(17f, 3.8f, 18.5f, 5.3f)
                path.quadTo(20.2f, 7f, 18.7f, 8.5f); path.lineTo(8.5f, 18.7f); path.close(); canvas.drawPath(path, p)
            }
        }
        canvas.restore()
    }
}

/** Builders for the app's building blocks, so every screen looks consistent. */
class Ui(private val ctx: Context) {
    private val d = ctx.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    fun dpf(v: Int) = v * d

    val serifBold: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)

    fun tv(s: CharSequence, size: Float, color: Int = C.TEXT, bold: Boolean = false, serif: Boolean = false) = TextView(ctx).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = when {
            serif -> serifBold
            bold -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            else -> Typeface.DEFAULT
        }
        setLineSpacing(0f, 1.12f)
    }

    fun round(color: Int, radiusDp: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(radiusDp)
        if (stroke != null) setStroke(dp(1), stroke)
    }

    fun gradient(radiusDp: Int, colors: IntArray = intArrayOf(C.ACC1, C.ACC2), o: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR) =
        GradientDrawable(o, colors).apply { cornerRadius = dpf(radiusDp) }

    fun ripple(content: Drawable, dark: Boolean = true) =
        RippleDrawable(ColorStateList.valueOf(if (dark) Color.argb(28, 0, 0, 0) else Color.argb(60, 255, 255, 255)), content, null)

    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, top: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) }

    fun col(padH: Int = 0, padV: Int = 0) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
    }

    fun rowLayout() = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun card(pad: Int = 18, top: Int = 0) = col().apply {
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        background = round(C.SURFACE, 22, C.STROKE)
        layoutParams = lp(top = top)
    }

    fun section(s: String, action: String? = null, onAction: (() -> Unit)? = null): View {
        val r = rowLayout().apply { setPadding(dp(4), dp(26), dp(4), dp(10)) }
        r.addView(tv(s, 13f, C.SUB, bold = true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        if (action != null) r.addView(tv(action, 13f, C.ACC1, bold = true).apply { setOnClickListener { onAction?.invoke() } })
        return r
    }

    fun icon(kind: IconView.Kind, color: Int, sizeDp: Int) = IconView(ctx, kind, color).apply {
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    fun iconBadge(kind: IconView.Kind, tint: Int = C.ACC1, bg: Int = C.ACC_SOFT, sizeDp: Int = 38): View {
        val f = android.widget.FrameLayout(ctx).apply {
            background = round(bg, 12)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }
        f.addView(IconView(ctx, kind, tint), android.widget.FrameLayout.LayoutParams(dp(sizeDp * 11 / 20), dp(sizeDp * 11 / 20), Gravity.CENTER))
        return f
    }

    fun primary(label: String, onClick: () -> Unit) = tv(label, 15f, Color.WHITE, bold = true).apply {
        gravity = Gravity.CENTER
        background = ripple(gradient(16, o = GradientDrawable.Orientation.LEFT_RIGHT), dark = false)
        layoutParams = lp(h = dp(52), top = 14)
        setOnClickListener { onClick() }
    }

    fun secondary(label: String, onClick: () -> Unit) = tv(label, 15f, C.TEXT, bold = true).apply {
        gravity = Gravity.CENTER
        background = ripple(round(C.SURFACE2, 16))
        layoutParams = lp(h = dp(52), top = 12)
        setOnClickListener { onClick() }
    }

    fun smallButton(label: String, primary: Boolean, onClick: () -> Unit) = tv(label, 13f, if (primary) Color.WHITE else C.TEXT, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), 0, dp(16), 0)
        background = ripple(if (primary) gradient(100, o = GradientDrawable.Orientation.LEFT_RIGHT) else round(C.SURFACE2, 100), dark = !primary)
        layoutParams = LinearLayout.LayoutParams(-2, dp(36))
        setOnClickListener { onClick() }
    }

    fun twoButtons(a: View, b: View) = rowLayout().apply {
        setPadding(0, dp(14), 0, 0)
        layoutParams = lp()
        a.layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(6) }
        b.layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginStart = dp(6) }
        addView(a); addView(b)
    }

    fun field(hint: String) = EditText(ctx).apply {
        this.hint = hint
        textSize = 15f
        setTextColor(C.TEXT)
        setHintTextColor(C.MUTED)
        setSingleLine()
        background = round(C.SURFACE2, 14)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = lp()
    }

    fun divider(startDp: Int = 0) = View(ctx).apply {
        setBackgroundColor(C.STROKE)
        layoutParams = LinearLayout.LayoutParams(-1, maxOf(1, dp(1) / 2 + 1)).apply { marginStart = dp(startDp) }
    }

    /** A settings row: icon, title, value, chevron. */
    fun navRow(kind: IconView.Kind, title: String, value: String, onClick: () -> Unit): View {
        val r = rowLayout().apply {
            setPadding(dp(14), dp(13), dp(12), dp(13))
            background = ripple(round(Color.TRANSPARENT, 16))
            setOnClickListener { onClick() }
        }
        r.addView(iconBadge(kind, sizeDp = 36))
        val texts = col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14); marginEnd = dp(8) } }
        texts.addView(tv(title, 15.5f, C.TEXT, bold = true))
        if (value.isNotBlank()) texts.addView(tv(value, 13f, C.SUB).apply { setPadding(0, dp(1), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        r.addView(texts)
        r.addView(icon(IconView.Kind.CHEVRON, C.MUTED, 18))
        return r
    }

    fun group(vararg rows: View): View {
        val c = col().apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = round(C.SURFACE, 22, C.STROKE)
            layoutParams = lp()
        }
        rows.forEachIndexed { i, v ->
            if (i > 0) c.addView(divider(64))
            c.addView(v)
        }
        return c
    }

    fun switchRow(title: String, sub: String, checked: Boolean, first: Boolean = false, onChange: (Boolean) -> Unit): View {
        val r = rowLayout().apply { setPadding(0, if (first) 0 else dp(18), 0, 0) }
        val texts = col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(14) } }
        texts.addView(tv(title, 15.5f, C.TEXT, bold = true))
        if (sub.isNotBlank()) texts.addView(tv(sub, 13f, C.SUB).apply { setPadding(0, dp(3), 0, 0) })
        r.addView(texts)
        r.addView(Switch(ctx).apply {
            isChecked = checked
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(C.ACC1, Color.WHITE))
            trackTintList = ColorStateList(states, intArrayOf(C.ACC1, Color.parseColor("#BDB5A8")))
            setOnCheckedChangeListener { _, b -> onChange(b) }
        })
        return r
    }

    fun slider(name: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, top: Int = 18, onChange: (Int) -> Unit): View {
        val box = col().apply { setPadding(0, dp(top), 0, 0) }
        val head = rowLayout()
        head.addView(tv(name, 15f, C.TEXT, bold = true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        val label = tv(fmt(value), 13f, C.ACC1, bold = true).apply {
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = round(C.ACC_SOFT, 100)
        }
        head.addView(label)
        box.addView(head)
        box.addView(SeekBar(ctx).apply {
            this.max = max - min
            progress = value - min
            progressTintList = ColorStateList.valueOf(C.ACC1)
            thumbTintList = ColorStateList.valueOf(C.ACC1)
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#D9D3C8"))
            setPadding(dp(2), dp(12), dp(2), dp(4))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    label.text = fmt(p + min)
                    if (fromUser) onChange(p + min)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        return box
    }

    /** Pill-shaped segmented control. */
    fun segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val bar = rowLayout().apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = round(C.SURFACE2, 100)
            layoutParams = lp()
        }
        val items = mutableListOf<TextView>()
        fun paint(sel: Int) = items.forEachIndexed { i, t ->
            t.background = if (i == sel) round(C.SURFACE, 100, C.STROKE) else null
            t.setTextColor(if (i == sel) C.TEXT else C.SUB)
        }
        options.forEachIndexed { i, o ->
            val t = tv(o, 13.5f, C.SUB, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                setPadding(dp(4), 0, dp(4), 0)
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                setOnClickListener { paint(i); onSelect(i) }
            }
            items += t
            bar.addView(t)
        }
        paint(selected)
        return bar
    }

    fun watcher(onChange: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = onChange(s?.toString() ?: "")
    }

    companion object {
        private const val BN = "০১২৩৪৫৬৭৮৯"
        /** Number in Bangla digits, or plain digits when the app is in English. */
        fun bn(n: Long): String = if (L.english) n.toString() else n.toString().map { if (it.isDigit()) BN[it - '0'] else it }.joinToString("")
        fun bn(n: Int): String = bn(n.toLong())
    }
}
