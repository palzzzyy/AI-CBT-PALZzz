package com.wabot.ai

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** FrameLayout dengan rasio tetap (lebar : tinggi), tinggi mengikuti lebar. */
class AspectFrame(c: Context, private val rw: Int, private val rh: Int) : FrameLayout(c) {
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(width * rh / rw, MeasureSpec.EXACTLY)
        )
    }
}

/**
 * Media kustom: kartu utama (video/gambar 16:9), foto profil, wallpaper, dan warna tombol.
 * Semua dipilih pengguna di Setting dan disimpan di HP (lihat [Media]).
 */
class Dashboard(private val a: Activity, private val openSettings: () -> Unit) {
    companion object {
        const val REQ_BANNER = 201
        const val REQ_WALL = 202
        const val REQ_AVATAR = 203

        /** Lapisan wallpaper (foto atau video) atau null bila belum dipasang. Dipakai halaman utama dan login. */
        fun wallpaperLayer(c: Context): View? {
            val path = Store.get(c, "m_wall")
            if (!Media.exists(path)) return null
            val alpha = (Store.get(c, "m_wall_a").toIntOrNull() ?: 100).coerceIn(5, 100) / 100f
            val v: View = if (Store.get(c, "m_wall_type") == "video") {
                LoopVideoView(c).also { it.muted = true; it.setSource(path) }
            } else {
                ImageView(c).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(Media.bitmap(path, 1600))
                }
            }
            v.alpha = alpha
            return v
        }
    }

    private var heroVideo: LoopVideoView? = null
    private var wallView: View? = null
    private var heroDot: View? = null

    private fun dp(v: Int) = Ui.dp(a, v)

    private fun clipRound(v: View, rDp: Int) {
        val r = dp(rDp).toFloat()
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) { o.setRoundRect(0, 0, view.width, view.height, r) }
        }
        v.clipToOutline = true
    }

    private fun darkBg(rDp: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#141A2B"), Color.parseColor("#26203A"))
    ).apply { cornerRadius = dp(rDp).toFloat() }

    fun wallpaper(): View? = wallpaperLayer(a).also { wallView = it }

    /** Nilai alpha (0-255) untuk kartu & tombol saat ada wallpaper. 255 = tidak transparan. */
    fun glassAlpha(): Int = ((Store.get(a, "m_glass_a").toIntOrNull() ?: 40).coerceIn(10, 100) * 255) / 100

    // ------------------------------------------------------------ kartu utama

    fun setHeroState(color: Int) {
        (heroDot?.background as? GradientDrawable)?.setColor(color)
    }

    fun hero(onClick: () -> Unit): View {
        val card = AspectFrame(a, 16, 9).apply {
            tag = "noglass"
            background = darkBg(24)
            isClickable = true
            setOnClickListener { onClick() }
        }
        clipRound(card, 24)

        val path = Store.get(a, "m_banner")
        if (Media.exists(path)) {
            if (Store.get(a, "m_banner_type") == "video") {
                val vv = LoopVideoView(a).apply { crop = false; muted = true; setSource(path) }
                heroVideo = vv
                card.addView(vv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            } else {
                card.addView(ImageView(a).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(Media.bitmap(path, 1400))
                }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            }
        }

        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val dot = View(a).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.ERR) }
        }
        heroDot = dot
        head.addView(dot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { rightMargin = dp(10) })
        head.addView(Ui.text(a, "Bot WhatsApp", 16f, Color.WHITE, true).apply { setShadowLayer(6f, 0f, 1f, Color.BLACK) })
        card.addView(head, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(16); leftMargin = dp(18)
        })

        val label = Store.get(a, "m_banner_label").ifEmpty { "Scan . Chat" }
        card.addView(Ui.text(a, label, 14f, Color.WHITE, true).apply {
            setShadowLayer(6f, 0f, 1f, Color.BLACK); maxLines = 1
        }, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = dp(18); bottomMargin = dp(14)
        })

        card.addView(View(a).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT); setStroke(dp(2), Ui.tint(Ui.TEXT, 0x66)); cornerRadius = dp(24).toFloat()
            }
        }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        return card
    }

    // ------------------------------------------------------------ foto profil

    fun avatar(sizeDp: Int): ImageView = ImageView(a).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        val bmp = Media.bitmap(Store.get(a, "m_avatar"), 512)
        if (bmp != null) setImageBitmap(bmp) else setImageResource(R.mipmap.ic_launcher)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) { o.setOval(0, 0, view.width, view.height) }
        }
        clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    // ----------------------------------------------------------------- siklus

    fun resume() { heroVideo?.resume(); (wallView as? LoopVideoView)?.resume() }
    fun pause() { heroVideo?.pause(); (wallView as? LoopVideoView)?.pause() }
    fun destroy() { heroVideo?.release(); (wallView as? LoopVideoView)?.release() }

    // ------------------------------------------------------------- pengaturan

    private val SWATCHES = listOf(
        "#E5132D", "#FF6B00", "#F5B400", "#22C55E", "#14B8A6",
        "#3B82F6", "#6366F1", "#A855F7", "#EC4899", "#FFFFFF"
    )

    /** Kartu "Tampilan" di halaman Setting. [pick] membuka pemilih file, [changed] memuat ulang layar, [accent] mengganti warna tombol. */
    fun settingsCard(pick: (Int) -> Unit, changed: () -> Unit, accent: (String?) -> Unit): View {
        val card = Ui.card(a)
        card.addView(Ui.text(a, "Tampilan", 17f, Ui.TEXT, true))

        // warna tombol
        card.addView(Ui.text(a, "Warna Tombol", 14f, Ui.TEXT, true).apply { setPadding(0, dp(14), 0, dp(4)) })
        val current = Store.get(a, "accent").uppercase()
        for (chunk in SWATCHES.chunked(5)) {
            val r = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            for (hex in chunk) {
                r.addView(View(a).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(hex))
                        setStroke(dp(3), if (current == hex) Ui.TEXT else Ui.tint(Ui.TEXT, 0x40))
                    }
                    isClickable = true
                    setOnClickListener { accent(hex) }
                }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(10); topMargin = dp(6) })
            }
            card.addView(r)
        }
        val hexRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val hex = EditText(a).apply {
            hint = "#RRGGBB"
            setHintTextColor(Ui.HINT)
            setTextColor(Ui.TEXT)
            textSize = 13.5f
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = Ui.inputBg(a)
            setPadding(dp(14), 0, dp(14), 0)
            setText(Store.get(a, "accent"))
        }
        hexRow.addView(hex, LinearLayout.LayoutParams(0, dp(46), 1f))
        fun small(label: String, color: Int, f: () -> Unit) =
            Ui.button(a, label, Ui.round(a, Ui.BG2, 12, Ui.BORDER, 1), color, heightDp = 46) { f() }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(86), dp(46)).apply { leftMargin = dp(6) }
            }
        hexRow.addView(small("Terapkan", Ui.TEXT) {
            var t = hex.text.toString().trim()
            if (!t.startsWith("#")) t = "#$t"
            try { Color.parseColor(t); accent(t) } catch (_: Exception) { Themed.toast(a, "Kode warna tidak valid") }
        })
        hexRow.addView(small("Reset", Ui.ERR) { accent(null) })
        card.addView(hexRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })

        mediaRow(card, "Foto Profil", "m_avatar", REQ_AVATAR, pick, changed)
        mediaRow(card, "Kartu Utama (video / gambar)", "m_banner", REQ_BANNER, pick, changed)

        card.addView(Ui.text(a, "Teks di kartu utama", 13f, Ui.TEXT, true).apply { setPadding(0, dp(12), 0, 0) })
        card.addView(EditText(a).apply {
            hint = "Scan . Chat"
            setHintTextColor(Ui.HINT)
            setTextColor(Ui.TEXT)
            textSize = 13.5f
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT
            background = Ui.inputBg(a)
            setPadding(dp(14), 0, dp(14), 0)
            setText(Store.get(a, "m_banner_label"))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, n: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { Store.put(a, "m_banner_label" to (s?.toString() ?: "")) }
            })
        }, LinearLayout.LayoutParams(Ui.MATCH, dp(46)).apply { topMargin = dp(8) })

        mediaRow(card, "Wallpaper (foto / video)", "m_wall", REQ_WALL, pick, changed)

        slider(card, "Kekuatan wallpaper", "m_wall_a", 100, 5, false, changed)
        slider(card, "Kepekatan kartu & menu", "m_glass_a", 40, 10, true, changed)
        return card
    }

    private fun slider(card: LinearLayout, title: String, key: String, def: Int, min: Int, reload: Boolean, changed: () -> Unit) {
        card.addView(Ui.text(a, title, 13f, Ui.TEXT, true).apply { setPadding(0, dp(14), 0, 0) })
        val cur = (Store.get(a, key).toIntOrNull() ?: def).coerceIn(min, 100)
        val txt = Ui.text(a, "$cur%", 12f, Ui.TEXT2)
        card.addView(txt)
        card.addView(SeekBar(a).apply {
            max = 100
            progress = cur
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    val v = p.coerceAtLeast(min)
                    txt.text = "$v%"
                    if (key == "m_wall_a") wallView?.alpha = v / 100f
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {
                    Store.put(a, key to sb.progress.coerceAtLeast(min).toString())
                    if (reload) changed()
                }
            })
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })
    }

    private fun mediaRow(card: LinearLayout, title: String, key: String, req: Int, pick: (Int) -> Unit, changed: () -> Unit) {
        val has = Media.exists(Store.get(a, key))
        card.addView(Ui.text(a, title, 14f, Ui.TEXT, true).apply { setPadding(0, dp(16), 0, 0) })
        card.addView(Ui.text(a, if (has) "Terpasang" else "Belum ada", 11.5f, Ui.TEXT2))
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(label: String, color: Int, f: () -> Unit) =
            Ui.button(a, label, Ui.round(a, Ui.BG2, 12, Ui.BORDER, 1), color, heightDp = 44) { f() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { topMargin = dp(8); rightMargin = dp(6) }
            }
        row.addView(btn(if (has) "Ganti" else "Pilih", Ui.TEXT) { pick(req) })
        if (has) row.addView(btn("Hapus", Ui.ERR) {
            Media.remove(Store.get(a, key))
            Store.put(a, key to "")
            if (key == "m_wall") Store.put(a, "m_wall_type" to "")
            if (key == "m_banner") Store.put(a, "m_banner_type" to "")
            changed()
        })
        card.addView(row)
    }

    /** Dipanggil dari onActivityResult. Memeriksa jenis file, menyalinnya, lalu [done]. */
    fun handlePicked(req: Int, uri: Uri, done: () -> Unit) {
        val mime = a.contentResolver.getType(uri) ?: ""
        val isVideo = mime.startsWith("video/")
        val isImage = mime.startsWith("image/")
        val slot = when (req) {
            REQ_AVATAR -> { if (!isImage) { Themed.toast(a, "Pilih file gambar"); return }; "avatar" }
            REQ_BANNER -> { if (!isVideo && !isImage) { Themed.toast(a, "Pilih video atau gambar"); return }; "banner" }
            REQ_WALL -> { if (!isVideo && !isImage) { Themed.toast(a, "Pilih foto atau video"); return }; "wall" }
            else -> return
        }
        Themed.toast(a, "Menyalin file...")
        Thread {
            val path = try { Media.importUri(a, uri, slot) } catch (_: Throwable) { null }
            a.runOnUiThread {
                if (path == null) { Themed.toast(a, "Gagal membaca file"); return@runOnUiThread }
                val type = if (isVideo) "video" else "image"
                when (slot) {
                    "avatar" -> Store.put(a, "m_avatar" to path)
                    "banner" -> Store.put(a, "m_banner" to path, "m_banner_type" to type)
                    else -> Store.put(a, "m_wall" to path, "m_wall_type" to type)
                }
                done()
            }
        }.start()
    }
}
