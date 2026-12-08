package com.wabot.ai

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import kotlin.math.min
import kotlin.math.sin

enum class Style { DEFAULT, NEU, TERMINAL, MANGA, HAND, GLASS, CHROME, BAUHAUS, PIXEL, COMIC, CLAY, BRUTAL, GLITCH, WIN95, MINECRAFT }

/** Palet: bg, card, bg2 (input), border, primary, secondary, text, text2, teks di atas primary. */
class Theme(val style: Style, val label: String, val rf: Float, val font: String, colors: String) {
    private val k = colors.split(" ").map { Color.parseColor("#$it") }
    val bg = k[0]; val card = k[1]; val bg2 = k[2]; val border = k[3]
    val primary = k[4]; val secondary = k[5]; val text = k[6]; val text2 = k[7]; val on = k[8]
    private val isPixel get() = style == Style.PIXEL || style == Style.MINECRAFT
    fun face(s: Int): Typeface = Typeface.create(pixel?.takeIf { isPixel } ?: Typeface.create(font, s), s)
    val usesPixel get() = isPixel
    val light get() = Color.luminance(bg) > 0.4f

    companion object {
        val ALL = listOf(
            Theme(Style.DEFAULT, "Default", 1f, "sans-serif", "0B0F19 182235 111827 26324A 6D4AF0 0E8FAD F8FAFC 94A3B8 FFFFFF"),
            Theme(Style.NEU, "Neumorphism", 1f, "sans-serif", "E0E5EC E0E5EC D5DBE5 C3CAD6 4A5BD4 2F6F9F 2D3748 56627A FFFFFF"),
            Theme(Style.TERMINAL, "Terminal", 0f, "monospace", "000000 050A05 000000 1F7A34 33FF66 22CC55 33FF66 22AA48 001A06"),
            Theme(Style.MANGA, "Manga", 0.2f, "casual", "F4F4F4 FFFFFF FFFFFF 111111 111111 444444 111111 444444 FFFFFF"),
            Theme(Style.HAND, "Handraw", 0.8f, "casual", "FBF7EA FFFDF5 FFFFFF 33312E 2B59C3 B23A48 2B2A28 5F5B54 FFFFFF"),
            Theme(Style.GLASS, "Liquid Glass", 1.4f, "sans-serif-light", "14234A 33476F 2A3D66 8FA6D8 2F6BE0 0F8F9E FFFFFF D5E0FF FFFFFF"),
            Theme(Style.CHROME, "Y2K Chrome", 1.5f, "sans-serif-condensed", "B9C6E8 DCE3F0 F4F7FF 6B7A9E 5B3FD6 B0208F 17193B 3D426B FFFFFF"),
            Theme(Style.BAUHAUS, "BauHaus", 0f, "sans-serif-condensed", "EFE7D6 F8F3E6 FFFFFF 151515 C8261B 1D4E9E 151515 4A4A4A FFFFFF"),
            Theme(Style.PIXEL, "Pixel Art", 0f, "monospace", "1A1C2C 333C57 29366F 94B0C2 B13E53 3B5DC9 F4F4F4 C2D0DC FFFFFF"),
            Theme(Style.COMIC, "3D Comik", 0.5f, "sans-serif-black", "FFD23F FFFFFF FFF6D5 111111 D7263D 1565C0 111111 3A3A3A FFFFFF"),
            Theme(Style.CLAY, "Claymorphism", 1.6f, "sans-serif-medium", "F3E8FF FFFFFF EDE0FF D8C4F5 7C4DDB C2417A 3B2A5C 6B5A8C FFFFFF"),
            Theme(Style.BRUTAL, "Neo-Brutalism", 0.2f, "sans-serif-black", "FEF3C7 FFFFFF FFFFFF 000000 FF90E8 7DD3FC 000000 333333 000000"),
            Theme(Style.GLITCH, "Cyber Punk Glitch", 0f, "monospace", "0A0014 160528 0F001F 00F0FF FCEE0A 00F0FF F5F5FF B9A8D9 0A0014"),
            Theme(Style.WIN95, "Windows 95", 0f, "sans-serif", "008080 C0C0C0 FFFFFF 808080 000080 084C8D 000000 222222 FFFFFF"),
            Theme(Style.MINECRAFT, "Minecraft 3D", 0f, "monospace", "3B2A1A 6B6B6B 4A4A4A 1E1E1E 3C7A27 7A5230 FFFFFF E0E0E0 FFFFFF")
        )
        private var pixel: Typeface? = null
        var cur = ALL[0]
            private set
        /** Warna tombol kustom (null = pakai warna tema). */
        var accent: Int? = null
            private set

        fun load(c: Context) {
            pixel = c.resources.getFont(R.font.pixel)
            val id = Store.get(c, "theme")
            cur = ALL.firstOrNull { it.style.name == id } ?: ALL[0]
            val hex = Store.get(c, "accent")
            accent = if (hex.isEmpty()) null else try { Color.parseColor(hex) } catch (_: Exception) { null }
        }
    }
}

/** Latar yang digambar sesuai gaya tema; dipakai kartu, tombol, input, menu, dan ikon mengambang. */
class ThemeDrawable(
    private val t: Theme, val fill: Int, val fill2: Int,
    private val stroke: Int, private val sw: Float, radius: Float, private val d: Float
) : Drawable() {
    private val r = radius * t.rf
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun mix(a: Int, b: Int, f: Float): Int {
        fun m(x: Int, y: Int) = (x + (y - x) * f).toInt()
        return Color.argb(Color.alpha(a), m(Color.red(a), Color.red(b)), m(Color.green(a), Color.green(b)), m(Color.blue(a), Color.blue(b)))
    }

    private fun box(c: Canvas, q: RectF, color: Int, rad: Float = r) {
        p.style = Paint.Style.FILL; p.shader = null; p.color = color
        c.drawRoundRect(q, rad, rad, p)
    }

    private fun line(c: Canvas, q: RectF, color: Int, w: Float, rad: Float = r) {
        p.style = Paint.Style.STROKE; p.shader = null; p.color = color; p.strokeWidth = w
        c.drawRoundRect(RectF(q).apply { inset(w / 2, w / 2) }, rad, rad, p)
    }

    private fun shade(c: Canvas, q: RectF, vararg colors: Int) {
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = LinearGradient(q.left, q.top, q.left, q.bottom, colors, null, Shader.TileMode.CLAMP)
        c.drawRoundRect(q, r, r, p)
        p.shader = null
    }

    /** Tepi timbul ala Windows 95 / blok 3D. */
    private fun bevel(c: Canvas, q: RectF, w: Float) {
        box(c, RectF(q.left, q.top, q.right, q.top + w), 0x99FFFFFF.toInt(), 0f)
        box(c, RectF(q.left, q.top, q.left + w, q.bottom), 0x99FFFFFF.toInt(), 0f)
        box(c, RectF(q.left, q.bottom - w, q.right, q.bottom), 0xAA000000.toInt(), 0f)
        box(c, RectF(q.right - w, q.top, q.right, q.bottom), 0xAA000000.toInt(), 0f)
    }

    override fun draw(c: Canvas) {
        val q = RectF(bounds)
        val edge = if (stroke != 0) stroke else t.border
        // elemen kecil (titik, saklar, label) digambar sederhana
        if (min(q.width(), q.height()) < 32 * d) {
            box(c, q, fill)
            if (t.style != Style.DEFAULT || stroke != 0) line(c, q, edge, d)
            return
        }
        val solid = Color.alpha(fill) > 200
        val ink = Color.rgb(17, 17, 17)
        /** Muka kotak dengan bayangan padat di kanan-bawah. */
        fun raised(depth: Float, shadow: Int, w: Float) {
            val face = RectF(q.left, q.top, q.right - depth, q.bottom - depth)
            box(c, RectF(face).apply { offset(depth, depth) }, shadow)
            box(c, face, if (solid) fill else mix(t.card, fill or -0x1000000, 0.2f))
            line(c, face, ink, w)
        }
        when (t.style) {
            Style.DEFAULT -> {
                if (fill != fill2) shade(c, q, fill, fill2) else box(c, q, fill)
                if (stroke != 0) line(c, q, stroke, sw)
            }
            Style.NEU -> {
                val face = RectF(q).apply { inset(3 * d, 3 * d) }
                box(c, RectF(face).apply { offset(-2 * d, -2 * d) }, Color.WHITE)
                box(c, RectF(face).apply { offset(3 * d, 3 * d) }, 0xFFA9B4C6.toInt())
                box(c, face, if (solid) fill else t.card)
            }
            Style.TERMINAL -> {
                box(c, q, fill)
                var y = q.top
                while (y < q.bottom) { box(c, RectF(q.left, y, q.right, y + d), 0x1433FF66, 0f); y += 4 * d }
                line(c, q, edge, d)
            }
            Style.MANGA, Style.COMIC -> {
                val comic = t.style == Style.COMIC
                raised(if (comic) 6 * d else 3 * d, ink, if (comic) 3 * d else 2 * d)
                // titik halftone di pojok kanan atas
                for (i in 0..5) for (j in 0..3 - i / 2) {
                    p.style = Paint.Style.FILL; p.color = 0x44000000
                    c.drawCircle(q.right - (10 + i * 6) * d, q.top + (7 + j * 6) * d, (2f - i * 0.25f) * d, p)
                }
            }
            Style.BRUTAL -> raised(5 * d, ink, 3 * d)
            Style.HAND -> {
                val a = RectF(q).apply { inset(3 * d, 3 * d) }
                box(c, a, fill)
                p.style = Paint.Style.STROKE; p.color = edge; p.strokeWidth = 1.4f * d
                for (pass in 0..1) {
                    val path = Path()
                    fun j(i: Int) = sin(i * 2.7f + pass * 1.9f) * 1.8f * d
                    path.moveTo(a.left + j(1), a.top + j(2))
                    path.quadTo(a.centerX(), a.top + j(3) * 2, a.right + j(4), a.top + j(5))
                    path.quadTo(a.right + j(6) * 2, a.centerY(), a.right + j(7), a.bottom + j(8))
                    path.quadTo(a.centerX(), a.bottom + j(9) * 2, a.left + j(10), a.bottom + j(11))
                    path.quadTo(a.left + j(12) * 2, a.centerY(), a.left + j(1), a.top + j(2))
                    c.drawPath(path, p)
                }
            }
            Style.GLASS -> {
                val base = fill and 0x00FFFFFF
                shade(c, q, base or (0xF0 shl 24), base or (0xC0 shl 24))
                shade(c, RectF(q.left + 4 * d, q.top + 2 * d, q.right - 4 * d, q.top + q.height() * 0.4f), 0x55FFFFFF, 0x00FFFFFF)
                line(c, q, 0x88FFFFFF.toInt(), 1.2f * d)
            }
            Style.CHROME -> {
                val f = if (solid) fill else t.card
                shade(c, q, mix(f, Color.WHITE, 0.65f), f, mix(f, Color.BLACK, 0.18f), mix(f, Color.WHITE, 0.3f))
                line(c, q, edge, 2 * d)
                line(c, RectF(q).apply { inset(2 * d, 2 * d) }, Color.WHITE, d)
            }
            Style.BAUHAUS -> {
                box(c, q, fill); line(c, q, ink, 2 * d)
                box(c, RectF(q.right - 18 * d, q.top + 5 * d, q.right - 6 * d, q.top + 17 * d), 0xFFF2B705.toInt(), 6 * d)
                box(c, RectF(q.right - 30 * d, q.top + 5 * d, q.right - 21 * d, q.top + 14 * d), 0xFF1D4E9E.toInt(), 0f)
                box(c, RectF(q.left, q.bottom - 5 * d, q.left + q.width() * 0.3f, q.bottom), 0xFFC8261B.toInt(), 0f)
            }
            Style.PIXEL -> {
                val u = 4 * d
                fun notched(color: Int, i: Float) {
                    box(c, RectF(q.left + i + u, q.top + i, q.right - i - u, q.bottom - i), color, 0f)
                    box(c, RectF(q.left + i, q.top + i + u, q.right - i, q.bottom - i - u), color, 0f)
                }
                notched(edge, 0f); notched(if (solid) fill else t.card, u * 0.75f)
                box(c, RectF(q.left + u * 2, q.top + u, q.left + u * 5, q.top + u * 2), 0x77FFFFFF, 0f)
            }
            Style.CLAY -> {
                val face = RectF(q.left + 2 * d, q.top, q.right - 2 * d, q.bottom - 5 * d)
                box(c, RectF(face).apply { offset(0f, 5 * d) }, 0x447C4DDB)
                val f = if (solid) fill else t.card
                shade(c, face, mix(f, Color.WHITE, 0.35f), f, mix(f, Color.BLACK, 0.08f))
                line(c, face, 0x99FFFFFF.toInt(), 2.5f * d)
            }
            Style.GLITCH -> {
                val cut = 12 * d
                fun shape(dx: Float) = Path().apply {
                    moveTo(q.left + 3 * d + dx, q.top + d); lineTo(q.right - 3 * d - cut + dx, q.top + d)
                    lineTo(q.right - 3 * d + dx, q.top + cut); lineTo(q.right - 3 * d + dx, q.bottom - d)
                    lineTo(q.left + 3 * d + cut + dx, q.bottom - d); lineTo(q.left + 3 * d + dx, q.bottom - cut); close()
                }
                p.style = Paint.Style.FILL; p.color = fill; c.drawPath(shape(0f), p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d
                p.color = 0xFFFF2A6D.toInt(); c.drawPath(shape(-2.5f * d), p)
                p.color = 0xFF00F0FF.toInt(); c.drawPath(shape(2.5f * d), p)
                box(c, RectF(q.left, q.top + q.height() * 0.3f, q.left + 22 * d, q.top + q.height() * 0.3f + 2 * d), 0xFFFCEE0A.toInt(), 0f)
            }
            Style.WIN95 -> { box(c, q, if (solid) fill else t.card, 0f); bevel(c, q, 2 * d) }
            Style.MINECRAFT -> {
                val f = if (solid) fill else t.card
                box(c, q, f, 0f)
                val u = 7 * d
                for (i in 0 until (q.width() / u).toInt()) for (j in 0 until (q.height() / u).toInt()) {
                    val n = (i * 31 + j * 17 + i * j * 7) % 11
                    if (n < 4) box(c, RectF(q.left + i * u, q.top + j * u, q.left + (i + 1) * u, q.top + (j + 1) * u),
                        if (n < 2) 0x22000000 else 0x18FFFFFF, 0f)
                }
                bevel(c, q, 3 * d)
                box(c, RectF(q.left, q.bottom - 6 * d, q.right, q.bottom), 0x88000000.toInt(), 0f)
                line(c, q, ink, 2 * d, 0f)
            }
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
