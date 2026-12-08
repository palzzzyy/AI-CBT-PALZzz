package com.wabot.ai

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** Pembantu tampilan: warna, drawable, dan komponen UI. Tidak berisi logika bot. */
object Ui {
    val BG get() = Theme.cur.bg
    val BG2 get() = Theme.cur.bg2
    val CARD get() = Theme.cur.card
    val BORDER get() = Theme.cur.border
    val PRIMARY get() = Theme.accent ?: Theme.cur.primary
    val SECONDARY get() = Theme.accent?.let { lighten(it) } ?: Theme.cur.secondary
    val ACCENT get() = SECONDARY
    val TEXT get() = Theme.cur.text
    val TEXT2 get() = Theme.cur.text2
    val HINT get() = Theme.cur.text2
    val ON get() = Theme.accent?.let { if (Color.luminance(it) > 0.5f) Color.BLACK else Color.WHITE } ?: Theme.cur.on

    private fun lighten(c: Int): Int {
        fun m(x: Int) = (x + (255 - x) * 0.25f).toInt()
        return Color.rgb(m(Color.red(c)), m(Color.green(c)), m(Color.blue(c)))
    }
    val OK get() = Color.parseColor(if (Theme.cur.light) "#12703A" else "#22C55E")
    val ERR get() = Color.parseColor(if (Theme.cur.light) "#B91C1C" else "#FF5C5C")

    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()
    fun dpf(c: Context, v: Float): Float = v * c.resources.displayMetrics.density

    fun tint(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    private fun themed(c: Context, a: Int, b: Int, radiusDp: Int, stroke: Int, strokeDp: Int): Drawable =
        ThemeDrawable(Theme.cur, a, b, stroke, dpf(c, strokeDp.toFloat()), dpf(c, radiusDp.toFloat()), c.resources.displayMetrics.density)

    fun round(c: Context, fill: Int, radiusDp: Int, stroke: Int = 0, strokeDp: Int = 1): Drawable =
        themed(c, fill, fill, radiusDp, stroke, strokeDp)

    fun gradient(c: Context, a: Int, b: Int, radiusDp: Int): Drawable = themed(c, a, b, radiusDp, 0, 1)

    fun ripple(c: Context, content: Drawable, radiusDp: Int): Drawable =
        RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#33FFFFFF")),
            content,
            GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dpf(c, radiusDp * Theme.cur.rf) }
        )

    /** Latar input: border tipis, berubah ungu saat fokus. */
    fun inputBg(c: Context): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), round(c, BG2, 14, PRIMARY, 2))
        addState(intArrayOf(), round(c, BG2, 14, BORDER, 1))
    }

    fun text(c: Context, s: String, sp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            textSize = sp
            setTextColor(color)
            typeface = Theme.cur.face(if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

    /** Paksa font pixel pada semua teks (termasuk input). Tag "keep" dilewati. */
    fun applyFont(v: View) {
        if (!Theme.cur.usesPixel || v.tag == "keep") return
        if (v is TextView) v.typeface = Theme.cur.face(v.typeface?.style ?: 0)
        if (v is ViewGroup) for (i in 0 until v.childCount) applyFont(v.getChildAt(i))
    }

    fun pill(c: Context, s: String, color: Int): TextView =
        text(c, s, 11f, color, true).apply {
            setPadding(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4))
            letterSpacing = 0.06f
            background = round(c, tint(color, 0x26), 20)
        }

    fun setPill(c: Context, tv: TextView, s: String, color: Int) {
        tv.text = s
        tv.setTextColor(color)
        tv.background = round(c, tint(color, 0x26), 20)
    }

    fun card(c: Context): LinearLayout =
        LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = round(c, CARD, 20, BORDER, 1)
            setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16))
            elevation = dpf(c, 3f)
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(c, 14) }
        }

    /** Animasi kecil: tombol sedikit mengecil saat ditekan. Klik tetap diteruskan. */
    @SuppressLint("ClickableViewAccessibility")
    fun pressable(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
    }

    fun button(
        c: Context, label: String, bg: Drawable, textColor: Int,
        heightDp: Int = 52, onClick: () -> Unit
    ): TextView =
        TextView(c).apply {
            text = label
            setTextColor(textColor)
            textSize = 15f
            typeface = Theme.cur.face(Typeface.BOLD)
            gravity = Gravity.CENTER
            background = ripple(c, bg, 16)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            pressable(this)
            layoutParams = LinearLayout.LayoutParams(MATCH, dp(c, heightDp)).apply { topMargin = dp(c, 10) }
        }
}

/** Saklar bergaya neon untuk menu jendela mengambang. */
class ToggleSwitch(c: Context, private val onChange: (Boolean) -> Unit) : android.widget.FrameLayout(c) {
    private val thumb = View(c)
    var on = false
        private set

    init {
        thumb.layoutParams = LayoutParams(Ui.dp(c, 24), Ui.dp(c, 24), Gravity.CENTER_VERTICAL).apply {
            leftMargin = Ui.dp(c, 3)
        }
        addView(thumb)
        setOn(false, false)
        setOnClickListener { setOn(!on, true) }
    }

    fun setOn(v: Boolean, notify: Boolean) {
        on = v
        background = Ui.round(context, if (v) Ui.PRIMARY else Ui.BORDER, 15)
        thumb.background = Ui.round(context, if (v) Ui.ON else Ui.CARD, 12)
        thumb.animate().translationX(if (v) Ui.dpf(context, 24f) else 0f).setDuration(120).start()
        if (notify) onChange(v)
    }
}
