package com.wabot.ai

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Busur indikator (RAM / baterai) dengan skala tick. */
class GaugeView(c: Context) : View(c) {
    private var pct = 0f
    private var main = ""
    private var sub = ""
    var accent: Int = Ui.PRIMARY

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    fun show(percent: Float, mainText: String, subText: String) {
        pct = percent.coerceIn(0f, 100f)
        main = mainText
        sub = subText
        invalidate()
    }

    override fun onDraw(cv: Canvas) {
        val s = minOf(width, height).toFloat()
        if (s <= 0f) return
        val ox = (width - s) / 2f
        val sw = s * 0.10f
        val inset = sw * 1.4f
        val r = RectF(ox + inset, inset, ox + s - inset, s - inset)
        track.strokeWidth = sw
        track.color = Ui.BORDER
        arc.strokeWidth = sw
        arc.color = accent
        cv.drawArc(r, 135f, 270f, false, track)
        cv.drawArc(r, 135f, 270f * pct / 100f, false, arc)

        // skala tick di sisi luar busur
        tick.color = Ui.TEXT2
        val cx = ox + s / 2f
        val cy = s / 2f
        val rOut = s / 2f - 1f
        val rIn = rOut - s * 0.035f
        for (i in 0..20) {
            val a = Math.toRadians((135.0 + 270.0 * i / 20.0))
            cv.drawLine(
                cx + (rIn * cos(a)).toFloat(), cy + (rIn * sin(a)).toFloat(),
                cx + (rOut * cos(a)).toFloat(), cy + (rOut * sin(a)).toFloat(), tick
            )
        }

        txt.color = Ui.TEXT
        txt.textSize = s * 0.20f
        cv.drawText(main, cx, cy + txt.textSize * 0.15f, txt)
        txt.color = Ui.TEXT2
        txt.textSize = s * 0.085f
        cv.drawText(sub, cx, cy + s * 0.20f, txt)
    }
}

/** Grafik garis dua seri (0..100) dengan garis bantu putus-putus. */
class LineChartView(c: Context) : View(c) {
    private var a: List<Float> = emptyList()
    private var b: List<Float> = emptyList()
    var colorA: Int = Ui.PRIMARY
    var colorB: Int = Ui.SECONDARY

    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f; pathEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun show(seriesA: List<Float>, seriesB: List<Float>) {
        a = seriesA
        b = seriesB
        invalidate()
    }

    private fun path(d: List<Float>, w: Float, h: Float, close: Boolean): Path {
        val p = Path()
        val n = d.size
        for (i in 0 until n) {
            val x = if (n == 1) 0f else w * i / (n - 1)
            val y = h - h * d[i].coerceIn(0f, 100f) / 100f
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        if (close && n > 1) { p.lineTo(w, h); p.lineTo(0f, h); p.close() }
        return p
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        grid.color = Ui.BORDER
        for (i in 0..4) cv.drawLine(0f, h * i / 4f, w, h * i / 4f, grid)
        if (a.size > 1) {
            fill.color = Ui.tint(colorA, 0x33)
            cv.drawPath(path(a, w, h, true), fill)
            line.color = colorA
            cv.drawPath(path(a, w, h, false), line)
        }
        if (b.size > 1) {
            line.color = colorB
            cv.drawPath(path(b, w, h, false), line)
        }
    }
}

/** Titik bidik di tengah layar. shape: 0 silang, 1 lingkaran, 2 panah, 3 titik. */
class CrosshairView(c: Context, private val shape: Int, private val color: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    private fun drawShape(cv: Canvas, cx: Float, cy: Float, r: Float, col: Int, sw: Float) {
        p.color = col
        p.strokeWidth = sw
        p.style = Paint.Style.STROKE
        val gap = r * 0.22f
        when (shape) {
            0 -> {
                cv.drawLine(cx - r, cy, cx - gap, cy, p); cv.drawLine(cx + gap, cy, cx + r, cy, p)
                cv.drawLine(cx, cy - r, cx, cy - gap, p); cv.drawLine(cx, cy + gap, cx, cy + r, p)
                p.style = Paint.Style.FILL
                cv.drawCircle(cx, cy, sw * 0.6f, p)
            }
            1 -> {
                cv.drawCircle(cx, cy, r * 0.6f, p)
                p.style = Paint.Style.FILL
                cv.drawCircle(cx, cy, sw * 0.8f, p)
            }
            2 -> {
                val path = Path()
                path.moveTo(cx - r * 0.6f, cy + r * 0.4f)
                path.lineTo(cx, cy - r * 0.5f)
                path.lineTo(cx + r * 0.6f, cy + r * 0.4f)
                cv.drawPath(path, p)
            }
            else -> {
                p.style = Paint.Style.FILL
                cv.drawCircle(cx, cy, r * 0.16f + sw * 0.4f, p)
            }
        }
    }

    override fun onDraw(cv: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - 4f
        drawShape(cv, cx, cy, r, 0xCC000000.toInt(), 8f) // garis tepi gelap supaya terlihat di latar terang
        drawShape(cv, cx, cy, r, color, 4f)
    }
}
