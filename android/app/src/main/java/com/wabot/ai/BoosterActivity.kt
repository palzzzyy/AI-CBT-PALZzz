package com.wabot.ai

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Game Booster: profil per game, optimasi RAM, Mode Fokus, kunci kecerahan, pemantau baterai/suhu,
 * HUD + crosshair, dan pintasan ke AI mengambang serta pemutar musik AURALYX.
 */
class BoosterActivity : Activity() {

    private class MaxScroll(c: Context, private val maxH: Int) : ScrollView(c) {
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2) { r -> Thread(r).apply { isDaemon = true } }

    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private val navs = ArrayList<TextView>()
    private var tab = 0
    private var sheet: View? = null

    // widget hidup (Beranda)
    private var hStatus: TextView? = null
    private var hAppMem: TextView? = null
    private var hGauge: GaugeView? = null
    private var hRam: TextView? = null
    private var hCpu: TextView? = null
    private var hPing: TextView? = null
    private var focusState: TextView? = null
    private var aiState: TextView? = null
    private var aicState: TextView? = null
    private var musicTitle: TextView? = null
    private var musicPlay: TextView? = null
    private var cacheText: TextView? = null
    // widget hidup (Baterai)
    private var bGauge: GaugeView? = null
    private var bState: TextView? = null
    private var bEst: TextView? = null
    private var bW: TextView? = null
    private var bT: TextView? = null
    private var bA: TextView? = null
    private var bH: TextView? = null
    private var bChart: LineChartView? = null
    private var bStatus: TextView? = null

    private val ramHist = ArrayList<Float>()
    private val tempHist = ArrayList<Float>()
    private var lastPing: Int? = null
    private var tickN = 0

    private val ticker = object : Runnable {
        override fun run() { liveTick(); ui.postDelayed(this, 2000) }
    }
    private val playerListener: () -> Unit = { refreshMusic() }

    private val NAVS = arrayOf("🏠 Beranda", "🎮 Game", "🔋 Baterai", "⚙ Setelan")
    private val CROSS_COLORS = intArrayOf(0xFF00FF9C.toInt(), 0xFF00E5FF.toInt(), 0xFFFF4D6D.toInt(), 0xFFFFD166.toInt())

    // ------------------------------------------------------------------ pembantu

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun toast(s: String) = Themed.toast(this, s)
    private fun lp(top: Int = 10) = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(top) }
    private fun w1() = LinearLayout.LayoutParams(0, Ui.WRAP, 1f)
    private fun vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun hbox() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun txt(s: String, sp: Float = 14f, color: Int = Ui.TEXT, bold: Boolean = false) = Ui.text(this, s, sp, color, bold)

    private fun section(t: String) {
        val r = hbox()
        r.addView(View(this).apply { background = Ui.round(this@BoosterActivity, Ui.PRIMARY, 3) }, LinearLayout.LayoutParams(dp(4), dp(18)).apply { rightMargin = dp(10) })
        r.addView(txt(t, 13.5f, Ui.TEXT, true))
        content.addView(r, lp(16))
    }

    private fun clear() {
        content.removeAllViews()
        scroll.scrollTo(0, 0)
        hStatus = null; hAppMem = null; hGauge = null; hRam = null; hCpu = null; hPing = null
        focusState = null; aiState = null; aicState = null; musicTitle = null; musicPlay = null; cacheText = null
        bGauge = null; bState = null; bEst = null; bW = null; bT = null; bA = null; bH = null; bChart = null; bStatus = null
    }

    private fun startSettings(action: String) {
        try { startActivity(Intent(action)) } catch (_: Exception) { toast("Halaman pengaturan tidak tersedia di HP ini") }
    }

    private fun startSettingsPkg(action: String) {
        try { startActivity(Intent(action, Uri.parse("package:$packageName"))) } catch (_: Exception) { startSettings(action) }
    }

    private fun ctl(label: String, f: () -> Unit): TextView = Ui.text(this, label, 15f, Ui.TEXT, true).apply {
        gravity = Gravity.CENTER
        background = Ui.ripple(this@BoosterActivity, Ui.round(this@BoosterActivity, Ui.BG2, 14, Ui.BORDER, 1), 14)
        isClickable = true
        setOnClickListener { f() }
        layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) }
    }

    private fun toggleRow(title: String, sub: String, initial: Boolean, onChange: (Boolean, ToggleSwitch) -> Unit): View {
        val r = hbox().apply { setPadding(0, dp(6), 0, dp(6)) }
        val col = vbox()
        col.addView(txt(title, 14.5f, Ui.TEXT, true))
        if (sub.isNotBlank()) col.addView(txt(sub, 12f, Ui.TEXT2))
        r.addView(col, w1())
        val holder = arrayOfNulls<ToggleSwitch>(1)
        val sw = ToggleSwitch(this) { v -> holder[0]?.let { onChange(v, it) } }
        holder[0] = sw
        sw.setOn(initial, false)
        r.addView(sw, LinearLayout.LayoutParams(dp(54), dp(30)).apply { leftMargin = dp(10) })
        return r
    }

    private fun segment(options: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val row = hbox()
        val tvs = ArrayList<TextView>()
        fun paint(sel: Int) {
            tvs.forEachIndexed { i, tv ->
                val on = i == sel
                tv.background = Ui.round(this, if (on) Ui.PRIMARY else Ui.BG2, 14, if (on) 0 else Ui.BORDER, 1)
                tv.setTextColor(if (on) Ui.ON else Ui.TEXT)
            }
        }
        options.forEachIndexed { i, label ->
            val tv = Ui.text(this, label, 13f, Ui.TEXT, true).apply {
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { paint(i); onPick(i) }
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) }
            }
            tvs.add(tv)
            row.addView(tv)
        }
        paint(selected)
        return row
    }

    private fun f1(x: Float) = "%.1f".format(x)

    // ------------------------------------------------------------------ siklus hidup

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        if (Auth.current(this) == null) { finish(); return }
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        @Suppress("DEPRECATION")
        if (Theme.cur.light) window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val main = vbox()
        content = vbox().apply { setPadding(dp(16), dp(12), dp(16), dp(16)) }
        scroll = ScrollView(this).apply { addView(content) }
        main.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        main.addView(navBar(), LinearLayout.LayoutParams(Ui.MATCH, dp(60)).apply {
            leftMargin = dp(12); rightMargin = dp(12); bottomMargin = dp(10); topMargin = dp(4)
        })
        root.addView(main, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        setContentView(root)

        if (BoosterStore.flag(this, "autoCache", true)) io.execute { BoosterEngine.clearCache(this) }
        showTab(0)
        BoosterService.ensureIfNeeded(this)
    }

    override fun onStart() {
        super.onStart()
        if (!::root.isInitialized) return
        Player.listeners.add(playerListener)
        refreshMusic()
    }

    override fun onStop() {
        Player.listeners.remove(playerListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!::root.isInitialized) return
        ui.removeCallbacks(ticker)
        ui.post(ticker)
        if (tab == 3) showSettings()
        refreshControls()
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        io.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (sheet != null) dismissSheet() else super.onBackPressed()
    }

    private fun navBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(this@BoosterActivity, Ui.CARD, 24, Ui.BORDER, 1)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        NAVS.forEachIndexed { i, n ->
            val tv = Ui.text(this, n, 12.5f, Ui.TEXT, true).apply {
                gravity = Gravity.CENTER; isClickable = true; setOnClickListener { showTab(i) }
            }
            navs.add(tv)
            bar.addView(tv, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }
        return bar
    }

    private fun styleNav() {
        navs.forEachIndexed { i, tv ->
            val on = i == tab
            tv.background = Ui.round(this, if (on) Ui.PRIMARY else Color.TRANSPARENT, 18)
            tv.setTextColor(if (on) Ui.ON else Ui.TEXT)
        }
    }

    private fun showTab(i: Int) {
        tab = i
        styleNav()
        when (i) {
            0 -> showHome()
            1 -> showGames()
            2 -> showBattery()
            else -> showSettings()
        }
    }

    // ------------------------------------------------------------------ data hidup

    private fun liveTick() {
        tickN++
        val n = tickN
        io.execute {
            val m = BoosterEngine.mem(this)
            val b = BoosterEngine.battery(this)
            val cpu = BoosterEngine.cpu()
            val appMb = BoosterEngine.appMemMb()
            val net = BoosterEngine.netType(this)
            var ping = lastPing
            if (tab == 0 && n % 3 == 1) ping = BoosterEngine.ping()
            ui.post {
                lastPing = ping
                ramHist.add(m.usedPct.toFloat())
                tempHist.add(((b.tempC - 20f) / 40f * 100f).coerceIn(0f, 100f))
                while (ramHist.size > 40) ramHist.removeAt(0)
                while (tempHist.size > 40) tempHist.removeAt(0)
                applyLive(m, b, cpu, appMb, ping, net)
            }
        }
    }

    private fun applyLive(m: BoosterEngine.Mem, b: BoosterEngine.Batt, cpu: Pair<Int, Int>, appMb: Float, ping: Int?, net: String) {
        val limit = BoosterStore.num(this, "tempLimit", 38)
        val (label, col) = when {
            b.tempC >= limit -> Pair("PANAS", Ui.ERR)
            b.tempC >= limit - 3 -> Pair("HANGAT", Ui.SECONDARY)
            else -> Pair("NORMAL", Ui.OK)
        }
        hStatus?.let { Ui.setPill(this, it, "$label // ${f1(b.tempC)}°C", col) }
        hAppMem?.text = "MEMORI APLIKASI: ${f1(appMb)} MB"
        hGauge?.show(m.usedPct.toFloat(), "${f1(m.usedPct.toFloat())}%", "[ RAM ]")
        hRam?.text = "${f1((m.totalMb - m.availMb) / 1024f)} / ${f1(m.totalMb / 1024f)} GB"
        hCpu?.text = (if (cpu.first > 0) "${cpu.first} MHz • " else "") + "${cpu.second} inti"
        hPing?.text = (if (ping != null) "$ping ms" else "—") + " ($net)"

        bGauge?.show(b.pct.toFloat(), "${b.pct}%", if (b.charging) "[ MENGISI ]" else "[ DIGUNAKAN ]")
        bState?.text = if (b.charging) "Mengisi daya" else "Digunakan"
        bEst?.text = if (b.charging) "Mengisi" else fmtHours(b.hoursLeft)
        bW?.text = "${f1(b.watts)} W"
        bT?.text = "${f1(b.tempC)}°C"
        bA?.text = "${b.mA} mA"
        bH?.text = b.health
        bChart?.show(ramHist.toList(), tempHist.toList())
        bStatus?.let {
            it.text = when {
                b.tempC >= limit -> "Suhu ${f1(b.tempC)}°C melewati batas $limit°C. Istirahatkan HP."
                b.tempC >= limit - 3 -> "Suhu mulai hangat (${f1(b.tempC)}°C)."
                else -> "Suhu perangkat dalam kondisi normal."
            }
        }
    }

    private fun fmtHours(h: Float?): String {
        if (h == null || h <= 0f || h > 99f) return "—"
        val hh = h.toInt()
        return "${hh}h ${((h - hh) * 60).toInt()}m"
    }

    // ------------------------------------------------------------------ tab: Beranda

    private fun showHome() {
        clear()
        content.addView(txt("[ GAME BOOSTER // TACTICAL SPACE ]", 11f, Ui.SECONDARY))
        val tr = hbox()
        tr.addView(txt("GAME BOOSTER", 26f, Ui.TEXT, true), w1())
        val st = Ui.pill(this, "NORMAL", Ui.OK)
        hStatus = st
        tr.addView(st)
        content.addView(tr, lp(2))
        content.addView(txt("Memori, suhu, dan profil game", 13f, Ui.TEXT2))
        val am = Ui.pill(this, "MEMORI APLIKASI: …", Ui.SECONDARY)
        hAppMem = am
        content.addView(am, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(8) })

        section("GAME SAYA")
        content.addView(gameStrip(), lp(8))

        // kartu RAM
        val gc = Ui.card(this)
        val gr = hbox()
        val gv = GaugeView(this)
        hGauge = gv
        gr.addView(gv, LinearLayout.LayoutParams(dp(150), dp(150)))
        val gcol = vbox().apply { setPadding(dp(14), 0, 0, 0) }
        hRam = stat(gcol, "RAM")
        hCpu = stat(gcol, "CPU")
        hPing = stat(gcol, "Ping")
        gr.addView(gcol, w1())
        gc.addView(gr)
        gc.addView(Ui.button(this, "// OPTIMALKAN //", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON, heightDp = 52) { optimize() })
        content.addView(gc, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(14); bottomMargin = dp(14) })

        section("KONTROL")
        val cr = hbox()
        val (c1, s1) = controlCard("MODE FOKUS", "Bisukan notifikasi saat main") { toggleDnd() }
        val (c2, s2) = controlCard("AI MENGAMBANG", "Tanya AI sambil main") { toggleAi() }
        focusState = s1
        aiState = s2
        cr.addView(c1, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(6) })
        cr.addView(c2, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(6) })
        content.addView(cr, lp(8))

        // AI Control Game
        val aic = vbox().apply {
            background = Ui.ripple(this@BoosterActivity, Ui.gradient(this@BoosterActivity, Ui.tint(Ui.PRIMARY, 0x40), Ui.tint(Ui.SECONDARY, 0x26), 18), 18)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            setOnClickListener { startActivity(Intent(this@BoosterActivity, AiControlActivity::class.java)) }
        }
        val aicTop = hbox()
        aicTop.addView(txt("🤖 AI CONTROL GAME", 15f, Ui.TEXT, true), w1())
        val aicPill = Ui.pill(this, "INACTIVE", Ui.TEXT2)
        aicState = aicPill
        aicTop.addView(aicPill)
        aic.addView(aicTop)
        aic.addView(txt("Pantau interaksi layar saat main Free Fire / MLBB dan dapatkan pengingat saat tidak aktif", 12f, Ui.TEXT2).apply { setPadding(0, dp(4), 0, 0) })
        content.addView(aic, lp(12))

        // musik AURALYX
        val mc = Ui.card(this)
        mc.addView(txt("🎵 AURALYX", 13f, Ui.SECONDARY, true))
        val mt = txt("", 14.5f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(4), 0, dp(8)) }
        musicTitle = mt
        mc.addView(mt)
        val mr = hbox()
        mr.addView(ctl("⏮") { Player.prev() })
        val mp = ctl("▶") { Player.toggle(this) }
        musicPlay = mp
        mr.addView(mp)
        mr.addView(ctl("⏭") { Player.next() })
        mr.addView(ctl("Buka") { startActivity(Intent(this, AuralyxActivity::class.java)) })
        mc.addView(mr)
        content.addView(mc, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10); bottomMargin = dp(14) })

        // auto-boost
        val ab = Ui.card(this)
        ab.addView(toggleRow("🎯 Auto-Boost & Deteksi Game", "Terapkan profil otomatis saat game dibuka", BoosterStore.flag(this, "auto", false)) { v, sw ->
            if (v) {
                if (!BoosterEngine.hasUsage(this)) {
                    sw.setOn(false, false)
                    toast("Aktifkan Akses Penggunaan untuk aplikasi ini, lalu nyalakan lagi")
                    startSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    return@toggleRow
                }
                BoosterStore.putFlag(this, "auto", true)
                BoosterService.start(this)
                toast("Memantau game yang kamu buka")
            } else {
                BoosterStore.putFlag(this, "auto", false)
                BoosterService.start(this) // layanan menilai ulang dan berhenti bila tidak ada yang dipantau
            }
        })
        content.addView(ab)

        // cache
        val cc = Ui.card(this)
        cc.addView(toggleRow("🧹 Pembersih Cache Otomatis", "Bersihkan cache sementara saat dibuka", BoosterStore.flag(this, "autoCache", true)) { v, _ ->
            BoosterStore.putFlag(this, "autoCache", v)
        })
        val cr2 = hbox().apply { setPadding(0, dp(8), 0, 0) }
        val ct = txt("Cache aplikasi: …", 13f, Ui.TEXT2)
        cacheText = ct
        cr2.addView(ct, w1())
        cr2.addView(ctl("Bersihkan") {
            io.execute {
                val freed = BoosterEngine.clearCache(this)
                ui.post { toast("Cache dibersihkan: ${f1(freed / 1048576f)} MB"); refreshCache() }
            }
        }, LinearLayout.LayoutParams(dp(120), dp(42)))
        cc.addView(cr2)
        content.addView(cc)

        section("RIWAYAT")
        val hist = BoosterStore.history(this)
        if (hist.isEmpty()) content.addView(txt("Belum ada riwayat. Tekan OPTIMALKAN atau MAIN pada sebuah game.", 12.5f, Ui.TEXT2), lp(8))
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        for (h in hist.take(8)) {
            val c = Ui.card(this)
            val r = hbox()
            val col = vbox()
            col.addView(txt(h.source, 14.5f, Ui.TEXT, true))
            col.addView(txt("${h.freedMb} MB RAM dibebaskan • ${f1(h.cacheMb)} MB cache dibersihkan", 12f, Ui.TEXT2))
            r.addView(col, w1())
            r.addView(txt(fmt.format(Date(h.ts)), 13f, Ui.SECONDARY, true))
            c.addView(r)
            content.addView(c, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8); bottomMargin = 0 })
        }

        refreshControls()
        refreshMusic()
        refreshCache()
    }

    private fun stat(parent: LinearLayout, label: String): TextView {
        parent.addView(txt(label, 11.5f, Ui.TEXT2).apply { setPadding(0, dp(6), 0, 0) })
        val v = txt("—", 15f, Ui.TEXT, true)
        parent.addView(v)
        return v
    }

    private fun controlCard(title: String, sub: String, click: () -> Unit): Pair<View, TextView> {
        val c = vbox().apply {
            background = Ui.ripple(this@BoosterActivity, Ui.round(this@BoosterActivity, Ui.CARD, 18, Ui.BORDER, 1), 18)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            setOnClickListener { click() }
        }
        val state = txt("[ OFF ]", 11.5f, Ui.TEXT2, true)
        c.addView(state)
        c.addView(txt(title, 15f, Ui.TEXT, true).apply { setPadding(0, dp(8), 0, 0) })
        c.addView(txt(sub, 12f, Ui.TEXT2))
        return Pair(c, state)
    }

    private fun refreshControls() {
        aicState?.let {
            val on = AiControlService.running
            Ui.setPill(this, it, if (on) "● ACTIVE" else "○ INACTIVE", if (on) Ui.OK else Ui.TEXT2)
        }
        focusState?.let {
            val on = BoosterEngine.hasDnd(this) && BoosterEngine.dndFilter(this) > NotificationManager.INTERRUPTION_FILTER_ALL
            it.text = if (on) "[ ON ]" else "[ OFF ]"
            it.setTextColor(if (on) Ui.OK else Ui.TEXT2)
        }
        aiState?.let {
            it.text = if (OverlayService.running) "[ ON ]" else "[ OFF ]"
            it.setTextColor(if (OverlayService.running) Ui.OK else Ui.TEXT2)
        }
    }

    private fun refreshMusic() {
        val t = Player.current
        musicTitle?.text = if (t != null) "${t.title} — ${t.artist}" else "Belum ada lagu. Ketuk Buka untuk memilih musik."
        musicPlay?.text = if (Player.playing) "❚❚" else "▶"
    }

    private fun refreshCache() {
        io.execute {
            val mb = BoosterEngine.cacheBytes(this) / 1048576f
            ui.post { cacheText?.text = "Cache aplikasi: ${"%.2f".format(mb)} MB" }
        }
    }

    private fun toggleDnd() {
        if (!BoosterEngine.hasDnd(this)) {
            toast("Izinkan akses Jangan Ganggu untuk aplikasi ini dulu")
            startSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            return
        }
        val on = BoosterEngine.dndFilter(this) > NotificationManager.INTERRUPTION_FILTER_ALL
        BoosterEngine.setDndFilter(
            this, if (on) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY
        )
        ui.postDelayed({ refreshControls() }, 300)
    }

    private fun toggleAi() {
        if (OverlayService.running) {
            startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
            toast("AI mengambang dimatikan")
        } else {
            if (!BoosterEngine.canOverlay(this)) {
                toast("Izinkan 'Tampil di atas aplikasi lain' dulu")
                startSettingsPkg(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                return
            }
            startForegroundService(Intent(this, OverlayService::class.java))
            toast("AI mengambang aktif: ikon bulat muncul di layar")
        }
        ui.postDelayed({ refreshControls() }, 700)
    }

    private fun optimize() {
        toast("Mengoptimalkan…")
        io.execute {
            val freed = BoosterEngine.cleanRam(this, emptySet())
            var cacheMb = 0f
            if (BoosterStore.flag(this, "autoCache", true)) cacheMb = BoosterEngine.clearCache(this) / 1048576f
            BoosterStore.addHistory(this, "Dashboard", freed, cacheMb)
            ui.post {
                toast("RAM dibebaskan: $freed MB")
                if (tab == 0) showHome()
            }
        }
    }

    // ------------------------------------------------------------------ game

    private fun tile(name: String, icon: Drawable?, onTap: () -> Unit, onHold: (() -> Unit)?): View {
        val t = vbox().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = Ui.ripple(this@BoosterActivity, Ui.round(this@BoosterActivity, Ui.CARD, 16, Ui.BORDER, 1), 16)
            setPadding(dp(8), dp(10), dp(8), dp(8))
            isClickable = true
            setOnClickListener { onTap() }
            if (onHold != null) setOnLongClickListener { onHold(); true }
        }
        if (icon != null) {
            t.addView(ImageView(this).apply { setImageDrawable(icon); scaleType = ImageView.ScaleType.FIT_CENTER }, LinearLayout.LayoutParams(dp(52), dp(52)))
        } else {
            t.addView(
                Ui.text(this, "＋", 24f, Ui.TEXT, true).apply {
                    gravity = Gravity.CENTER
                    background = Ui.round(this@BoosterActivity, Ui.BG2, 14, Ui.BORDER, 1)
                },
                LinearLayout.LayoutParams(dp(52), dp(52))
            )
        }
        t.addView(txt(name, 11f, Ui.TEXT, false).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }, LinearLayout.LayoutParams(dp(68), Ui.WRAP))
        return t
    }

    private fun gameStrip(): View {
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = hbox()
        for (g in BoosterStore.games(this)) {
            row.addView(tile(g.name, BoosterEngine.icon(this, g.pkg), { playGame(g) }, { openEditor(g) }), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = dp(8) })
        }
        row.addView(tile("TAMBAH", null, { openPicker() }, null))
        hs.addView(row)
        return hs
    }

    private fun playGame(g: GameProfile) {
        val li = packageManager.getLaunchIntentForPackage(g.pkg)
        if (li == null) { toast("${g.name} tidak ditemukan atau belum terpasang"); return }
        BoosterService.play(this, g.pkg)
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(li)
    }

    private fun showGames() {
        clear()
        content.addView(txt("[ GAME DECK // PROFILE MATRIX ]", 11f, Ui.SECONDARY))
        val tr = hbox()
        tr.addView(txt("DAFTAR GAME", 24f, Ui.TEXT, true), w1())
        tr.addView(ctl("＋ TAMBAH") { openPicker() }, LinearLayout.LayoutParams(dp(120), dp(42)))
        content.addView(tr, lp(2))
        content.addView(txt("Atur profil untuk setiap game. Ketuk MAIN untuk menerapkan profil lalu membuka game.", 12.5f, Ui.TEXT2))

        val games = BoosterStore.games(this)
        if (games.isEmpty()) {
            content.addView(txt("Belum ada game. Ketuk TAMBAH lalu pilih game dari daftar aplikasimu.", 13f, Ui.TEXT2), lp(16))
            return
        }
        for (g in games) {
            val c = Ui.card(this)
            val top = hbox()
            val ic = BoosterEngine.icon(this, g.pkg)
            if (ic != null) top.addView(ImageView(this).apply { setImageDrawable(ic) }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { rightMargin = dp(12) })
            val col = vbox()
            col.addView(txt(g.name, 16f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            col.addView(txt("[ ${g.modeLabel()} // ${g.hz} Hz ]", 12f, Ui.SECONDARY, true))
            top.addView(col, w1())
            top.addView(ctl("⚙") { openEditor(g) }, LinearLayout.LayoutParams(dp(48), dp(42)))
            c.addView(top)
            val chips = ArrayList<String>()
            if (g.lastPlayMin > 0) chips.add("Main ${g.lastPlayMin}m")
            if (g.dnd) chips.add("DND")
            if (g.ping) chips.add("Ping")
            if (g.pauseSync) chips.add("Jeda Sync")
            if (g.cleanRam) chips.add("Bersih RAM")
            if (g.brightness > 0) chips.add("Kunci ${g.brightness}%")
            if (g.restore) chips.add("Balik Normal")
            if (chips.isNotEmpty()) c.addView(txt(chips.joinToString("  •  "), 12f, Ui.TEXT2).apply { setPadding(0, dp(10), 0, 0) })
            c.addView(Ui.button(this, "▶ MAIN", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON, heightDp = 48) { playGame(g) })
            content.addView(c, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12); bottomMargin = 0 })
        }
    }

    // ------------------------------------------------------------------ lembar (sheet)

    private fun dismissSheet() {
        sheet?.let { try { root.removeView(it) } catch (_: Exception) {} }
        sheet = null
    }

    private fun openSheet(title: String, body: View, maxFrac: Float = 0.8f) {
        dismissSheet()
        val dim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(160, 0, 0, 0)); isClickable = true; setOnClickListener { dismissSheet() }
        }
        val card = vbox().apply {
            background = Ui.round(this@BoosterActivity, Ui.BG, 24, Ui.PRIMARY, 2)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
        }
        card.addView(txt(title, 16f, Ui.TEXT, true))
        val sv = MaxScroll(this, (resources.displayMetrics.heightPixels * maxFrac).toInt())
        sv.addView(body)
        card.addView(sv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })
        dim.addView(card, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM).apply {
            leftMargin = dp(10); rightMargin = dp(10); bottomMargin = dp(10)
        })
        sheet = dim
        root.addView(dim, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    private fun brStep(v: Int, d: Int): Int {
        val n = if (v == 0 && d > 0) 30 else v + d
        return if (n < 30) 0 else n.coerceAtMost(100)
    }

    private fun openEditor(g: GameProfile) {
        val body = vbox()
        body.addView(txt("Mode", 13f, Ui.TEXT2), lp(6))
        body.addView(segment(listOf("HEMAT", "SEIMBANG", "PERFORMA"), g.mode) { g.mode = it }, lp(6))
        body.addView(txt("Refresh rate yang diminta (jika HP mendukung)", 13f, Ui.TEXT2), lp(14))
        val hzs = listOf(60, 90, 120)
        body.addView(segment(hzs.map { "$it Hz" }, hzs.indexOf(g.hz).coerceAtLeast(0)) { g.hz = hzs[it] }, lp(6))
        body.addView(toggleRow("Mode Fokus (Jangan Ganggu)", "Bisukan notifikasi selama main", g.dnd) { v, _ -> g.dnd = v }, lp(10))
        body.addView(toggleRow("Tampilkan ping di HUD", "Ukur latensi jaringan saat main", g.ping) { v, _ -> g.ping = v })
        body.addView(toggleRow("Jeda sinkronisasi", "Hentikan sinkron akun otomatis", g.pauseSync) { v, _ -> g.pauseSync = v })
        body.addView(toggleRow("Bersihkan RAM sebelum main", "Hentikan proses latar aplikasi lain", g.cleanRam) { v, _ -> g.cleanRam = v })
        body.addView(toggleRow("Balik normal setelah game ditutup", "Kembalikan semua pengaturan", g.restore) { v, _ -> g.restore = v })

        val brRow = hbox().apply { setPadding(0, dp(10), 0, 0) }
        val brText = txt("", 14f, Ui.TEXT, true)
        fun brLabel() { brText.text = if (g.brightness == 0) "Kunci kecerahan: mati" else "Kunci kecerahan: ${g.brightness}%" }
        brLabel()
        brRow.addView(brText, w1())
        brRow.addView(ctl("−") { g.brightness = brStep(g.brightness, -10); brLabel() }, LinearLayout.LayoutParams(dp(56), dp(42)))
        brRow.addView(ctl("＋") { g.brightness = brStep(g.brightness, 10); brLabel() }, LinearLayout.LayoutParams(dp(56), dp(42)))
        body.addView(brRow)

        val actions = hbox().apply { setPadding(0, dp(14), 0, 0) }
        actions.addView(ctl("Hapus game") {
            BoosterStore.remove(this, g.pkg); dismissSheet(); showTab(tab)
        })
        actions.addView(Ui.button(this, "Simpan", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 14), Ui.ON, heightDp = 44) {
            BoosterStore.upsert(this, g); dismissSheet(); showTab(tab)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) } })
        body.addView(actions)
        openSheet(g.name, body)
    }

    private fun openPicker() {
        val body = vbox()
        val et = EditText(this).apply {
            hint = "Cari aplikasi…"
            setHintTextColor(Ui.HINT)
            setTextColor(Ui.TEXT)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            background = Ui.inputBg(this@BoosterActivity)
            setPadding(dp(14), 0, dp(14), 0)
        }
        body.addView(et, LinearLayout.LayoutParams(Ui.MATCH, dp(46)).apply { topMargin = dp(6) })
        val list = vbox()
        body.addView(list, lp(6))
        list.addView(txt("Memuat daftar aplikasi…", 13f, Ui.TEXT2))
        io.execute {
            val have = BoosterStore.games(this).map { it.pkg }.toSet()
            val apps = BoosterEngine.launchableApps(this).filter { !it.system && it.pkg !in have && it.pkg != packageName }
            ui.post {
                fun render(q: String) {
                    list.removeAllViews()
                    val f = if (q.isBlank()) apps else apps.filter { it.label.contains(q, true) }
                    if (f.isEmpty()) list.addView(txt("Tidak ada aplikasi yang cocok.", 13f, Ui.TEXT2))
                    for (a in f.take(120)) {
                        val r = hbox().apply {
                            setPadding(0, dp(6), 0, dp(6)); isClickable = true
                            setOnClickListener {
                                BoosterStore.upsert(this@BoosterActivity, GameProfile(a.pkg, a.label))
                                dismissSheet(); showTab(tab)
                                toast("${a.label} ditambahkan")
                            }
                        }
                        val ic = BoosterEngine.icon(this, a.pkg)
                        if (ic != null) r.addView(ImageView(this).apply { setImageDrawable(ic) }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) })
                        r.addView(txt(a.label, 14.5f, Ui.TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, w1())
                        list.addView(r)
                    }
                }
                render("")
                et.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) { render(s?.toString() ?: "") }
                })
            }
        }
        openSheet("Tambah game", body, 0.75f)
    }

    // ------------------------------------------------------------------ tab: Baterai

    private fun miniStat(label: String): Pair<View, TextView> {
        val c = vbox().apply {
            background = Ui.round(this@BoosterActivity, Ui.CARD, 18, Ui.BORDER, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val v = txt("—", 18f, Ui.TEXT, true)
        c.addView(v)
        c.addView(txt(label, 11.5f, Ui.TEXT2))
        return Pair(c, v)
    }

    private fun showBattery() {
        clear()
        content.addView(txt("[ POWER CORE // THERMAL TELEMETRY ]", 11f, Ui.SECONDARY))
        content.addView(txt("BATERAI", 26f, Ui.TEXT, true), lp(2))
        content.addView(txt("Daya, suhu, dan batas peringatan", 13f, Ui.TEXT2))

        val top = Ui.card(this)
        val tr = hbox()
        val g = GaugeView(this)
        bGauge = g
        tr.addView(g, LinearLayout.LayoutParams(dp(140), dp(140)))
        val col = vbox().apply { setPadding(dp(14), 0, 0, 0) }
        val st = txt("—", 16f, Ui.TEXT, true)
        bState = st
        col.addView(st)
        col.addView(txt("Estimasi pakai", 11.5f, Ui.TEXT2).apply { setPadding(0, dp(10), 0, 0) })
        val est = txt("—", 20f, Ui.SECONDARY, true)
        bEst = est
        col.addView(est)
        tr.addView(col, w1())
        top.addView(tr)
        content.addView(top, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12); bottomMargin = dp(12) })

        val (c1, v1) = miniStat("DAYA")
        val (c2, v2) = miniStat("SUHU")
        val (c3, v3) = miniStat("ARUS")
        val (c4, v4) = miniStat("KESEHATAN")
        bW = v1; bT = v2; bA = v3; bH = v4
        val r1 = hbox()
        r1.addView(c1, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(6) })
        r1.addView(c2, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(6) })
        val r2 = hbox()
        r2.addView(c3, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = dp(6) })
        r2.addView(c4, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(6) })
        content.addView(r1)
        content.addView(r2, lp(12))

        val cc = Ui.card(this)
        val hr = hbox()
        hr.addView(txt("GRAFIK SUHU & BEBAN", 13.5f, Ui.TEXT, true), w1())
        hr.addView(txt("● RAM ", 11.5f, Ui.PRIMARY, true))
        hr.addView(txt("● °C", 11.5f, Ui.SECONDARY, true))
        cc.addView(hr)
        val ch = LineChartView(this)
        bChart = ch
        cc.addView(ch, LinearLayout.LayoutParams(Ui.MATCH, dp(150)).apply { topMargin = dp(10) })
        content.addView(cc, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12); bottomMargin = dp(14) })

        val ac = Ui.card(this)
        val limit = BoosterStore.num(this, "tempLimit", 38)
        val limText = txt("Batas suhu: $limit°C", 14f, Ui.SECONDARY, true)
        ac.addView(toggleRow("🔔 Peringatan Suhu", "Kirim notifikasi saat suhu melewati batas", BoosterStore.flag(this, "tempAlert", false)) { v, _ ->
            BoosterStore.putFlag(this, "tempAlert", v)
            BoosterService.start(this)
            toast(if (v) "Peringatan suhu aktif" else "Peringatan suhu dimatikan")
        })
        ac.addView(limText, lp(8))
        val sb = SeekBar(this).apply {
            max = 15 // 30..45 °C
            progress = (limit - 30).coerceIn(0, 15)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    limText.text = "Batas suhu: ${p + 30}°C"
                    if (fromUser) BoosterStore.putNum(this@BoosterActivity, "tempLimit", p + 30)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        ac.addView(sb, lp(4))
        content.addView(ac)

        section("STATUS SUHU")
        val ss = txt("—", 14f, Ui.TEXT).apply {
            background = Ui.round(this@BoosterActivity, Ui.CARD, 16, Ui.BORDER, 1)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        bStatus = ss
        content.addView(ss, lp(8))
        bChart?.show(ramHist.toList(), tempHist.toList())
    }

    // ------------------------------------------------------------------ tab: Setelan

    private fun permRow(label: String, ok: Boolean, go: () -> Unit): View {
        val r = hbox().apply { setPadding(0, dp(10), 0, dp(10)); isClickable = true; setOnClickListener { go() } }
        r.addView(txt(label, 14f, Ui.TEXT), w1())
        r.addView(txt(if (ok) "✓ Diizinkan" else "Izinkan ›", 13f, if (ok) Ui.OK else Ui.ERR, true))
        return r
    }

    private fun showSettings() {
        clear()
        content.addView(txt("[ SYSTEM CONFIG // TACTICAL CONSOLE ]", 11f, Ui.SECONDARY))
        content.addView(txt("SETELAN BOOSTER", 24f, Ui.TEXT, true), lp(2))
        content.addView(txt("Overlay game, FPS, dan izin", 13f, Ui.TEXT2))

        section("OVERLAY GAME")
        val oc = Ui.card(this)
        oc.addView(toggleRow("Mini HUD", "RAM, suhu, ping, dan FPS saat main. Geser HUD ke mana saja, ketuk 2x = kembali ke pojok", BoosterStore.flag(this, "hud", false)) { v, sw ->
            if (v && !BoosterEngine.canOverlay(this)) {
                sw.setOn(false, false)
                toast("Izinkan 'Tampil di atas aplikasi lain' dulu")
                startSettingsPkg(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            } else BoosterStore.putFlag(this, "hud", v)
        })
        oc.addView(toggleRow("Crosshair (titik bidik)", "Titik bidik di tengah layar saat main game FPS", BoosterStore.flag(this, "cross", false)) { v, sw ->
            if (v && !BoosterEngine.canOverlay(this)) {
                sw.setOn(false, false)
                toast("Izinkan 'Tampil di atas aplikasi lain' dulu")
                startSettingsPkg(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            } else BoosterStore.putFlag(this, "cross", v)
        })
        oc.addView(toggleRow("Bola Game Space", "Bola mengambang saat main game. Ketuk = panel Game Space, tahan = sembunyikan sampai game berikutnya", BoosterStore.flag(this, "ball", true)) { v, sw ->
            if (v && !BoosterEngine.canOverlay(this)) {
                sw.setOn(false, false)
                toast("Izinkan 'Tampil di atas aplikasi lain' dulu")
                startSettingsPkg(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            } else BoosterStore.putFlag(this, "ball", v)
        })
        oc.addView(txt("Bentuk crosshair", 13f, Ui.TEXT2), lp(10))
        oc.addView(segment(listOf("Silang", "Lingkaran", "Panah", "Titik"), BoosterStore.num(this, "crossShape", 0)) {
            BoosterStore.putNum(this, "crossShape", it)
        }, lp(6))
        oc.addView(txt("Warna crosshair", 13f, Ui.TEXT2), lp(10))
        val cr = hbox()
        val sel = BoosterStore.num(this, "crossColor", 2).coerceIn(0, 3)
        val dots = ArrayList<View>()
        fun paintDots(s: Int) {
            dots.forEachIndexed { i, d ->
                d.background = Ui.round(this, CROSS_COLORS[i], 18, if (i == s) Ui.TEXT else 0, 3)
            }
        }
        for (i in 0..3) {
            val d = View(this).apply {
                isClickable = true
                setOnClickListener { BoosterStore.putNum(this@BoosterActivity, "crossColor", i); paintDots(i) }
            }
            dots.add(d)
            cr.addView(d, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(12) })
        }
        paintDots(sel)
        oc.addView(cr, lp(8))
        content.addView(oc)

        section("FPS & PING")
        val fc = Ui.card(this)
        fc.addView(txt(
            "FPS game dibaca lewat ADB nirkabel (pairing di halaman Fitur), karena Android tidak mengizinkan aplikasi biasa membaca FPS aplikasi lain. " +
                "Ping diukur dengan waktu sambung TCP ke 1.1.1.1.", 12.5f, Ui.TEXT2
        ))
        val adbLine = txt(if (AdbHelper.connected) "ADB: terhubung ✓" else "ADB: belum terhubung (FPS tampil —)", 13.5f, if (AdbHelper.connected) Ui.OK else Ui.ERR, true)
        fc.addView(adbLine, lp(8))
        fc.addView(Ui.button(this, "Hubungkan ADB", Ui.round(this, Ui.BG2, 16, Ui.SECONDARY, 1), Ui.SECONDARY, heightDp = 46) {
            toast("Menghubungkan ADB…")
            io.execute {
                val ok = AdbHelper.connect(this)
                ui.post { toast(if (ok) "ADB terhubung" else "ADB gagal: ${AdbHelper.lastError.take(120)}"); if (tab == 3) showSettings() }
            }
        })
        content.addView(fc)

        section("IZIN")
        val pc = Ui.card(this)
        pc.addView(permRow("Akses Jangan Ganggu (Mode Fokus)", BoosterEngine.hasDnd(this)) { startSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) })
        pc.addView(permRow("Tampil di atas aplikasi lain (HUD, AI)", BoosterEngine.canOverlay(this)) { startSettingsPkg(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) })
        pc.addView(permRow("Ubah setelan sistem (kunci kecerahan)", BoosterEngine.canWriteSettings(this)) { startSettingsPkg(Settings.ACTION_MANAGE_WRITE_SETTINGS) })
        pc.addView(permRow("Akses penggunaan (deteksi game otomatis)", BoosterEngine.hasUsage(this)) { startSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) })
        pc.addView(permRow("Notifikasi", BoosterEngine.notificationsOn(this)) {
            try {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            } catch (_: Exception) { startSettings(Settings.ACTION_SETTINGS) }
        })
        content.addView(pc)

        section("CATATAN")
        content.addView(txt(
            "• Optimalkan menghentikan proses latar aplikasi lain lewat API resmi Android tanpa root; hasilnya bisa kecil karena Android memuat ulang sebagian proses.\n" +
                "• Grafik, FPS, dan kualitas di dalam game tidak bisa diubah dari luar game. Refresh rate hanya berpengaruh di HP yang mendukung pengaturannya.\n" +
                "• Tanpa izin Akses Penggunaan, profil tetap diterapkan lewat tombol MAIN, tetapi pengembalian otomatis butuh izin itu (atau tekan 'Balik normal' di notifikasi).",
            12.5f, Ui.TEXT2
        ), lp(8))
    }
}
