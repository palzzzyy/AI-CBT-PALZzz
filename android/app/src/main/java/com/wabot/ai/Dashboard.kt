package com.wabot.ai

import android.app.Activity
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tampilan dashboard setelah login: banner video, kartu profil dengan gambar kustom, dan wallpaper kustom.
 * Semua media dipilih pengguna di Setting dan disimpan di HP (lihat [Media]).
 */
class Dashboard(
    private val a: Activity,
    private val session: Auth.Session,
    private val openSettings: () -> Unit
) {
    companion object {
        const val REQ_BANNER = 201
        const val REQ_DASH = 202
        const val REQ_WALL = 203
        private var counted = false
        private val ID = Locale("id", "ID")
    }

    private val ui = Handler(Looper.getMainLooper())
    private var bannerVideo: LoopVideoView? = null
    private var wallView: View? = null
    private var timeText: TextView? = null
    private var secText: TextView? = null
    private var dateText: TextView? = null

    private val tick = object : Runnable {
        override fun run() { updateClock(); ui.postDelayed(this, 1000) }
    }

    init {
        if (!counted) {
            counted = true
            val n = (Store.get(a, "visits").toIntOrNull() ?: 0) + 1
            Store.put(a, "visits" to n.toString())
        }
        if (Store.get(a, "joined").isEmpty()) Store.put(a, "joined" to System.currentTimeMillis().toString())
    }

    private fun dp(v: Int) = Ui.dp(a, v)

    private fun clipRound(v: View, rDp: Int) {
        val r = dp(rDp).toFloat()
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) { o.setRoundRect(0, 0, view.width, view.height, r) }
        }
        v.clipToOutline = true
    }

    private fun darkBg(rDp: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#1B1F2B"), Color.parseColor("#2B1F3D"))
    ).apply { cornerRadius = dp(rDp).toFloat() }

    private fun ring(rDp: Int) = View(a).apply {
        background = GradientDrawable().apply {
            setColor(Color.TRANSPARENT); setStroke(dp(2), Ui.BORDER); cornerRadius = dp(rDp).toFloat()
        }
    }

    // ------------------------------------------------------------ wallpaper

    /** Lapisan paling belakang. Null bila belum ada wallpaper. Kekuatannya diatur lewat alpha supaya tidak mengganggu menu. */
    fun wallpaper(): View? {
        val path = Store.get(a, "m_wall")
        if (!Media.exists(path)) return null
        val alpha = (Store.get(a, "m_wall_alpha").toIntOrNull() ?: 30).coerceIn(5, 100) / 100f
        val v: View = if (Store.get(a, "m_wall_type") == "video") {
            LoopVideoView(a).also { it.muted = true; it.setSource(path) }
        } else {
            ImageView(a).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(Media.bitmap(path, 1600))
            }
        }
        v.alpha = alpha
        wallView = v
        return v
    }

    // --------------------------------------------------------------- banner

    fun banner(): View {
        val card = FrameLayout(a).apply {
            background = darkBg(22)
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(190)).apply { bottomMargin = dp(14) }
            elevation = Ui.dpf(a, 3f)
        }
        clipRound(card, 22)

        val path = Store.get(a, "m_banner")
        val hasVideo = Media.exists(path)
        if (hasVideo) {
            val vv = LoopVideoView(a).apply {
                muted = Store.get(a, "m_banner_mute") != "0"
                setSource(path)
            }
            bannerVideo = vv
            card.addView(vv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        } else {
            card.addView(Ui.text(a, "Belum ada video banner\nKetuk untuk memilih di Setting", 12.5f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                alpha = 0.8f
                isClickable = true
                setOnClickListener { openSettings() }
            }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }

        // lencana LIVE FEED
        val live = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.argb(150, 0, 0, 0)); setStroke(dp(2), Color.WHITE); cornerRadius = dp(20).toFloat()
            }
        }
        live.addView(View(a).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#FF2D2D")) }
        }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(8) })
        live.addView(Ui.text(a, "LIVE FEED", 14f, Color.WHITE, true).apply { letterSpacing = 0.12f })
        card.addView(live, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(14); leftMargin = dp(14)
        })

        // teks label
        val label = Store.get(a, "m_banner_label").ifEmpty { "AI PALZzz" }
        card.addView(Ui.text(a, label, 24f, Color.WHITE, true).apply {
            setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC))
            setShadowLayer(8f, 0f, 2f, Color.BLACK)
            maxLines = 1
        }, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = dp(16); bottomMargin = dp(14); rightMargin = dp(70)
        })

        // tombol suara
        if (hasVideo) {
            val snd = TextView(a).apply {
                textSize = 20f
                gravity = Gravity.CENTER
                text = if (bannerVideo?.muted == true) "🔇" else "🔊"
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(Color.argb(170, 0, 0, 0)); setStroke(dp(1), Color.argb(120, 255, 255, 255))
                }
                isClickable = true
                setOnClickListener {
                    val vv = bannerVideo ?: return@setOnClickListener
                    vv.muted = !vv.muted
                    text = if (vv.muted) "🔇" else "🔊"
                    Store.put(a, "m_banner_mute" to if (vv.muted) "1" else "0")
                }
            }
            card.addView(snd, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(14); bottomMargin = dp(14)
            })
        }
        card.addView(ring(22), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        return card
    }

    // ------------------------------------------------------------ kartu profil

    fun profile(): View {
        val card = FrameLayout(a).apply {
            background = darkBg(22)
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = dp(14) }
            elevation = Ui.dpf(a, 3f)
        }
        clipRound(card, 22)

        val bmp = Media.bitmap(Store.get(a, "m_dash"), 1400)
        if (bmp != null) {
            card.addView(ImageView(a).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bmp)
            }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        // lapisan gelap tipis agar teks tetap terbaca di gambar apa pun
        card.addView(View(a).apply { setBackgroundColor(Color.argb(if (bmp != null) 130 else 0, 0, 0, 0)) },
            FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        col.addView(Ui.text(a, "Ahlan Wa Sahlan,", 13.5f, Color.argb(220, 255, 255, 255)))
        col.addView(Ui.text(a, session.username, 27f, Color.WHITE, true).apply {
            setShadowLayer(6f, 0f, 2f, Color.BLACK); maxLines = 1
        })
        col.addView(Ui.text(a, if (session.isAdmin) "OWNER 🎖️" else "USER", 13f, Color.parseColor("#1B1F2B"), true).apply {
            setPadding(dp(16), dp(7), dp(16), dp(7))
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(20).toFloat() }
        }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(8) })

        val clock = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        timeText = Ui.text(a, "", 46f, Color.WHITE, true).apply { setShadowLayer(6f, 0f, 2f, Color.BLACK) }
        secText = Ui.text(a, "", 16f, Color.argb(200, 255, 255, 255)).apply { setPadding(dp(4), 0, 0, dp(8)) }
        clock.addView(timeText); clock.addView(secText)
        col.addView(clock, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(10) })
        dateText = Ui.text(a, "", 13.5f, Color.argb(220, 255, 255, 255))
        col.addView(dateText)
        updateClock()

        col.addView(Ui.text(a, "PALZzz  DASHBOARD", 15f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.3f
            background = GradientDrawable().apply {
                setColor(Color.argb(70, 255, 255, 255)); setStroke(dp(1), Color.argb(120, 255, 255, 255)); cornerRadius = dp(30).toFloat()
            }
        }, LinearLayout.LayoutParams(Ui.MATCH, dp(54)).apply { topMargin = dp(16) })

        val stats = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        val left = if (session.isAdmin || session.expiresAt == 0L) "∞"
        else (((session.expiresAt - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)).toString() + " hari"
        val visits = (Store.get(a, "visits").ifEmpty { "1" })
        val joined = SimpleDateFormat("d MMM yyyy", ID).format(Date(Store.get(a, "joined").toLongOrNull() ?: System.currentTimeMillis()))
        stats.addView(stat("🛡️", left, "Masa aktif"), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        stats.addView(stat("🔁", visits, "Kunjungan"), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        stats.addView(stat("📅", joined, "Bergabung"), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        col.addView(stats, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) })

        card.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        card.addView(ring(22), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        return card
    }

    private fun stat(icon: String, value: String, caption: String): View {
        val c = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        c.addView(TextView(a).apply {
            text = icon; textSize = 22f; gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.argb(60, 255, 255, 255)); setStroke(dp(1), Color.argb(150, 255, 255, 255))
            }
        }, LinearLayout.LayoutParams(dp(54), dp(54)))
        c.addView(Ui.text(a, value, 16f, Color.WHITE, true).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(0, dp(6), 0, 0) })
        c.addView(Ui.text(a, caption, 12f, Color.argb(200, 255, 255, 255)).apply { gravity = Gravity.CENTER })
        return c
    }

    private fun updateClock() {
        val now = Date()
        timeText?.text = SimpleDateFormat("HH:mm", ID).format(now)
        secText?.text = SimpleDateFormat(":ss", ID).format(now)
        dateText?.text = SimpleDateFormat("EEEE, d MMMM yyyy", ID).format(now)
    }

    // -------------------------------------------------------------- siklus

    fun resume() { ui.removeCallbacks(tick); ui.post(tick); bannerVideo?.resume(); (wallView as? LoopVideoView)?.resume() }
    fun pause() { ui.removeCallbacks(tick); bannerVideo?.pause(); (wallView as? LoopVideoView)?.pause() }
    fun destroy() { ui.removeCallbacks(tick); bannerVideo?.release(); (wallView as? LoopVideoView)?.release() }

    // ------------------------------------------------------------- pengaturan

    /** Kartu "Kustomisasi Tampilan" di halaman Setting. [pick] membuka pemilih file; [changed] memuat ulang layar. */
    fun settingsCard(pick: (Int) -> Unit, changed: () -> Unit): View {
        val card = Ui.card(a)
        card.addView(Ui.text(a, "Kustomisasi Tampilan", 17f, Ui.TEXT, true))
        card.addView(Ui.text(a, "Pilih file dari HP. File disalin ke dalam aplikasi, jadi tetap muncul walau file asli dihapus.", 12f, Ui.TEXT2))

        mediaRow(card, "Video Banner", "Video .mp4 untuk banner LIVE FEED.", "m_banner", REQ_BANNER, pick, changed)

        card.addView(Ui.text(a, "Teks di banner", 13f, Ui.TEXT, true).apply { setPadding(0, dp(12), 0, 0) })
        card.addView(EditText(a).apply {
            hint = "AI PALZzz"
            setHintTextColor(Ui.HINT)
            setTextColor(Ui.TEXT)
            textSize = 13.5f
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            background = Ui.inputBg(a)
            setPadding(dp(14), 0, dp(14), 0)
            setText(Store.get(a, "m_banner_label"))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, n: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { Store.put(a, "m_banner_label" to (s?.toString() ?: "")) }
            })
        }, LinearLayout.LayoutParams(Ui.MATCH, dp(46)).apply { topMargin = dp(8) })

        mediaRow(card, "Gambar Dashboard", "Foto untuk latar kartu profil.", "m_dash", REQ_DASH, pick, changed)
        mediaRow(card, "Wallpaper Aplikasi", "Foto atau video .mp4 (video berjalan tanpa suara).", "m_wall", REQ_WALL, pick, changed)

        card.addView(Ui.text(a, "Kekuatan wallpaper", 13f, Ui.TEXT, true).apply { setPadding(0, dp(14), 0, 0) })
        val pct = Ui.text(a, "", 12f, Ui.TEXT2)
        val cur = (Store.get(a, "m_wall_alpha").toIntOrNull() ?: 30).coerceIn(5, 100)
        pct.text = "$cur%  (kecil = samar, tidak menghalangi menu)"
        card.addView(pct)
        card.addView(SeekBar(a).apply {
            max = 100
            progress = cur
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    val v = p.coerceAtLeast(5)
                    pct.text = "$v%  (kecil = samar, tidak menghalangi menu)"
                    wallView?.alpha = v / 100f
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {
                    Store.put(a, "m_wall_alpha" to sb.progress.coerceAtLeast(5).toString())
                }
            })
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })
        return card
    }

    private fun mediaRow(
        card: LinearLayout, title: String, hint: String, key: String, req: Int,
        pick: (Int) -> Unit, changed: () -> Unit
    ) {
        val has = Media.exists(Store.get(a, key))
        card.addView(Ui.text(a, title, 14f, Ui.TEXT, true).apply { setPadding(0, dp(16), 0, 0) })
        card.addView(Ui.text(a, (if (has) "✔ Terpasang. " else "Belum ada. ") + hint, 11.5f, Ui.TEXT2))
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
            changed()
        })
        card.addView(row)
    }

    /** Dipanggil dari onActivityResult. Memeriksa jenis file, menyalinnya, lalu [done]. */
    fun handlePicked(req: Int, uri: Uri, done: () -> Unit) {
        val mime = a.contentResolver.getType(uri) ?: ""
        val slot = when (req) {
            REQ_BANNER -> { if (!mime.startsWith("video/")) { Themed.toast(a, "Pilih file video (.mp4)"); return }; "banner" }
            REQ_DASH -> { if (!mime.startsWith("image/")) { Themed.toast(a, "Pilih file gambar"); return }; "dash" }
            REQ_WALL -> { if (!mime.startsWith("video/") && !mime.startsWith("image/")) { Themed.toast(a, "Pilih foto atau video"); return }; "wall" }
            else -> return
        }
        Themed.toast(a, "Menyalin file...")
        Thread {
            val path = try { Media.importUri(a, uri, slot) } catch (_: Throwable) { null }
            a.runOnUiThread {
                if (path == null) { Themed.toast(a, "Gagal membaca file"); return@runOnUiThread }
                when (slot) {
                    "banner" -> Store.put(a, "m_banner" to path)
                    "dash" -> Store.put(a, "m_dash" to path)
                    else -> Store.put(a, "m_wall" to path, "m_wall_type" to if (mime.startsWith("video/")) "video" else "image")
                }
                done()
            }
        }.start()
    }
}
