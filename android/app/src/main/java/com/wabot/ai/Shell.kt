package com.wabot.ai

import android.app.Activity
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Kerangka tampilan: bar atas, halaman Home, menu bawah, dan halaman Profil. */
class Shell(
    private val a: Activity,
    private val session: Auth.Session,
    private val dash: Dashboard,
    private val act: Actions
) {
    interface Actions {
        fun menu()
        fun settings()
        fun page(i: Int)
        fun startBot()
        fun startOverlay()
        fun logout()
        fun openKeys()
        fun pickAvatar()
        fun openAuralyx()
        fun openBooster()
    }

    private fun dp(v: Int) = Ui.dp(a, v)

    private var homeStatus: TextView? = null
    private var homeBadge: TextView? = null
    private val navCells = ArrayList<LinearLayout>()
    private val navLabels = ArrayList<TextView>()
    private val navKinds = intArrayOf(IconDrawable.HOME, IconDrawable.CHIP, IconDrawable.PHONE, IconDrawable.CUBE, IconDrawable.USER)
    private val navNames = arrayOf("Home", "API", "Bot", "Fitur", "Profil")

    private fun card(radius: Int = 22): LinearLayout = LinearLayout(a).apply {
        background = Ui.round(a, Ui.CARD, radius, Ui.BORDER, 1)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        elevation = Ui.dpf(a, 2f)
    }

    private fun lp(top: Int = 12, h: Int = Ui.WRAP) = LinearLayout.LayoutParams(Ui.MATCH, h).apply { topMargin = dp(top) }

    private fun pill(text: String): TextView = Ui.text(a, text, 12f, Ui.PRIMARY, true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(6), dp(14), dp(6))
        background = Ui.round(a, Ui.tint(Ui.PRIMARY, 0x26), 20, Ui.PRIMARY, 1)
    }

    private fun iconBox(kind: Int, sizeDp: Int = 46): View = FrameLayout(a).apply {
        background = Ui.round(a, Ui.BG2, 14, Ui.BORDER, 1)
        val ic = IconDrawable.view(a, kind, Ui.TEXT, 24)
        addView(ic, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    private fun chevron(): View = IconDrawable.view(a, IconDrawable.CHEVRON, Ui.TEXT2, 20)

    // ------------------------------------------------------------------ bar atas

    fun topBar(): View {
        val bar = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(a, Ui.CARD, 24, Ui.BORDER, 1)
            setPadding(dp(14), 0, dp(14), 0)
        }
        fun hit(kind: Int, f: () -> Unit) = FrameLayout(a).apply {
            addView(IconDrawable.view(a, kind, Ui.TEXT, 24), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            isClickable = true
            setOnClickListener { f() }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(52))
        }
        bar.addView(hit(IconDrawable.MENU) { act.menu() })
        bar.addView(Ui.text(a, "Dark Angel PALZzz AI", 16f, Ui.TEXT, true).apply {
            gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        bar.addView(hit(IconDrawable.GEAR) { act.settings() })
        return bar
    }

    // ---------------------------------------------------------------------- Home

    fun home(): LinearLayout {
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(16))
        }

        // profil
        val prof = card().apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
        prof.addView(dash.avatar(52).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(14) })
        val names = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        names.addView(Ui.text(a, session.username, 17f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        names.addView(Ui.text(a, if (session.isAdmin) "Owner" else "User", 13f, Ui.TEXT2))
        prof.addView(names, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        prof.addView(pill(if (session.isAdmin) "Owner" else "User"))
        col.addView(prof, lp(0))

        // kartu utama
        col.addView(dash.hero { act.page(2) }, lp(12))

        // API
        val filled = (1..5).count { Store.get(a, "k$it").isNotBlank() }
        val api = card().apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL; isClickable = true; setOnClickListener { act.page(1) } }
        api.addView(iconBox(IconDrawable.CHIP), LinearLayout.LayoutParams(dp(46), dp(46)).apply { rightMargin = dp(14) })
        val at = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        at.addView(Ui.text(a, "Model AI", 16f, Ui.TEXT, true))
        at.addView(Ui.text(a, "$filled dari 5 key terisi", 12.5f, Ui.TEXT2))
        api.addView(at, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        api.addView(chevron())
        col.addView(api, lp(12))

        // dua kartu
        val two = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        fun half(kind: Int, caption: String, title: String, f: () -> Unit): View = card().apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setOnClickListener { f() }
            val top = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(iconBox(kind), LinearLayout.LayoutParams(dp(46), dp(46)))
            top.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
            top.addView(chevron())
            addView(top)
            addView(Ui.text(a, caption, 12f, Ui.TEXT2).apply { setPadding(0, dp(12), 0, 0) })
            addView(Ui.text(a, title, 16f, Ui.TEXT, true))
        }
        two.addView(half(IconDrawable.SCAN, "Scan", "Jendela Mengambang") { act.startOverlay() },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(6) })
        two.addView(half(IconDrawable.USER, "Akun", "Akun Saya") { act.page(4) },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(6) })
        col.addView(two, lp(12))

        // GAME BOOSTER
        val gb = card().apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL; isClickable = true; setOnClickListener { act.openBooster() } }
        gb.addView(FrameLayout(a).apply {
            background = Ui.round(a, Ui.SECONDARY, 14)
            addView(Ui.text(a, "🎮", 22f, Ui.ON, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { rightMargin = dp(14) }
        })
        val gt = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        gt.addView(Ui.text(a, "GAME BOOSTER", 16f, Ui.TEXT, true))
        gt.addView(Ui.text(a, "Profil game, RAM, suhu, HUD & crosshair", 12.5f, Ui.TEXT2))
        gb.addView(gt, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        gb.addView(chevron())
        col.addView(gb, lp(12))

        // AURALYX (pemutar musik)
        val mus = card().apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL; isClickable = true; setOnClickListener { act.openAuralyx() } }
        mus.addView(FrameLayout(a).apply {
            background = Ui.round(a, Ui.PRIMARY, 14)
            addView(Ui.text(a, "🎵", 22f, Ui.ON, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { rightMargin = dp(14) }
        })
        val mt = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        mt.addView(Ui.text(a, "AURALYX", 16f, Ui.TEXT, true))
        mt.addView(Ui.text(a, "Putar musik, playlist, lirik, podcast", 12.5f, Ui.TEXT2))
        mus.addView(mt, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        mus.addView(chevron())
        col.addView(mus, lp(12))

        // status
        val st = card().apply { orientation = LinearLayout.VERTICAL; isClickable = true; setOnClickListener { act.page(2) } }
        val sh = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sh.addView(IconDrawable.view(a, IconDrawable.PHONE, Ui.TEXT, 22).apply {
            (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(10)
        })
        sh.addView(Ui.text(a, "Status Bot", 15f, Ui.TEXT, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val badge = pill("OFFLINE")
        homeBadge = badge
        sh.addView(badge)
        st.addView(sh)
        val sr = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val stext = Ui.text(a, "Bot belum berjalan", 14f, Ui.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        homeStatus = stext
        sr.addView(stext, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        sr.addView(chevron())
        st.addView(sr, lp(10))
        col.addView(st, lp(12))

        // mulai
        val go = card().apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
        go.addView(FrameLayout(a).apply {
            background = Ui.round(a, Ui.PRIMARY, 26)
            addView(IconDrawable.view(a, IconDrawable.GEAR, Ui.ON, 26), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply { rightMargin = dp(14) }
        })
        go.addView(Ui.text(a, "Mulai Bot WhatsApp", 16f, Ui.TEXT, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        go.addView(Ui.text(a, "Go", 16f, Ui.ON, true).apply {
            gravity = Gravity.CENTER
            background = Ui.ripple(a, Ui.round(a, Ui.PRIMARY, 18), 18)
            isClickable = true
            setOnClickListener { act.startBot() }
            Ui.pressable(this)
        }, LinearLayout.LayoutParams(dp(92), dp(46)))
        col.addView(go, lp(12))
        return col
    }

    /** Dipanggil tiap detik oleh MainActivity agar status di Home ikut berubah. */
    fun syncHome(title: String, badge: String, color: Int) {
        homeStatus?.text = title
        homeBadge?.let {
            it.text = badge
            it.setTextColor(color)
            it.background = Ui.round(a, Ui.tint(color, 0x26), 20, color, 1)
        }
        dash.setHeroState(color)
    }

    // ---------------------------------------------------------------- menu bawah

    fun bottomNav(): View {
        val bar = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.round(a, Ui.CARD, 26, Ui.BORDER, 1)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        for (i in 0 until 5) {
            val cell = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { act.page(i) }
            }
            cell.addView(IconDrawable.view(a, navKinds[i], Ui.TEXT, 24))
            val lbl = Ui.text(a, navNames[i], 11f, Ui.TEXT, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0) }
            cell.addView(lbl)
            navCells.add(cell); navLabels.add(lbl)
            bar.addView(cell, LinearLayout.LayoutParams(0, dp(60), 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
        }
        select(0)
        return bar
    }

    fun select(i: Int) {
        for (k in navCells.indices) {
            val on = k == i
            val c = if (on) Ui.ON else Ui.TEXT
            navCells[k].background = if (on) Ui.round(a, Ui.PRIMARY, 20) else null
            (navCells[k].getChildAt(0) as android.widget.ImageView).setImageDrawable(IconDrawable(navKinds[k], c))
            navLabels[k].setTextColor(c)
        }
    }

    // -------------------------------------------------------------------- Profil

    fun profile(): LinearLayout {
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        col.addView(dash.avatar(104).apply {
            isClickable = true
            setOnClickListener { act.pickAvatar() }
        })
        col.addView(Ui.text(a, session.username, 22f, Ui.TEXT, true).apply { setPadding(0, dp(12), 0, 0) })
        val sub = if (session.isAdmin) "Owner"
        else if (session.expiresAt == 0L) "User, permanen"
        else "Berlaku sampai " + SimpleDateFormat("dd MMM yyyy", Locale("id", "ID")).format(Date(session.expiresAt))
        col.addView(Ui.text(a, sub, 13.5f, Ui.TEXT2).apply { setPadding(0, dp(2), 0, dp(14)) })

        fun btn(label: String, bg: android.graphics.drawable.Drawable, color: Int, f: () -> Unit) =
            Ui.button(a, label, bg, color, heightDp = 52) { f() }
        col.addView(btn("Ganti Foto Profil", Ui.round(a, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT) { act.pickAvatar() })
        col.addView(btn("Setting", Ui.round(a, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT) { act.settings() })
        if (session.isAdmin) col.addView(btn("Buat KEY", Ui.round(a, Ui.PRIMARY, 16), Ui.ON) { act.openKeys() })
        col.addView(btn("Keluar", Ui.round(a, Ui.tint(Ui.ERR, 0x1A), 16, Ui.ERR, 1), Ui.ERR) { act.logout() })
        return col
    }
}
