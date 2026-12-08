package com.wabot.ai

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView

/**
 * Latar "kaca": isi tipis transparan + kilau di atas + garis tepi terang,
 * supaya wallpaper tetap jelas terlihat tapi kartu/tombol tetap terbaca.
 */
class GlassDrawable(
    private val tint: Int,
    private val edge: Int,
    private val strokePx: Float,
    private val maxRadiusPx: Float
) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rf = RectF()
    private var sheen: LinearGradient? = null

    override fun onBoundsChange(b: Rect) {
        sheen = LinearGradient(
            0f, b.top.toFloat(), 0f, b.top + b.height() * 0.55f,
            Color.argb(46, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
    }

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        rf.set(b)
        rf.inset(strokePx / 2f, strokePx / 2f)
        val r = minOf(maxRadiusPx, rf.height() / 2f)
        p.style = Paint.Style.FILL
        p.shader = null
        p.color = tint
        c.drawRoundRect(rf, r, r, p)
        p.shader = sheen
        c.drawRoundRect(rf, r, r, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = strokePx
        p.color = edge
        c.drawRoundRect(rf, r, r, p)
    }

    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

object Glass {
    /** Hanya kartu/tombol berlatar biasa yang dijadikan kaca; yang berwarna (aksen) tetap utuh. */
    private fun plain(d: ThemeDrawable) =
        d.fill == d.fill2 && (d.fill == Ui.CARD || d.fill == Ui.BG2 || d.fill == Ui.BG)

    /** Ubah latar kartu & tombol di bawah [v] jadi kaca. [alpha] = kepekatan isi (0-255). View ber-tag "noglass" dilewati. */
    fun apply(v: View, alpha: Int) {
        if (v.tag == "noglass") return
        val d = v.resources.displayMetrics.density
        fun glass() = GlassDrawable(Ui.tint(Ui.CARD, alpha), Ui.tint(Ui.TEXT, 0x70), 1.5f * d, 20f * d)
        when (val bg = v.background) {
            is ThemeDrawable -> if (plain(bg)) { v.background = glass(); v.elevation = 0f }
            is RippleDrawable -> {
                val c = bg.getDrawable(0)
                if (c is ThemeDrawable && plain(c)) { bg.setDrawable(0, glass()); v.elevation = 0f }
            }
        }
        // bayangan tipis agar teks terang tetap jelas di atas wallpaper terang
        if (v is TextView && v !is EditText && !Theme.cur.light && v.shadowRadius == 0f) {
            v.setShadowLayer(4f, 0f, 1f, Color.argb(150, 0, 0, 0))
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) apply(v.getChildAt(i), alpha)
    }
}
