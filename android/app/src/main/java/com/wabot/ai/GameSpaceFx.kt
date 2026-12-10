package com.wabot.ai

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Warna tema Game Space (gelap + merah kompetitif). */
object GsColor {
    val BG = Color.parseColor("#FF14151C")
    val PANEL = Color.parseColor("#FF1D1F28")
    val PANEL2 = Color.parseColor("#FF262833")
    val LINE = Color.parseColor("#FF2F3240")
    val RED = Color.parseColor("#FFE5173F")
    val RED2 = Color.parseColor("#FFFF4D6D")
    val TEXT = Color.parseColor("#FFF2F3F8")
    val TEXT2 = Color.parseColor("#FF9A9CAB")
    val LED = intArrayOf(
        0, Color.parseColor("#FFE5173F"), Color.parseColor("#FFFF4FA3"), Color.parseColor("#FFFF8A3D"),
        Color.parseColor("#FFFFD23F"), Color.parseColor("#FF3DFF7A"), Color.parseColor("#FF3DF5FF"),
        Color.parseColor("#FF3D7BFF"), Color.parseColor("#FFA94DFF")
    ) // 0 = Auto (pelangi)
}

/** Latar Game Space yang digambar kode (tanpa gambar). */
class WallpaperView(c: Context, var kind: Int, private val amoled: Boolean = false) : View(c) {
    companion object {
        val NAMES = listOf("Space", "Reactor", "Grid", "Neon", "Hex", "Circuit", "Vortex", "Matrix", "Carbon", "Aurora", "Starfield")
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = Random(kind * 7919 + 13)
        p.reset(); p.isAntiAlias = true
        val base = if (kind == 0) Color.parseColor("#FF0B1328") else Color.parseColor("#FF160A12")
        val top = if (kind == 0) Color.parseColor("#FF1A2747") else Color.parseColor("#FF2A0C18")
        if (amoled) { p.color = Color.BLACK; cv.drawRect(0f, 0f, w, h, p) }
        else {
            p.shader = LinearGradient(0f, 0f, w, h, top, base, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
            p.shader = null
        }
        val red = GsColor.RED
        when (kind) {
            0 -> { // luar angkasa + planet
                stars(cv, r, w, h, 120, Color.argb(160, 200, 215, 255))
                if (amoled) return
                p.shader = RadialGradient(w * 0.8f, h * 0.28f, h * 0.24f, Color.parseColor("#FF2C4A7A"), Color.parseColor("#FF0E1830"), Shader.TileMode.CLAMP)
                cv.drawCircle(w * 0.8f, h * 0.28f, h * 0.24f, p)
                p.shader = null
                p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = Color.argb(200, 70, 140, 255)
                cv.drawCircle(-w * 0.1f, h * 1.25f, w * 0.7f, p)
                p.color = Color.argb(60, 70, 140, 255); p.strokeWidth = 14f
                cv.drawCircle(-w * 0.1f, h * 1.25f, w * 0.7f, p)
                p.style = Paint.Style.FILL; p.color = Color.parseColor("#FF213A63")
                cv.drawCircle(w * 0.6f, h * 0.2f, h * 0.03f, p)
            }
            1 -> { // reaktor
                p.shader = RadialGradient(w / 2, h / 2, max(w, h) * 0.6f, Color.argb(150, 229, 23, 63), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w, h, p); p.shader = null
            }
            2 -> { // grid perspektif
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f
                val hz = h * 0.55f
                for (i in 0..14) { val y = hz + (h - hz) * (i / 14f) * (i / 14f); p.color = Color.argb(40 + i * 8, 229, 23, 63); cv.drawLine(0f, y, w, y, p) }
                for (i in -12..12) { p.color = Color.argb(70, 229, 23, 63); cv.drawLine(w / 2, hz, w / 2 + i * w / 8, h, p) }
            }
            3 -> { // neon V
                p.style = Paint.Style.STROKE
                for ((i, off) in listOf(-0.25f, -0.12f, 0.12f, 0.25f).withIndex()) {
                    p.strokeWidth = if (i % 2 == 0) 6f else 3f; p.color = Color.argb(150, 229, 23, 63)
                    cv.drawLine(w * (0.5f + off * 2.4f), 0f, w * (0.5f + off * 0.6f), h, p)
                }
            }
            4 -> { // heksagon
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = Color.argb(55, 229, 23, 63)
                val s = h / 9f
                var row = 0; var y = 0f
                while (y < h + s) {
                    var x = if (row % 2 == 0) 0f else s * 0.87f
                    while (x < w + s) { hex(cv, x, y, s * 0.55f); x += s * 1.74f }
                    y += s * 1.5f; row++
                }
            }
            5 -> { // sirkuit
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f
                for (i in 0 until 26) {
                    val y = r.nextFloat() * h; val x0 = r.nextFloat() * w; val len = w * (0.1f + r.nextFloat() * 0.3f)
                    p.color = Color.argb(70, 229, 23, 63); cv.drawLine(x0, y, x0 + len, y, p)
                }
                p.style = Paint.Style.FILL
                for (i in 0 until 22) {
                    val x = r.nextFloat() * w; val y = r.nextFloat() * h
                    p.color = Color.argb(70, 255, 77, 109); cv.drawCircle(x, y, 10f, p)
                    p.color = Color.argb(230, 255, 110, 130); cv.drawCircle(x, y, 4.5f, p)
                }
            }
            6 -> { // pusaran
                p.style = Paint.Style.FILL
                for (i in 0 until 160) {
                    val a = r.nextFloat() * 2 * PI; val d = abs(r.nextFloat() * r.nextFloat()) * h * 0.35f
                    p.color = Color.argb(60 + r.nextInt(150), 255, 80, 110)
                    cv.drawCircle(w * 0.55f + (cos(a) * d * 1.8f).toFloat(), h * 0.5f + (sin(a) * d * 0.6f).toFloat(), 1.5f + r.nextFloat() * 2.5f, p)
                }
            }
            7 -> { // matriks
                p.strokeWidth = 2f
                for (i in 0 until 40) {
                    val x = r.nextFloat() * w; val len = h * (0.1f + r.nextFloat() * 0.6f)
                    p.shader = LinearGradient(x, 0f, x, len, Color.TRANSPARENT, Color.argb(200, 255, 120, 140), Shader.TileMode.CLAMP)
                    cv.drawLine(x, 0f, x, len, p)
                    p.shader = null; p.color = Color.WHITE; cv.drawCircle(x, len, 2.5f, p)
                }
            }
            8 -> { // karbon
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f; p.color = Color.argb(45, 229, 23, 63)
                var x = -h
                while (x < w) { cv.drawLine(x, h, x + h, 0f, p); x += 34f }
            }
            9 -> { // aurora
                for (i in 0 until 5) {
                    val path = Path(); val baseY = h * (0.45f + i * 0.1f)
                    path.moveTo(0f, h)
                    path.lineTo(0f, baseY)
                    var x = 0f
                    while (x <= w) { path.lineTo(x, baseY + sin(x / w * 6.0 + i).toFloat() * h * 0.06f); x += 20f }
                    path.lineTo(w, h); path.close()
                    p.style = Paint.Style.FILL; p.color = Color.argb(60, 150 + i * 20, 40, 80 + i * 10)
                    cv.drawPath(path, p)
                }
            }
            else -> stars(cv, r, w, h, 220, Color.argb(200, 255, 140, 160))
        }
        // gelapkan sedikit agar teks terbaca
        p.shader = LinearGradient(0f, 0f, w * 0.5f, 0f, Color.argb(120, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        p.style = Paint.Style.FILL
        cv.drawRect(0f, 0f, w, h, p)
        p.shader = null
    }

    private fun stars(cv: Canvas, r: Random, w: Float, h: Float, n: Int, col: Int) {
        p.style = Paint.Style.FILL
        for (i in 0 until n) {
            p.color = Color.argb((Color.alpha(col) * (0.3f + r.nextFloat() * 0.7f)).toInt(), Color.red(col), Color.green(col), Color.blue(col))
            cv.drawCircle(r.nextFloat() * w, r.nextFloat() * h, 0.8f + r.nextFloat() * 2f, p)
        }
    }

    private fun hex(cv: Canvas, cx: Float, cy: Float, rad: Float) {
        val path = Path()
        for (i in 0 until 6) {
            val a = PI / 3 * i + PI / 6
            val x = cx + (rad * cos(a)).toFloat(); val y = cy + (rad * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        cv.drawPath(path, p)
    }
}

/** Animasi pembuka Game Space (dipakai bila video intro tidak ada). */
class IntroView(c: Context, private val onDone: () -> Unit) : View(c) {
    private var t = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2200
        interpolator = DecelerateInterpolator(1.2f)
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) { onDone() }
        })
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.removeAllListeners(); anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        cv.drawColor(Color.BLACK)
        val cx = w / 2; val cy = h / 2
        // gelombang cincin
        p.style = Paint.Style.STROKE
        for (i in 0 until 4) {
            val k = ((t * 1.6f) - i * 0.18f).coerceIn(0f, 1f)
            if (k <= 0f) continue
            p.strokeWidth = 4f * (1 - k) + 1f
            p.color = Color.argb((220 * (1 - k)).toInt(), 229, 23, 63)
            cv.drawCircle(cx, cy, k * max(w, h) * 0.6f, p)
        }
        // garis pindai
        val sy = h * ((t * 2f) % 1f)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, sy - 40f, 0f, sy, Color.TRANSPARENT, Color.argb(90, 229, 23, 63), Shader.TileMode.CLAMP)
        cv.drawRect(0f, sy - 40f, w, sy, p)
        p.shader = null
        // logo heksagon
        val s = min(w, h) * 0.13f * (0.6f + 0.4f * min(1f, t * 2.5f))
        val path = Path()
        for (i in 0 until 6) {
            val a = PI / 3 * i - PI / 2 + t * PI
            val x = cx + (s * cos(a)).toFloat(); val y = cy - h * 0.06f + (s * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        p.style = Paint.Style.STROKE; p.strokeWidth = 6f; p.color = GsColor.RED
        cv.drawPath(path, p)
        p.style = Paint.Style.FILL; p.color = Color.argb((120 * min(1f, t * 2)).toInt(), 229, 23, 63)
        cv.drawPath(path, p)
        // teks
        val text = "GAME SPACE"
        val shown = (text.length * min(1f, max(0f, (t - 0.25f) / 0.45f))).toInt()
        p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER; p.textSize = min(w, h) * 0.11f
        p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC); p.letterSpacing = 0.18f
        cv.drawText(text.substring(0, shown), cx, cy + h * 0.2f, p)
        p.textSize = min(w, h) * 0.035f; p.color = Color.argb((255 * max(0f, (t - 0.6f) / 0.4f)).toInt(), 229, 23, 63)
        cv.drawText("DARK ANGEL PALZzz", cx, cy + h * 0.29f, p)
        // pudar keluar
        if (t > 0.85f) { p.color = Color.argb((255 * (t - 0.85f) / 0.15f).toInt().coerceIn(0, 255), 0, 0, 0); cv.drawRect(0f, 0f, w, h, p) }
    }
}

/** Lampu tepi layar "Competitive Atmosphere" (tampilan saja, tidak menyentuh LED HP). */
class EdgeLightView(c: Context, private val effect: Int, private val colorIdx: Int) : View(c) {
    companion object { val EFFECTS = listOf("Steady", "Breathe", "Flashing", "Flow", "Rainbow", "Aurora", "Pulse") }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val start = System.currentTimeMillis()
    private val tick = object : Runnable { override fun run() { invalidate(); postDelayed(this, 40) } }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (effect != 0 || colorIdx == 0) post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    private fun hue(h: Float): Int = Color.HSVToColor(floatArrayOf((h % 360f + 360f) % 360f, 0.85f, 1f))

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val s = (System.currentTimeMillis() - start) / 1000f
        var alpha = 1f
        when (effect) {
            1 -> alpha = 0.35f + 0.65f * ((sin(s * 2.5) + 1) / 2).toFloat()
            2 -> alpha = if ((s * 4).toInt() % 2 == 0) 1f else 0.1f
            6 -> alpha = (1f - (s * 1.4f) % 1f)
        }
        val base = if (colorIdx == 0 || effect == 4) hue(s * 90f) else GsColor.LED[colorIdx.coerceIn(1, GsColor.LED.size - 1)]
        val r = RectF(6f, 6f, w - 6f, h - 6f)
        if (effect == 3 || effect == 5) {
            val c2 = if (effect == 5) hue(s * 40f + 120f) else Color.TRANSPARENT
            val ang = s * 2f
            p.shader = LinearGradient(
                w / 2 + cos(ang) * w, h / 2 + sin(ang) * h, w / 2 - cos(ang) * w, h / 2 - sin(ang) * h,
                base, c2, Shader.TileMode.MIRROR
            )
        } else p.shader = null
        for ((sw, a) in listOf(16f to 40, 9f to 90, 4f to 255)) {
            p.strokeWidth = sw
            if (p.shader == null) p.color = Color.argb((a * alpha).toInt(), Color.red(base), Color.green(base), Color.blue(base))
            else p.alpha = (a * alpha).toInt()
            cv.drawRoundRect(r, 40f, 40f, p)
        }
    }
}

/** Cincin waktu bermain (Pencapaian Game). */
class RingView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var hours = 0; var minutes = 0; var frac = 0f

    override fun onDraw(cv: Canvas) {
        val s = min(width, height).toFloat(); if (s <= 0f) return
        val cx = width / 2f; val cy = height / 2f
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.012f; p.color = GsColor.RED
        cv.drawCircle(cx, cy, s * 0.48f, p)
        p.strokeWidth = s * 0.09f; p.color = GsColor.PANEL2
        cv.drawCircle(cx, cy, s * 0.37f, p)
        p.color = GsColor.RED; p.strokeCap = Paint.Cap.ROUND
        cv.drawArc(RectF(cx - s * 0.37f, cy - s * 0.37f, cx + s * 0.37f, cy + s * 0.37f), -90f, 360f * frac.coerceIn(0f, 1f), false, p)
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(cx, cy, s * 0.32f, Color.parseColor("#FF5A0F22"), Color.parseColor("#FF2A0A14"), Shader.TileMode.CLAMP)
        cv.drawCircle(cx, cy, s * 0.32f, p); p.shader = null
        p.color = GsColor.TEXT; p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD
        p.textSize = s * 0.06f; cv.drawText("Total waktu", cx, cy - s * 0.12f, p)
        p.textSize = s * 0.17f; cv.drawText("$hours  |  $minutes", cx, cy + s * 0.07f, p)
        p.typeface = Typeface.DEFAULT
        p.textSize = s * 0.05f; cv.drawText("Jam      Menit", cx, cy + s * 0.18f, p)
    }
}

/** Saklar bergaya Game Space: jempol heksagon merah saat aktif. */
class GsSwitch(c: Context, on: Boolean, private val onChange: (Boolean) -> Unit) : View(c) {
    var on = on
        private set
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        setOnClickListener { set(!this.on, true) }
    }

    fun set(v: Boolean, notify: Boolean) { on = v; invalidate(); if (notify) onChange(v) }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cy = h / 2
        p.style = Paint.Style.FILL
        p.color = if (on) Color.parseColor("#FF3A1A24") else GsColor.PANEL2
        cv.drawRoundRect(RectF(h * 0.2f, cy - h * 0.18f, w - h * 0.2f, cy + h * 0.18f), h * 0.18f, h * 0.18f, p)
        val tx = if (on) w - h * 0.5f else h * 0.5f
        val path = Path()
        for (i in 0 until 6) {
            val a = PI / 3 * i
            val x = tx + (h * 0.38f * cos(a)).toFloat(); val y = cy + (h * 0.38f * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        p.color = if (on) GsColor.RED else Color.parseColor("#FF5A5D6B")
        cv.drawPath(path, p)
        if (on) { p.color = Color.argb(90, 229, 23, 63); cv.drawCircle(tx, cy, h * 0.5f, p) }
    }
}

/**
 * Lapisan hidup di atas wallpaper lobi: partikel bara, vignette, dan objek mengambang
 * (0 Orbit, 1 Starflight, 2 Alien, 3 Crystal; -1 = tidak ada).
 */
class FloatLayerView(c: Context, private val particles: Boolean, private val vignette: Boolean, private val floatKind: Int) : View(c) {
    companion object { val KINDS = listOf("ORBIT", "STARFLIGHT", "ALIEN", "CRYSTAL") }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t0 = System.currentTimeMillis()
    private val seeds = List(46) { floatArrayOf(Random.nextFloat(), Random.nextFloat(), 0.4f + Random.nextFloat(), Random.nextFloat()) }
    private val animated = particles || floatKind >= 0
    private val tick = object : Runnable { override fun run() { invalidate(); postDelayed(this, 33) } }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animated) post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f) return
        val s = (System.currentTimeMillis() - t0) / 1000f
        if (floatKind >= 0) drawFloat(cv, w, h, s)
        if (particles) {
            p.style = Paint.Style.FILL
            for (k in seeds) {
                val y = ((k[1] - s * 0.03f * k[2]) % 1f + 1f) % 1f * h
                val x = k[0] * w + sin(s * 0.8f + k[3] * 6f) * 18f
                val a = (110 * (0.4f + 0.6f * ((sin(s * 2f + k[3] * 9f) + 1f) / 2f))).toInt()
                p.color = Color.argb(a, 255, 70 + (k[3] * 80).toInt(), 90)
                cv.drawCircle(x, y, 1.2f + k[2] * 1.6f, p)
            }
        }
        if (vignette) {
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(w / 2, h / 2, max(w, h) * 0.65f, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(200, 0, 0, 0)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p); p.shader = null
        }
    }

    private fun drawFloat(cv: Canvas, w: Float, h: Float, s: Float) {
        val red = GsColor.RED
        // busur besar kiri bawah (dasar semua gaya)
        p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = Color.argb(170, 229, 23, 63); p.shader = null
        cv.drawCircle(-w * 0.05f, h * 1.15f, w * 0.42f, p)
        p.style = Paint.Style.FILL; p.color = Color.argb(45, 229, 23, 63)
        cv.drawCircle(-w * 0.05f, h * 1.15f, w * 0.42f, p)
        val bob = sin(s * 1.3f) * h * 0.02f
        when (floatKind) {
            0 -> { // planet dengan cincin orbit
                val cx = w * 0.82f; val cy = h * 0.2f + bob; val r = h * 0.075f
                p.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.3f, r * 1.2f, Color.parseColor("#FFB0304C"), Color.parseColor("#FF3A0A16"), Shader.TileMode.CLAMP)
                cv.drawCircle(cx, cy, r, p); p.shader = null
                p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f; p.color = Color.argb(200, 255, 255, 255)
                cv.drawArc(RectF(cx - r * 1.25f, cy - r * 1.25f, cx + r * 1.25f, cy + r * 1.25f), s * 60f, 70f, false, p)
                p.style = Paint.Style.FILL; p.color = red
                cv.drawCircle(w * 0.5f + cos(s * 0.5f) * w * 0.04f, h * 0.18f, 3f, p)
            }
            1 -> { // roket + satelit melintas
                val x = w * 0.86f + sin(s * 0.7f) * w * 0.02f; val y = h * 0.22f + bob
                cv.save(); cv.rotate(35f, x, y)
                val body = Path().apply { moveTo(x, y - 30f); cubicTo(x + 14f, y - 16f, x + 12f, y + 10f, x + 8f, y + 18f); lineTo(x - 8f, y + 18f); cubicTo(x - 12f, y + 10f, x - 14f, y - 16f, x, y - 30f); close() }
                p.color = Color.parseColor("#FFD6274A"); cv.drawPath(body, p)
                p.color = Color.argb(160, 255, 140, 60); cv.drawCircle(x, y + 24f + sin(s * 12f) * 3f, 5f, p)
                cv.restore()
                val sx = (w * (0.55f + (s * 0.02f) % 0.4f)); p.color = Color.argb(200, 255, 200, 210)
                cv.drawCircle(sx, h * 0.14f, 4f, p); p.strokeWidth = 2f; p.style = Paint.Style.STROKE
                cv.drawLine(sx - 12f, h * 0.14f - 5f, sx + 12f, h * 0.14f + 5f, p); p.style = Paint.Style.FILL
            }
            2 -> { // UFO
                val cx = w * 0.82f + sin(s * 0.9f) * w * 0.03f; val cy = h * 0.2f + bob
                p.color = Color.argb(80, 229, 23, 63); cv.drawOval(RectF(cx - 46f, cy - 12f, cx + 46f, cy + 12f), p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f; p.color = red
                cv.drawOval(RectF(cx - 46f, cy - 12f, cx + 46f, cy + 12f), p)
                cv.drawArc(RectF(cx - 20f, cy - 26f, cx + 20f, cy + 8f), 180f, 180f, false, p)
                p.style = Paint.Style.FILL
                for (i in -2..2) { p.color = if (((s * 4).toInt() + i) % 2 == 0) Color.WHITE else red; cv.drawCircle(cx + i * 14f, cy + 2f, 2.5f, p) }
                p.color = Color.argb(150, 229, 23, 63); cv.drawOval(RectF(w * 0.5f - 10f, h * 0.17f - 3f, w * 0.5f + 10f, h * 0.17f + 3f), p)
            }
            else -> { // kristal berputar
                val cx = w * 0.85f; val cy = h * 0.2f + bob; val r = h * 0.07f
                val sq = abs(cos(s * 0.8f))
                val path = Path().apply {
                    moveTo(cx, cy - r); lineTo(cx + r * 0.55f * sq + 4f, cy - r * 0.2f); lineTo(cx, cy + r)
                    lineTo(cx - r * 0.55f * sq - 4f, cy - r * 0.2f); close()
                }
                p.color = Color.argb(70, 229, 23, 63); cv.drawPath(path, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f; p.color = red; cv.drawPath(path, p)
                cv.drawLine(cx, cy - r, cx, cy + r, p); p.style = Paint.Style.FILL
                p.color = Color.argb(160, 229, 23, 63); cv.drawCircle(w * 0.55f, h * 0.2f + sin(s * 2f) * 6f, 4f, p)
            }
        }
    }
}

/** Piringan mode game (CPU/GPU) dengan warna sesuai mode. */
class ModeDialView(c: Context, private val value: String, private val unit: String, private val label: String, private val color: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t0 = System.currentTimeMillis()
    private val tick = object : Runnable { override fun run() { invalidate(); postDelayed(this, 40) } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h * 0.62f
        val glow = 0.6f + 0.4f * ((sin((System.currentTimeMillis() - t0) / 400.0) + 1) / 2).toFloat()
        p.textAlign = Paint.Align.CENTER; p.style = Paint.Style.FILL
        p.color = GsColor.TEXT; p.textSize = h * 0.13f; p.typeface = Typeface.DEFAULT
        cv.drawText(value, cx, h * 0.14f, p)
        p.textSize = h * 0.07f; p.color = GsColor.TEXT2; cv.drawText(unit, cx, h * 0.25f, p)
        for (i in 3 downTo 0) {
            val rw = w * (0.48f - i * 0.07f); val rh = h * (0.16f - i * 0.025f)
            p.style = if (i == 0) Paint.Style.STROKE else Paint.Style.FILL
            p.strokeWidth = 5f
            p.color = Color.argb(if (i == 0) (255 * glow).toInt() else 40 + i * 25, Color.red(color), Color.green(color), Color.blue(color))
            cv.drawOval(RectF(cx - rw, cy - rh, cx + rw, cy + rh), p)
        }
        p.style = Paint.Style.FILL; p.color = Color.parseColor("#FF14151C")
        cv.drawOval(RectF(cx - w * 0.2f, cy - h * 0.05f, cx + w * 0.2f, cy + h * 0.06f), p)
        p.color = color; p.textSize = h * 0.08f; p.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD_ITALIC)
        cv.drawText(label, cx, h * 0.97f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f
        cv.drawLine(cx - w * 0.36f, h * 0.94f, cx - w * 0.12f, h * 0.94f, p); cv.drawLine(cx + w * 0.12f, h * 0.94f, cx + w * 0.36f, h * 0.94f, p)
    }
}
