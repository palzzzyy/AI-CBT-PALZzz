package com.wabot.ai

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AI Control Game (menu Game Booster): saklar, status, interval, indikator aktivitas layar,
 * Start/Stop, pilihan game, izin, dan log aktivitas AI.
 */
class AiControlActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var content: LinearLayout

    private var statusPill: TextView? = null
    private var ring: IdleRingView? = null
    private var tvAi: TextView? = null
    private var tvGame: TextView? = null
    private var tvScreen: TextView? = null
    private var tvSensor: TextView? = null
    private var barFill: View? = null
    private var barText: TextView? = null
    private var btnStart: TextView? = null
    private var btnStop: TextView? = null
    private var mainSwitch: ToggleSwitch? = null
    private var permBox: LinearLayout? = null
    private var logBox: LinearLayout? = null
    private var shownLogVersion = -1
    // v2: kontroler & Idle Activity Assistant
    private var tvPad: TextView? = null
    private var tvPadSensor: TextView? = null
    private var stickFill: View? = null
    private var tvStick: TextView? = null
    private var tvCaps: TextView? = null
    private var tvLastSig: TextView? = null
    private var tvStage: TextView? = null
    private var tvNext: TextView? = null
    private var tvStats: TextView? = null
    private var livePill: TextView? = null
    private var lastAccState: Boolean? = null
    private val realtime: () -> Unit = { live() }
    private val AUTO_TOL_TEXT = AiControlService.AUTO_TOL_SEC

    private val ticker = object : Runnable {
        override fun run() { live(); ui.postDelayed(this, 500L) }
    }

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
        r.addView(View(this).apply { background = Ui.round(this@AiControlActivity, Ui.PRIMARY, 3) },
            LinearLayout.LayoutParams(dp(4), dp(18)).apply { rightMargin = dp(10) })
        r.addView(txt(t, 13.5f, Ui.TEXT, true))
        content.addView(r, lp(16))
    }

    private fun card(): LinearLayout = Ui.card(this).also {
        it.layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) }
    }

    private fun toggleRow(title: String, sub: String, initial: Boolean, onChange: (Boolean, ToggleSwitch) -> Unit): Pair<View, ToggleSwitch> {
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
        return Pair(r, sw)
    }

    private fun flagRow(parent: LinearLayout, title: String, sub: String, key: String, def: Boolean) {
        parent.addView(toggleRow(title, sub, AiControlStore.flag(this, key, def)) { v, _ -> AiControlStore.putFlag(this, key, v) }.first)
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
            }
            tvs.add(tv)
            row.addView(tv, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }
        paint(selected)
        return row
    }

    private fun openSettings(action: String, withPkg: Boolean) {
        try {
            startActivity(if (withPkg) Intent(action, Uri.parse("package:$packageName")) else Intent(action))
        } catch (_: Exception) {
            try { startActivity(Intent(action)) } catch (_: Exception) { toast("Halaman pengaturan tidak tersedia di HP ini") }
        }
    }

    // ------------------------------------------------------------------ izin

    private fun canOverlay() = Settings.canDrawOverlays(this)
    private fun hasUsage() = BoosterEngine.hasUsage(this)
    private fun hasNotif(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) return false
        return BoosterEngine.notificationsOn(this)
    }

    private fun askNotif() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 41)
        } else {
            try {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            } catch (_: Exception) { toast("Buka Pengaturan > Aplikasi > notifikasi untuk aplikasi ini") }
        }
    }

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

        content = vbox().apply { setPadding(dp(16), dp(12), dp(16), dp(24)) }
        val scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG); addView(content) }
        setContentView(scroll)
        build()
    }

    override fun onResume() {
        super.onResume()
        if (!::content.isInitialized) return
        renderPerms()
        AiControlStore.listeners.add(realtime)
        ui.removeCallbacks(ticker)
        ui.post(ticker)
    }

    override fun onPause() {
        AiControlStore.listeners.remove(realtime)
        ui.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        renderPerms()
    }

    // ------------------------------------------------------------------ tampilan

    private fun build() {
        // ---- judul
        val back = hbox()
        back.addView(txt("‹ Game Booster", 13f, Ui.SECONDARY, true).apply { setPadding(0, dp(4), dp(12), dp(4)); setOnClickListener { finish() } })
        content.addView(back)
        content.addView(txt("[ GAME BOOSTER // AI CONTROL ]", 11f, Ui.SECONDARY), lp(6))
        val tr = hbox()
        tr.addView(txt("AI CONTROL GAME", 24f, Ui.TEXT, true), w1())
        val pill = Ui.pill(this, "INACTIVE", Ui.TEXT2)
        statusPill = pill
        tr.addView(pill)
        content.addView(tr, lp(2))
        content.addView(txt("Pendamping AI untuk Free Fire & Mobile Legends: memantau interaksi layar dan mengingatkanmu saat tidak aktif.", 13f, Ui.TEXT2), lp(4))

        // ---- kartu status utama
        val hero = card()
        val hr = hbox()
        val rv = IdleRingView(this)
        ring = rv
        hr.addView(rv, LinearLayout.LayoutParams(dp(150), dp(150)))
        val info = vbox().apply { setPadding(dp(14), 0, 0, 0) }
        tvAi = stat(info, "Status AI")
        tvGame = stat(info, "Game")
        tvScreen = stat(info, "Layar")
        tvSensor = stat(info, "Sensor sentuh")
        hr.addView(info, w1())
        hero.addView(hr)

        val (swRow, sw) = toggleRow("🤖 AI Control Game", "Saklar utama fitur (ON/OFF)", AiControlStore.enabled(this)) { v, s ->
            if (v) {
                AiControlStore.setEnabled(this, true)
                toast("AI Control Game ON. Tekan START untuk mulai memantau.")
            } else {
                AiControlStore.setEnabled(this, false)
                AiControlService.stop(this)
                s.setOn(false, false)
            }
            live()
        }
        mainSwitch = sw
        hero.addView(swRow, lp(10))

        val br = hbox()
        val start = Ui.button(this, "▶ START", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON, heightDp = 50) { startAi() }
        val stop = Ui.button(this, "■ STOP", Ui.round(this, Ui.BG2, 16, Ui.ERR, 2), Ui.ERR, heightDp = 50) { stopAi() }
        btnStart = start
        btnStop = stop
        br.addView(start, LinearLayout.LayoutParams(0, dp(50), 1f).apply { rightMargin = dp(6) })
        br.addView(stop, LinearLayout.LayoutParams(0, dp(50), 1f).apply { leftMargin = dp(6) })
        hero.addView(br, lp(6))
        content.addView(hero)

        // ---- indikator aktivitas layar
        section("INDIKATOR AKTIVITAS LAYAR")
        val ac = card()
        val track = FrameLayout(this).apply { background = Ui.round(this@AiControlActivity, Ui.BG2, 10, Ui.BORDER, 1) }
        val fill = View(this).apply { background = Ui.round(this@AiControlActivity, Ui.OK, 10); pivotX = 0f; scaleX = 0f }
        barFill = fill
        track.addView(fill, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        ac.addView(track, LinearLayout.LayoutParams(Ui.MATCH, dp(16)))
        val bt = txt("—", 12.5f, Ui.TEXT2).apply { setPadding(0, dp(8), 0, 0) }
        barText = bt
        ac.addView(bt)
        val ls = txt("Sinyal terakhir: —", 12.5f, Ui.TEXT, true).apply { setPadding(0, dp(4), 0, 0) }
        tvLastSig = ls
        ac.addView(ls)
        content.addView(ac)

        // ---- joystick & kontroler
        section("JOYSTICK & KONTROLER")
        val jc = card()
        val pr = hbox()
        val pcol = vbox()
        pcol.addView(txt("Gamepad fisik", 11.5f, Ui.TEXT2))
        val pn = txt("—", 14f, Ui.TEXT, true)
        tvPad = pn
        pcol.addView(pn)
        pr.addView(pcol, w1())
        val scol = vbox()
        scol.addView(txt("Sensor kontroler", 11.5f, Ui.TEXT2))
        val ps = txt("—", 14f, Ui.TEXT, true)
        tvPadSensor = ps
        scol.addView(ps)
        pr.addView(scol, w1())
        jc.addView(pr)
        jc.addView(txt("Aktivitas joystick", 11.5f, Ui.TEXT2), lp(12))
        val strack = FrameLayout(this).apply { background = Ui.round(this@AiControlActivity, Ui.BG2, 10, Ui.BORDER, 1) }
        val sfill = View(this).apply { background = Ui.round(this@AiControlActivity, Ui.SECONDARY, 10); pivotX = 0f; scaleX = 0f }
        stickFill = sfill
        strack.addView(sfill, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        jc.addView(strack, LinearLayout.LayoutParams(Ui.MATCH, dp(12)).apply { topMargin = dp(6) })
        val st = txt("—", 12.5f, Ui.TEXT2).apply { setPadding(0, dp(6), 0, 0) }
        tvStick = st
        jc.addView(st)
        val caps = txt("—", 12.5f, Ui.TEXT, false).apply { setLineSpacing(0f, 1.2f) }
        tvCaps = caps
        jc.addView(caps, lp(10))
        flagRow(jc, "🎮 Konfirmasi lewat tombol gamepad", "Saat tahap mungkin idle, minta tekan tombol apa saja (berfungsi di semua versi Android)", "padCheck", true)
        flagRow(jc, "⏱ Toleransi otomatis untuk gamepad", "+$AUTO_TOL_TEXT dtk bila joystick analog tidak bisa dibaca di HP ini", "autoTol", true)
        jc.addView(txt(
            "Joystick virtual di layar game adalah bagian dari game dan tidak bisa dibaca aplikasi lain, " +
                "jadi dihitung lewat sentuhan dan dibantu Toleransi joystick.", 12f, Ui.TEXT2
        ), lp(8))
        content.addView(jc)

        // ---- interval
        section("INTERVAL PEMERIKSAAN")
        val ic = card()
        ic.addView(txt("Ingatkan bila layar tidak disentuh selama:", 13f, Ui.TEXT2))
        val opts = listOf(30, 45, 60)
        ic.addView(segment(opts.map { "$it detik" }, opts.indexOf(AiControlStore.interval(this)).coerceAtLeast(0)) { i ->
            AiControlStore.setInterval(this, opts[i])
        }, lp(10))
        ic.addView(txt("Pengingat diulang setiap kelipatan interval (maks ${AiControlService.MAX_REMINDERS}x) dan berhenti otomatis saat kamu menyentuh layar.", 12f, Ui.TEXT2), lp(10))
        content.addView(ic)

        // ---- Idle Activity Assistant
        section("IDLE ACTIVITY ASSISTANT")
        val ia = card()
        val sr = hbox()
        val c1 = vbox()
        c1.addView(txt("Tahap", 11.5f, Ui.TEXT2))
        val stg = txt("—", 14f, Ui.TEXT, true)
        tvStage = stg
        c1.addView(stg)
        sr.addView(c1, w1())
        val c2 = vbox()
        c2.addView(txt("Tindakan berikutnya", 11.5f, Ui.TEXT2))
        val nx = txt("—", 14f, Ui.TEXT, true)
        tvNext = nx
        c2.addView(nx)
        sr.addView(c2, w1())
        ia.addView(sr)
        val sts = txt("—", 12.5f, Ui.TEXT2).apply { setPadding(0, dp(8), 0, 0) }
        tvStats = sts
        ia.addView(sts)
        ia.addView(txt("Toleransi joystick (tambahan waktu sebelum pengingat pertama):", 13f, Ui.TEXT2), lp(12))
        val tols = listOf(0, 10, 20)
        ia.addView(segment(tols.map { if (it == 0) "Tanpa" else "+$it dtk" }, tols.indexOf(AiControlStore.tolerance(this)).coerceAtLeast(0)) { i ->
            AiControlStore.setTolerance(this, tols[i])
        }, lp(8))
        ia.addView(txt("Berguna saat jempol menahan joystick layar lama: Android hanya melaporkan sentuhan baru, bukan jari yang ditahan.", 12f, Ui.TEXT2), lp(8))
        flagRow(ia, "⏳ Peringatan awal", "Banner singkat 10 detik sebelum pengingat pertama", "warnEarly", false)
        content.addView(ia)

        // ---- game
        section("GAME YANG DIPANTAU")
        val gc = card()
        for ((pkg, name) in AiGames.KNOWN) {
            val inst = AiGames.installed(this, pkg)
            flagRow(gc, name, if (inst) "Terpasang • $pkg" else "Belum terpasang • $pkg", "g_$pkg", true)
        }
        flagRow(gc, "Game lain di daftar Game Booster", "Ikut pantau game yang kamu tambahkan di Game Booster", "boosterGames", false)
        content.addView(gc)

        // ---- AI assistance
        section("AI ASSISTANCE")
        val oc = card()
        flagRow(oc, "📳 Getar saat mengingatkan", "Getaran singkat bersama notifikasi", "vibrate", true)
        flagRow(oc, "💬 Banner di layar", "Pesan singkat di atas game (tidak bisa disentuh, tidak menghalangi)", "banner", true)
        flagRow(oc, "⏹ Berhenti otomatis", "Matikan AI bila game tidak dibuka lagi selama 3 menit", "autoStop", false)
        content.addView(oc)

        // ---- izin
        section("IZIN ANDROID")
        val pc = card()
        permBox = pc
        content.addView(pc)
        renderPerms()

        // ---- log
        val lh = hbox()
        val lt = hbox()
        lt.addView(View(this).apply { background = Ui.round(this@AiControlActivity, Ui.PRIMARY, 3) },
            LinearLayout.LayoutParams(dp(4), dp(18)).apply { rightMargin = dp(10) })
        lt.addView(txt("LOG AKTIVITAS AI", 13.5f, Ui.TEXT, true))
        lh.addView(lt, w1())
        val lv = Ui.pill(this, "○ OFFLINE", Ui.TEXT2)
        livePill = lv
        lh.addView(lv)
        lh.addView(txt("Hapus", 13f, Ui.SECONDARY, true).apply {
            setPadding(dp(12), dp(6), 0, dp(6))
            setOnClickListener { AiControlStore.clearLogs(this@AiControlActivity); renderLogs() }
        })
        content.addView(lh, lp(16))
        val lc = card()
        logBox = lc
        content.addView(lc)
        renderLogs()

        // ---- batasan
        val nc = card()
        nc.addView(txt("🛡 Aman & sesuai aturan", 13.5f, Ui.TEXT, true))
        nc.addView(txt(
            "AI Control Game hanya membaca \"ada sentuhan atau tidak\" dan game mana yang terbuka. " +
                "AI tidak mengirim sentuhan otomatis, tidak menghindari sistem AFK, tidak membaca/mengubah memori game, " +
                "tidak memodifikasi APK, dan tidak butuh root.", 12.5f, Ui.TEXT2
        ), lp(6))
        content.addView(nc)
    }

    private fun stat(parent: LinearLayout, label: String): TextView {
        parent.addView(txt(label, 11.5f, Ui.TEXT2).apply { setPadding(0, dp(5), 0, 0) })
        val v = txt("—", 14f, Ui.TEXT, true).apply { maxLines = 2 }
        parent.addView(v)
        return v
    }

    private fun renderPerms() {
        val box = permBox ?: return
        box.removeAllViews()
        fun row(title: String, why: String, ok: Boolean, required: Boolean, fix: () -> Unit) {
            val r = hbox().apply { setPadding(0, dp(6), 0, dp(6)) }
            val col = vbox()
            col.addView(txt((if (ok) "✓ " else "✗ ") + title + (if (required) " (wajib)" else " (disarankan)"), 14f, if (ok) Ui.OK else if (required) Ui.ERR else Ui.SECONDARY, true))
            col.addView(txt(why, 12f, Ui.TEXT2))
            r.addView(col, w1())
            if (!ok) r.addView(Ui.text(this, "Izinkan", 13f, Ui.ON, true).apply {
                gravity = Gravity.CENTER
                background = Ui.round(this@AiControlActivity, Ui.PRIMARY, 12)
                setPadding(dp(12), 0, dp(12), 0)
                setOnClickListener { fix() }
            }, LinearLayout.LayoutParams(Ui.WRAP, dp(36)).apply { leftMargin = dp(10) })
            box.addView(r)
        }
        row(
            "Tampil di atas aplikasi lain",
            "Untuk sensor sentuh 1 piksel (sistem hanya memberi tahu ada sentuhan, tanpa posisi) dan banner pengingat.",
            canOverlay(), true
        ) { openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true) }
        row(
            "Akses Penggunaan",
            "Untuk mengetahui apakah Free Fire / MLBB sedang di layar. Tanpa izin ini AI memantau semua layar.",
            hasUsage(), false
        ) { openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS, false) }
        row(
            "Notifikasi",
            "Untuk menampilkan pengingat saat kamu tidak aktif dan status AI di bilah notifikasi.",
            hasNotif(), false
        ) { askNotif() }
        val acc = AiInputService.isEnabled(this)
        lastAccState = acc
        row(
            "Sensor kontroler (Aksesibilitas)",
            "Pilih \"AI Control Game - Sensor Kontroler\" lalu aktifkan. Hanya mengamati ada tidaknya tombol gamepad/keyboard & joystick; tombol tetap diteruskan ke game.",
            acc, false
        ) {
            toast("Pilih 'AI Control Game - Sensor Kontroler' lalu aktifkan")
            AiInputService.openSettings(this)
        }
    }

    private fun renderLogs() {
        val box = logBox ?: return
        shownLogVersion = AiControlStore.version
        box.removeAllViews()
        val list = AiControlStore.logs(this)
        if (list.isEmpty()) {
            box.addView(txt("Belum ada aktivitas. Nyalakan saklar lalu tekan START.", 12.5f, Ui.TEXT2))
            return
        }
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        for ((i, e) in list.take(40).withIndex()) {
            val r = hbox().apply { gravity = Gravity.TOP; setPadding(0, if (i == 0) 0 else dp(8), 0, 0) }
            val c = when (e.level) {
                AiControlStore.L_OK -> Ui.OK
                AiControlStore.L_WARN -> Ui.ERR
                else -> Ui.SECONDARY
            }
            r.addView(View(this).apply { background = Ui.round(this@AiControlActivity, c, 4) },
                LinearLayout.LayoutParams(dp(8), dp(8)).apply { topMargin = dp(5); rightMargin = dp(10) })
            r.addView(txt(e.msg, 12.5f, Ui.TEXT), w1())
            r.addView(txt(fmt.format(Date(e.ts)), 11.5f, Ui.TEXT2).apply { setPadding(dp(8), 0, 0, 0) })
            box.addView(r)
        }
    }

    // ------------------------------------------------------------------ aksi

    private fun startAi() {
        if (!AiControlStore.enabled(this)) { toast("Nyalakan saklar AI Control Game dulu"); return }
        if (AiControlService.running) { toast("AI Control Game sudah berjalan"); return }
        if (!canOverlay()) {
            toast("Izinkan 'Tampil di atas aplikasi lain' agar AI bisa mendeteksi sentuhan")
            openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
            return
        }
        if (AiGames.targets(this).isEmpty() && hasUsage()) { toast("Pilih minimal satu game yang dipantau"); return }
        if (!hasNotif()) askNotif()
        if (!hasUsage()) toast("Tanpa Akses Penggunaan, AI memantau semua layar (bukan hanya game)")
        AiControlService.start(this)
        toast("AI aktif. Buka Free Fire / MLBB, AI akan memantau otomatis.")
        ui.postDelayed({ live() }, 400)
    }

    private fun stopAi() {
        if (!AiControlService.running) { toast("AI Control Game belum berjalan"); return }
        AiControlService.stop(this)
        toast("AI Control Game dihentikan")
        ui.postDelayed({ live() }, 400)
    }

    // ------------------------------------------------------------------ pembaruan real-time

    private fun live() {
        val running = AiControlService.running
        val st = if (running) AiControlService.state else AiControlService.ST_OFF
        val enabled = AiControlStore.enabled(this)
        val iv = AiControlStore.interval(this)

        statusPill?.let { Ui.setPill(this, it, if (running) "● ACTIVE" else "○ INACTIVE", if (running) Ui.OK else Ui.TEXT2) }
        tvAi?.text = if (running) "Active • ${AiControlService.stateLabel(st)}" else if (enabled) "Inactive • siap START" else "Inactive • saklar OFF"
        tvAi?.setTextColor(if (running) Ui.OK else Ui.TEXT)
        tvGame?.text = when {
            !running -> "—"
            !AiControlService.usageMode -> "Semua layar"
            AiControlService.gameName.isNotEmpty() -> AiControlService.gameName
            else -> "Menunggu game dibuka"
        }
        tvScreen?.text = when (st) {
            AiControlService.ST_PAUSED -> "Mati / terkunci"
            AiControlService.ST_OFF -> "—"
            else -> "Menyala"
        }
        tvSensor?.text = if (!running) "—" else if (AiControlService.touches > 0) "${AiControlService.touches} sentuhan" else "Belum ada sentuhan"

        val watching = running && (st == AiControlService.ST_ACTIVE || st == AiControlService.ST_IDLE || st == AiControlService.ST_SUSPECT)
        val idleMs = if (watching) SystemClock.elapsedRealtime() - AiControlService.lastTouchAt else 0L
        val frac = if (watching) (idleMs / (iv * 1000f)).coerceIn(0f, 1f) else 0f
        val col = when {
            !watching -> Ui.TEXT2
            st == AiControlService.ST_IDLE -> Ui.ERR
            st == AiControlService.ST_SUSPECT || frac >= 1f -> Ui.SECONDARY
            frac >= 0.6f -> Ui.SECONDARY
            else -> Ui.OK
        }
        ring?.show(frac, if (watching) "${idleMs / 1000}s" else "—", if (running) AiControlService.stateLabel(st) else "NONAKTIF", col)

        barFill?.let {
            it.scaleX = if (watching) (1f - frac).coerceAtLeast(0.02f) else 0f
            it.background = Ui.round(this, col, 10)
        }
        barText?.text = when {
            !running -> "AI belum berjalan."
            st == AiControlService.ST_WAIT -> "Menunggu game dibuka. Indikator mulai bergerak saat game terdeteksi."
            st == AiControlService.ST_PAUSED -> "Layar mati, pemantauan dijeda."
            st == AiControlService.ST_IDLE -> "Tidak ada interaksi ${idleMs / 1000} detik • pengingat ke-${AiControlService.reminders} terkirim."
            st == AiControlService.ST_SUSPECT -> "Tidak ada sentuhan baru ${idleMs / 1000} detik • mungkin joystick ditahan, masih dalam toleransi."
            idleMs < 2000L -> "Interaksi terdeteksi barusan • kamu aktif."
            else -> "Interaksi terakhir ${idleMs / 1000} detik lalu • pengingat pada ${iv} detik."
        }

        btnStart?.alpha = if (enabled && !running) 1f else 0.45f
        btnStop?.alpha = if (running) 1f else 0.45f
        mainSwitch?.let { if (it.on != enabled) it.setOn(enabled, false) }

        liveV2(running, st)
        if (AiControlStore.version != shownLogVersion) renderLogs()
    }

    private fun ago(at: Long): String {
        if (at <= 0L) return "belum ada"
        val s = (SystemClock.elapsedRealtime() - at) / 1000L
        return if (s <= 1L) "barusan" else "$s dtk lalu"
    }

    /** Kemampuan deteksi sesuai versi Android HP ini, beserta penggantinya. */
    private fun capsText(acc: Boolean): String {
        val api = Build.VERSION.SDK_INT
        val sb = StringBuilder("Kemampuan di HP ini (Android ${Build.VERSION.RELEASE}, API $api):\n")
        sb.append("✓ Sentuhan layar\n")
        sb.append(if (acc) "✓ Tombol gamepad & keyboard\n" else "• Tombol gamepad & keyboard: aktifkan sensor kontroler\n")
        when {
            api >= 35 && acc -> sb.append("✓ Joystick analog (diamati langsung)\n")
            api >= 35 -> sb.append("• Joystick analog: aktifkan sensor kontroler\n")
            else -> sb.append("✗ Joystick analog tidak bisa diamati di Android 14 ke bawah tanpa mengambilnya dari game → diganti:\n")
        }
        if (api >= 31) {
            sb.append(
                if (AiControlService.padMotion) "✓ Sensor gerak kontroler (${AiControlService.padMotionKind})\n"
                else "• Sensor gerak kontroler: dipakai otomatis bila gamepad punya giroskop (mis. DualShock 4/DualSense)\n"
            )
        } else sb.append("✗ Sensor gerak kontroler butuh Android 12+\n")
        sb.append("✓ Konfirmasi lewat tombol gamepad\n")
        sb.append(
            if (AiControlService.autoTolOn) "✓ Toleransi otomatis aktif: ${AiControlService.effTolSec} dtk"
            else "✓ Toleransi otomatis siap (aktif saat gamepad tanpa analog/gerak terdeteksi)"
        )
        return sb.toString()
    }

    /** Pembaruan v2: kontroler, Idle Activity Assistant, status log real-time. */
    private fun liveV2(running: Boolean, st: Int) {
        val now = SystemClock.elapsedRealtime()
        val acc = AiInputService.isEnabled(this)
        if (lastAccState != null && lastAccState != acc) renderPerms()

        tvLastSig?.text = if (!running || AiControlService.lastSignalAt == 0L) "Sinyal terakhir: —"
        else "Sinyal terakhir: ${AiAssist.signalName(AiControlService.lastSignal)} • ${ago(AiControlService.lastSignalAt)}"

        val pad = AiControlService.gamepadName
        tvPad?.text = if (pad.isNotEmpty()) pad else "Tidak terhubung"
        tvPad?.setTextColor(if (pad.isNotEmpty()) Ui.OK else Ui.TEXT2)
        tvPadSensor?.text = (if (acc) (if (AiInputService.stickSupported) "Aktif • tombol + analog" else "Aktif • tombol") else "Nonaktif") +
            (if (AiControlService.padMotion) " + gerak" else "")
        tvCaps?.text = capsText(acc)
        tvPadSensor?.setTextColor(if (acc) Ui.OK else Ui.TEXT2)

        val padAge = if (AiControlService.lastPadAt > 0L) now - AiControlService.lastPadAt else Long.MAX_VALUE
        val recent = running && padAge < 1500L
        stickFill?.scaleX = if (recent) (if (AiControlService.lastPadKind == AiControlService.SIG_STICK || AiControlService.lastPadKind == AiControlService.SIG_MOTION) AiControlService.stickLevel else 1f).coerceAtLeast(0.08f) else 0f
        tvStick?.text = when {
            !running -> "AI belum berjalan."
            !acc && !AiControlService.padMotion -> "Aktifkan sensor kontroler di bagian Izin Android untuk membaca gamepad."
            AiControlService.padEvents == 0L -> if (pad.isNotEmpty()) "Menunggu tombol/joystick ditekan…" else "Belum ada aktivitas kontroler."
            else -> "${AiControlService.padEvents} sinyal kontroler • terakhir ${AiAssist.signalName(AiControlService.lastPadKind).lowercase()} ${ago(AiControlService.lastPadAt)}"
        }

        tvStage?.text = if (running) AiControlService.stateLabel(st) else "NONAKTIF"
        tvStage?.setTextColor(when (st) {
            AiControlService.ST_IDLE -> Ui.ERR
            AiControlService.ST_SUSPECT -> Ui.SECONDARY
            AiControlService.ST_ACTIVE -> Ui.OK
            else -> Ui.TEXT
        })
        val watching = running && (st == AiControlService.ST_ACTIVE || st == AiControlService.ST_IDLE || st == AiControlService.ST_SUSPECT)
        tvNext?.text = when {
            !watching -> "—"
            AiControlService.nextActionAt == 0L -> AiControlService.nextActionLabel.ifEmpty { "—" }
            else -> "${AiControlService.nextActionLabel} • ${((AiControlService.nextActionAt - now) / 1000L).coerceAtLeast(0L)} dtk"
        }
        tvStats?.text = if (!running) "Statistik muncul saat AI berjalan." else
            "Sesi ${AiAssist.dur(now - AiControlService.sessionStartAt)} • ${AiControlService.idleEpisodes}x tidak aktif • " +
                "total idle ${AiAssist.dur(AiControlService.totalIdleMs)} • terlama ${AiAssist.dur(AiControlService.longestIdleMs)} • " +
                "${AiControlService.totalReminders} pengingat"

        livePill?.let { Ui.setPill(this, it, if (running) "● LIVE" else "○ OFFLINE", if (running) Ui.OK else Ui.TEXT2) }
    }
}
