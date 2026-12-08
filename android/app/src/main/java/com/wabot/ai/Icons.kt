package com.wabot.ai

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.widget.ImageView
import kotlin.math.cos
import kotlin.math.sin

/** Ikon garis sederhana (tanpa emoji), digambar di kisi 24x24. */
class IconDrawable(private val kind: Int, private val color: Int) : Drawable() {
    companion object {
        const val MENU = 0; const val GEAR = 1; const val HOME = 2; const val CHIP = 3; const val PHONE = 4
        const val CUBE = 5; const val USER = 6; const val CHEVRON = 7; const val SCAN = 8

        fun view(c: Context, kind: Int, color: Int, sizeDp: Int): ImageView = ImageView(c).apply {
            setImageDrawable(IconDrawable(kind, color))
            layoutParams = android.widget.LinearLayout.LayoutParams(Ui.dp(c, sizeDp), Ui.dp(c, sizeDp))
        }
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    override fun draw(c: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        if (s <= 0f) return
        c.save()
        c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f)
        c.scale(s, s)
        p.color = color
        when (kind) {
            MENU -> { c.drawLine(4f, 6f, 20f, 6f, p); c.drawLine(4f, 12f, 20f, 12f, p); c.drawLine(4f, 18f, 20f, 18f, p) }
            GEAR -> {
                c.drawCircle(12f, 12f, 3f, p); c.drawCircle(12f, 12f, 7f, p)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
                    c.drawLine(12f + ca * 7f, 12f + sa * 7f, 12f + ca * 10f, 12f + sa * 10f, p)
                }
            }
            HOME -> {
                c.drawPath(Path().apply { moveTo(4f, 11f); lineTo(12f, 4f); lineTo(20f, 11f) }, p)
                c.drawPath(Path().apply { moveTo(6f, 10f); lineTo(6f, 20f); lineTo(18f, 20f); lineTo(18f, 10f) }, p)
            }
            CHIP -> {
                c.drawRect(7f, 7f, 17f, 17f, p); c.drawRect(10.5f, 10.5f, 13.5f, 13.5f, p)
                for (x in floatArrayOf(10f, 14f)) { c.drawLine(x, 3.5f, x, 7f, p); c.drawLine(x, 17f, x, 20.5f, p) }
                for (y in floatArrayOf(10f, 14f)) { c.drawLine(3.5f, y, 7f, y, p); c.drawLine(17f, y, 20.5f, y, p) }
            }
            PHONE -> { c.drawRoundRect(RectF(7f, 3f, 17f, 21f), 2.5f, 2.5f, p); c.drawLine(10.5f, 18f, 13.5f, 18f, p) }
            CUBE -> {
                c.drawPath(Path().apply {
                    moveTo(12f, 3f); lineTo(20f, 7.5f); lineTo(20f, 16.5f); lineTo(12f, 21f); lineTo(4f, 16.5f); lineTo(4f, 7.5f); close()
                }, p)
                c.drawLine(12f, 12f, 4f, 7.5f, p); c.drawLine(12f, 12f, 20f, 7.5f, p); c.drawLine(12f, 12f, 12f, 21f, p)
            }
            USER -> {
                c.drawCircle(12f, 8f, 3.6f, p)
                c.drawPath(Path().apply { moveTo(5f, 20f); quadTo(5f, 14f, 12f, 14f); quadTo(19f, 14f, 19f, 20f) }, p)
            }
            CHEVRON -> c.drawPath(Path().apply { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }, p)
            SCAN -> {
                c.drawPath(Path().apply { moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f) }, p)
                c.drawPath(Path().apply { moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f) }, p)
                c.drawPath(Path().apply { moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f) }, p)
                c.drawPath(Path().apply { moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f) }, p)
                c.drawCircle(12f, 12f, 2f, p)
            }
        }
        c.restore()
    }

    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
