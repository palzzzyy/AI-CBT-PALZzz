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
    val BG = Color.parseColor("#0B0F19")
    val BG2 = Color.parseColor("#111827")
    val CARD = Color.parseColor("#182235")
    val BORDER = Color.parseColor("#26324A")
    val PRIMARY = Color.parseColor("#7C5CFC")
    val SECONDARY = Color.parseColor("#22D3EE")
    val ACCENT = Color.parseColor("#A78BFA")
    val TEXT = Color.parseColor("#F8FAFC")
    val TEXT2 = Color.parseColor("#94A3B8")
    val HINT = Color.parseColor("#64748B")
    val OK = Color.parseColor("#22C55E")
    val ERR = Color.parseColor("#EF4444")

    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()
    fun dpf(c: Context, v: Float): Float = v * c.resources.displayMetrics.density

    fun tint(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    fun round(c: Context, fill: Int, radiusDp: Int, stroke: Int = 0, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(c, radiusDp.toFloat())
            setColor(fill)
            if (stroke != 0) setStroke(dp(c, strokeDp), stroke)
        }

    fun gradient(c: Context, a: Int, b: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(a, b)).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(c, radiusDp.toFloat())
        }

    fun ripple(c: Context, content: Drawable, radiusDp: Int): Drawable =
        RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#33FFFFFF")),
            content,
            round(c, Color.WHITE, radiusDp)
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
            typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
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
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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
        background = Ui.round(context, if (v) Color.parseColor("#0EA5E9") else Color.parseColor("#2A2F3E"), 15)
        thumb.background = Ui.round(context, if (v) Color.WHITE else Color.parseColor("#D1D5DB"), 12)
        thumb.animate().translationX(if (v) Ui.dpf(context, 24f) else 0f).setDuration(120).start()
        if (notify) onChange(v)
    }
}
