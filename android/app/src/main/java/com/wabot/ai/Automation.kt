package com.wabot.ai

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar
import kotlin.math.min

/**
 * Auto Klicker V1 (klik cepat berurutan), Auto Klicker V2 (klik terjadwal di waktu tertentu)
 * dan Auto Shift (geser layar berulang). Semua dalam satu panel mengambang.
 */
class Automation(
    private val ctx: Context,
    private val wm: WindowManager,
    private val ui: Handler,
    private val screen: () -> Pair<Int, Int>
) {
    private enum class Mode { V1, V2, SHIFT }

    private class Circle(val view: TextView, val lp: WindowManager.LayoutParams) {
        var attached = false
        var total = "1"   // V2: jumlah klik total bulatan ini
        var rate = "1"    // V2: berapa klik ...
        var per = "1"     // V2: ... per berapa (satuan)
        var unit = 0      // 0 = detik, 1 = menit, 2 = jam
    }

    private val NEON get() = Ui.SECONDARY
    private val ORANGE = Color.parseColor("#F59E0B")
    private val UNITS = arrayOf("detik", "menit", "jam")
    private val UNIT_MS = longArrayOf(1_000L, 60_000L, 3_600_000L)

    private var mode = Mode.V1
    private val c1 = ArrayList<Circle>()
    private val c2 = ArrayList<Circle>()

    private var panel: LinearLayout? = null
    private lateinit var panelLp: WindowManager.LayoutParams
    private var panelAttached = false
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var tabsRow: LinearLayout
    private lateinit var accText: TextView
    private lateinit var statusText: TextView
    private lateinit var startBtn: TextView
    private var collapsed = false

    @Volatile private var running = false
    private var worker: Thread? = null
    private var wakeCpu: PowerManager.WakeLock? = null
    private var wakeScreen: PowerManager.WakeLock? = null

    // pengaturan (disimpan selama panel hidup)
    private var cps = "5"; private var cycles = "0"; private var delay0 = "0"
    private var hh = ""; private var mm = ""; private var ss = ""; private var nowStart = false
    private var gap = "1"; private var seqRep = "1"
    private var dir = 0; private var shiftPause = "5"; private var shiftMs = "300"
    private var shiftLen = "60"; private var shiftCount = "0"

    private fun dp(v: Int) = Ui.dp(ctx, v)
    private fun toast(s: String) = Themed.toast(ctx, s)
    private fun num(s: String, def: Double) = s.trim().replace(',', '.').toDoubleOrNull() ?: def

    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    )

    // ------------------------------------------------------------ buka / tutup

    fun open() {
        if (panel == null) buildPanel()
        if (!panelAttached) {
            try { wm.addView(panel, panelLp); panelAttached = true } catch (_: Exception) { return }
        }
        if (mode == Mode.V2 && hh.isEmpty()) prefillTime()
        render()
    }

    fun close() {
        stop()
        detach(c1); detach(c2)
        if (panelAttached) { try { wm.removeView(panel) } catch (_: Exception) {}; panelAttached = false }
        releaseLocks()
    }

    fun destroy() {
        running = false
        worker?.interrupt()
        close()
    }

    private fun prefillTime() {
        val c = Calendar.getInstance().apply { add(Calendar.MINUTE, 2) }
        hh = "%02d".format(c.get(Calendar.HOUR_OF_DAY))
        mm = "%02d".format(c.get(Calendar.MINUTE))
        ss = "00"
    }

    // ------------------------------------------------------------ bulatan klik

    private fun list(): ArrayList<Circle> = if (mode == Mode.V2) c2 else c1

    private fun newCircle(l: ArrayList<Circle>, color: Int): Circle {
        val no = l.size + 1
        val size = dp(50)
        val tv = Ui.text(ctx, no.toString(), 18f, Ui.ON, true).apply {
            gravity = Gravity.CENTER
            background = Ui.round(ctx, color, 25, Ui.ON, 2)
        }
        val lp = params(size, size).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(40) + ((no - 1) % 5) * dp(60)
            y = dp(300) + ((no - 1) / 5) * dp(64)
        }
        val c = Circle(tv, lp)
        tv.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                if (running) return false
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt()
                        try { wm.updateViewLayout(tv, lp) } catch (_: Exception) {}
                    }
                }
                return true
            }
        })
        return c
    }

    private fun attach(l: List<Circle>) {
        for (c in l) if (!c.attached) {
            try { wm.addView(c.view, c.lp); c.attached = true } catch (_: Exception) {}
        }
    }

    private fun detach(l: List<Circle>) {
        for (c in l) if (c.attached) {
            try { wm.removeView(c.view) } catch (_: Exception) {}
            c.attached = false
        }
    }

    private fun addCircle() {
        val l = list()
        if (l.size >= 20) { toast("Maksimal 20 bulatan"); return }
        l.add(newCircle(l, if (mode == Mode.V2) Ui.SECONDARY else Ui.PRIMARY))
        attach(l)
        render()
    }

    private fun removeCircle() {
        val l = list()
        if (l.isEmpty()) return
        val c = l.removeAt(l.size - 1)
        if (c.attached) { try { wm.removeView(c.view) } catch (_: Exception) {}; c.attached = false }
        render()
    }

    private fun setCirclesTouchable(t: Boolean) {
        for (c in c1 + c2) if (c.attached) {
            c.lp.flags = if (t) c.lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else c.lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            try { wm.updateViewLayout(c.view, c.lp) } catch (_: Exception) {}
        }
    }

    // ------------------------------------------------------------ panel

    private fun pill(label: String, onClick: () -> Unit): TextView =
        Ui.text(ctx, label, 13f, Ui.TEXT, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            background = Ui.ripple(ctx, Ui.round(ctx, Ui.CARD, 14, Ui.BORDER, 1), 14)
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun buildPanel() {
        val (sw, sh) = screen()
        val p = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(ctx, Ui.BG, 22, Ui.PRIMARY, 2)
            setPadding(dp(12), dp(10), dp(12), dp(12))
        }
        panel = p
        panelLp = params(min(dp(350), sw - dp(16)), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8); y = dp(60)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }

        // header (bisa digeser)
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(ctx, "☰  Auto Klik & Shift", 15f, Ui.TEXT, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(pill("▁") { toggleCollapse() }, LinearLayout.LayoutParams(dp(40), dp(36)).apply { rightMargin = dp(6) })
        head.addView(pill("✕") { close() }, LinearLayout.LayoutParams(dp(40), dp(36)))
        head.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = panelLp.x; oy = panelLp.y }
                    MotionEvent.ACTION_MOVE -> {
                        panelLp.x = ox + (e.rawX - sx).toInt(); panelLp.y = oy + (e.rawY - sy).toInt()
                        try { wm.updateViewLayout(p, panelLp) } catch (_: Exception) {}
                    }
                }
                return true
            }
        })
        p.addView(head)

        tabsRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        p.addView(tabsRow, LinearLayout.LayoutParams(Ui.MATCH, dp(40)).apply { topMargin = dp(8) })

        accText = Ui.text(ctx, "", 11.5f, Ui.TEXT2, true).apply {
            setPadding(0, dp(8), 0, 0)
            isClickable = true
            setOnClickListener {
                try {
                    ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {}
            }
        }
        p.addView(accText)

        content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(ctx).apply { addView(content) }
        p.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, (sh * 0.38f).toInt()).apply { topMargin = dp(4) })

        statusText = Ui.text(ctx, "Siap.", 12.5f, Ui.TEXT2, true).apply { setPadding(0, dp(8), 0, 0) }
        p.addView(statusText)

        startBtn = Ui.button(ctx, "▶  MULAI", Ui.gradient(ctx, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON, heightDp = 46) {
            if (running) stop() else start()
        }
        p.addView(startBtn)
    }

    private fun toggleCollapse() {
        releaseFocus()
        collapsed = !collapsed
        applyCollapsed()
    }

    private fun applyCollapsed() {
        val v = if (collapsed) View.GONE else View.VISIBLE
        tabsRow.visibility = v; accText.visibility = v; scroll.visibility = v
        if (panelAttached) try { wm.updateViewLayout(panel, panelLp) } catch (_: Exception) {}
    }

    private fun setMode(m: Mode) {
        if (running || m == mode) return
        releaseFocus()
        detach(list())
        mode = m
        if (m == Mode.V2 && hh.isEmpty()) prefillTime()
        attach(list())
        render()
    }

    private fun render() {
        val p = panel ?: return
        // tab
        tabsRow.removeAllViews()
        fun tab(label: String, m: Mode) {
            val sel = mode == m
            tabsRow.addView(Ui.text(ctx, label, 12.5f, if (sel) Ui.ON else Ui.TEXT2, true).apply {
                gravity = Gravity.CENTER
                background = Ui.round(ctx, if (sel) Ui.tint(Ui.PRIMARY, 0xFF) else Ui.CARD, 12, Ui.BORDER, 1)
                isClickable = true
                setOnClickListener { setMode(m) }
            }, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = dp(4); leftMargin = dp(4) })
        }
        tab("Klicker V1", Mode.V1); tab("Klicker V2", Mode.V2); tab("Auto Shift", Mode.SHIFT)

        accText.text = if (ClickService.instance != null) "Layanan Aksesibilitas: AKTIF ✔"
        else if (AdbHelper.connected) "Memakai ADB nirkabel (Aksesibilitas belum aktif)"
        else "⚠ Layanan Aksesibilitas MATI. Ketuk di sini untuk mengaktifkan 'AI PALZzz Auto Klik'."
        accText.setTextColor(if (Gesture.available()) Ui.OK else Ui.ACCENT)

        content.removeAllViews()
        when (mode) {
            Mode.V1 -> renderV1()
            Mode.V2 -> renderV2()
            Mode.SHIFT -> renderShift()
        }
        applyCollapsed()
        Ui.applyFont(p)
        if (panelAttached) try { wm.updateViewLayout(p, panelLp) } catch (_: Exception) {}
    }

    // ------------------------------------------------------------ komponen

    private fun note(t: String) = Ui.text(ctx, t, 11.5f, Ui.TEXT2).apply { setPadding(0, dp(8), 0, 0) }

    private fun field(value: String, hintText: String, decimal: Boolean, onChange: (String) -> Unit): EditText =
        EditText(ctx).apply {
            setText(value)
            setHint(hintText)
            setHintTextColor(Ui.HINT)
            setTextColor(Ui.TEXT)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            background = Ui.inputBg(ctx)
            setPadding(dp(10), 0, dp(10), 0)
            setOnEditorActionListener { v, _, _ -> v.clearFocus(); releaseFocus(); true }
            setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_DOWN) {
                    setPanelFocusable(true)
                    v.post {
                        v.requestFocus()
                        ctx.getSystemService(InputMethodManager::class.java).showSoftInput(v, 0)
                    }
                }
                false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
            })
        }

    private fun labeled(label: String, f: View, weight: Float = 1f): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(Ui.text(ctx, label, 11.5f, Ui.TEXT2))
            addView(f, LinearLayout.LayoutParams(Ui.MATCH, dp(42)).apply { topMargin = dp(3) })
            layoutParams = LinearLayout.LayoutParams(0, Ui.WRAP, weight).apply { rightMargin = dp(6) }
        }

    private fun hrow(vararg v: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        v.forEach { addView(it) }
        layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
    }

    private fun circleControls(): View {
        val l = list()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(40)).apply { topMargin = dp(8) }
        }
        row.addView(pill("＋ Bulatan") { addCircle() }, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = dp(6) })
        row.addView(pill("－ Bulatan") { removeCircle() }, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = dp(6) })
        row.addView(Ui.text(ctx, "${l.size} bulatan", 12.5f, Ui.TEXT, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        return row
    }

    private fun renderV1() {
        content.addView(circleControls())
        content.addView(note("Geser bulatan bernomor ke tombol yang mau diklik. Klik berjalan urut 1, 2, 3, dst, lalu mengulang."))
        content.addView(hrow(
            labeled("Klik per detik", field(cps, "5", true) { cps = it }),
            labeled("Ulang (0 = terus)", field(cycles, "0", false) { cycles = it })
        ))
        content.addView(hrow(labeled("Tunda mulai (detik)", field(delay0, "0", true) { delay0 = it })))
        content.addView(note("Klik per detik: 0.1 sampai 30. Contoh 0.5 = satu klik tiap 2 detik."))
    }

    private fun renderV2() {
        content.addView(circleControls())
        content.addView(note("Waktu klik (24 jam). Bila waktunya sudah lewat, dijadwalkan besok."))
        val sw = TextView(ctx).apply {
            text = if (nowStart) "☑ Mulai sekarang (abaikan jam)" else "☐ Mulai sekarang (abaikan jam)"
            setTextColor(if (nowStart) Ui.OK else Ui.TEXT2)
            textSize = 12.5f
            setPadding(0, dp(8), 0, 0)
            isClickable = true
            setOnClickListener { nowStart = !nowStart; render() }
        }
        content.addView(hrow(
            labeled("Jam", field(hh, "09", false) { hh = it }),
            labeled("Menit", field(mm, "50", false) { mm = it }),
            labeled("Detik", field(ss, "00", false) { ss = it })
        ))
        content.addView(sw)
        content.addView(hrow(
            labeled("Jeda antar bulatan (detik)", field(gap, "1", true) { gap = it }),
            labeled("Ulang urutan (x)", field(seqRep, "1", false) { seqRep = it })
        ))
        val l = c2
        if (l.isEmpty()) content.addView(note("Tambah bulatan dulu, lalu atur jumlah klik tiap bulatan."))
        l.forEachIndexed { i, c ->
            content.addView(Ui.text(ctx, "Bulatan #${i + 1}", 13f, ORANGE, true).apply { setPadding(0, dp(12), 0, 0) })
            val unitBtn = pill(UNITS[c.unit] + " ▾") {}
            unitBtn.setOnClickListener { c.unit = (c.unit + 1) % 3; (it as TextView).text = UNITS[c.unit] + " ▾" }
            content.addView(hrow(
                labeled("Total klik", field(c.total, "1", false) { c.total = it }),
                labeled("Berapa klik", field(c.rate, "1", true) { c.rate = it }),
                labeled("Per berapa", field(c.per, "1", true) { c.per = it }),
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(Ui.text(ctx, "Satuan", 11.5f, Ui.TEXT2))
                    addView(unitBtn, LinearLayout.LayoutParams(Ui.MATCH, dp(42)).apply { topMargin = dp(3) })
                    layoutParams = LinearLayout.LayoutParams(0, Ui.WRAP, 1.1f)
                }
            ))
        }
        if (l.isNotEmpty()) content.addView(note("Contoh: 10 klik per 1 detik, atau 1 klik per 1 jam. Bulatan dijalankan berurutan sesuai nomor."))
    }

    private fun renderShift() {
        content.addView(note("Pilih arah geseran jari. Buka dulu aplikasi tujuan (mis. TikTok), lalu tekan Mulai."))
        val names = arrayOf("⬆ Bawah → Atas", "⬇ Atas → Bawah", "➡ Kiri → Kanan", "⬅ Kanan → Kiri")
        fun dirBtn(i: Int): TextView = Ui.text(ctx, names[i], 12.5f, if (dir == i) Ui.ON else Ui.TEXT2, true).apply {
            gravity = Gravity.CENTER
            background = Ui.round(ctx, if (dir == i) Ui.tint(Ui.PRIMARY, 0xFF) else Ui.CARD, 12, Ui.BORDER, 1)
            isClickable = true
            setOnClickListener { dir = i; render() }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
        }
        content.addView(hrow(dirBtn(0), dirBtn(1)))
        content.addView(hrow(dirBtn(2), dirBtn(3)))
        content.addView(hrow(
            labeled("Jeda antar geseran (detik)", field(shiftPause, "5", true) { shiftPause = it }),
            labeled("Jumlah (0 = terus)", field(shiftCount, "0", false) { shiftCount = it })
        ))
        content.addView(hrow(
            labeled("Lama geseran (ms)", field(shiftMs, "300", false) { shiftMs = it }),
            labeled("Panjang geseran (% layar)", field(shiftLen, "60", false) { shiftLen = it })
        ))
        content.addView(note("Jeda bebas diatur (mis. 8 = geser tiap 8 detik). Geseran melewati tengah layar, jadi jangan taruh panel ini di tengah."))
    }

    // ------------------------------------------------------------ fokus keyboard

    private fun setPanelFocusable(on: Boolean) {
        val p = panel ?: return
        if (!panelAttached) return
        panelLp.flags = if (on) panelLp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else panelLp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        try { wm.updateViewLayout(p, panelLp) } catch (_: Exception) {}
    }

    private fun releaseFocus() {
        val p = panel ?: return
        try { ctx.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(p.windowToken, 0) } catch (_: Exception) {}
        setPanelFocusable(false)
    }

    // ------------------------------------------------------------ jalankan

    private fun centers(l: List<Circle>): List<IntArray> = l.map { c ->
        val loc = IntArray(2)
        c.view.getLocationOnScreen(loc)
        val w = if (c.view.width > 0) c.view.width else dp(50)
        val h = if (c.view.height > 0) c.view.height else dp(50)
        intArrayOf(loc[0] + w / 2, loc[1] + h / 2)
    }

    private fun start() {
        releaseFocus()
        if (!Gesture.available()) {
            toast("Aktifkan dulu layanan 'AI PALZzz Auto Klik' di Pengaturan > Aksesibilitas (atau hubungkan ADB nirkabel).")
            try { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            return
        }
        when (mode) {
            Mode.V1 -> startV1()
            Mode.V2 -> startV2()
            Mode.SHIFT -> startShift()
        }
    }

    fun stop() {
        running = false
        worker?.interrupt()
    }

    private fun status(s: String) { ui.post { if (panel != null) statusText.text = s } }

    private fun launch(block: () -> String) {
        running = true
        setCirclesTouchable(false)
        collapsed = true
        applyCollapsed()
        startBtn.text = "■  BERHENTI"
        statusText.text = "Berjalan..."
        acquireCpu()
        worker = Thread {
            val msg = try { block() } catch (t: Throwable) { "Berhenti: ${t.message}" }
            ui.post { finish(msg) }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun finish(msg: String) {
        running = false
        releaseLocks()
        setCirclesTouchable(true)
        collapsed = false
        if (panel != null) {
            startBtn.text = "▶  MULAI"
            statusText.text = msg
            applyCollapsed()
        }
    }

    private fun sleepMs(ms: Long): Boolean {
        var left = ms
        while (left > 0 && running) {
            val s = min(left, 200L)
            try { Thread.sleep(s) } catch (_: InterruptedException) { return running }
            left -= s
        }
        return running
    }

    private fun waitUntil(t: Long): Boolean {
        while (running) {
            val d = t - System.nanoTime()
            if (d <= 0) return true
            try {
                if (d > 2_000_000L) Thread.sleep(min(d / 1_000_000L, 200L)) else Thread.sleep(0, d.toInt().coerceAtLeast(1))
            } catch (_: InterruptedException) { return running }
        }
        return false
    }

    private fun fmtDur(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600; val m = (s % 3600) / 60; val r = s % 60
        return if (h > 0) "${h}j ${m}m ${r}d" else if (m > 0) "${m}m ${r}d" else "${r}d"
    }

    private val FAIL = "Gagal mengirim klik. Pastikan layanan Aksesibilitas aktif."

    private fun startV1() {
        val pts = centers(c1)
        if (pts.isEmpty()) { toast("Tambah bulatan dulu (tombol ＋ Bulatan)"); return }
        val rate = num(cps, 5.0).coerceIn(0.1, 30.0)
        val cyc = num(cycles, 0.0).toLong()
        val d0 = (num(delay0, 0.0).coerceAtLeast(0.0) * 1000).toLong()
        launch {
            if (d0 > 0) { status("Mulai dalam ${fmtDur(d0)}..."); if (!sleepMs(d0)) return@launch "Dihentikan." }
            val interval = (1e9 / rate).toLong()
            var next = System.nanoTime()
            var n = 0L
            var round = 0L
            while (running) {
                for (p in pts) {
                    if (!waitUntil(next)) break
                    if (!Gesture.tap(ctx, p[0], p[1])) return@launch FAIL
                    n++
                    next += interval
                    if (System.nanoTime() - next > 1_000_000_000L) next = System.nanoTime()
                    if (n % 5 == 0L) status("Berjalan... $n klik")
                }
                round++
                if (cyc > 0 && round >= cyc) break
            }
            "Selesai: $n klik."
        }
    }

    private class Step(val x: Int, val y: Int, val total: Long, val intervalMs: Long)

    private fun startV2() {
        val pts = centers(c2)
        if (pts.isEmpty()) { toast("Tambah bulatan dulu (tombol ＋ Bulatan)"); return }
        val steps = pts.mapIndexed { i, p ->
            val c = c2[i]
            val total = num(c.total, 1.0).toLong().coerceAtLeast(1)
            val rate = num(c.rate, 1.0).coerceAtLeast(0.001)
            val per = num(c.per, 1.0).coerceAtLeast(0.001)
            Step(p[0], p[1], total, (per * UNIT_MS[c.unit] / rate).toLong().coerceAtLeast(10))
        }
        var target = 0L
        if (!nowStart) {
            val h = num(hh, -1.0).toInt(); val m = num(mm, -1.0).toInt(); val s = num(ss, 0.0).toInt()
            if (h !in 0..23 || m !in 0..59 || s !in 0..59) { toast("Jam/menit/detik tidak valid"); return }
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, s); set(Calendar.MILLISECOND, 0)
            }
            if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
            target = cal.timeInMillis
        }
        val gapMs = (num(gap, 1.0).coerceAtLeast(0.0) * 1000).toLong()
        val rep = num(seqRep, 1.0).toInt().coerceAtLeast(1)
        val tgt = target
        launch {
            if (tgt > 0) {
                while (running) {
                    val rem = tgt - System.currentTimeMillis()
                    if (rem <= 0) break
                    status("Klik pertama dalam ${fmtDur(rem)}")
                    if (rem < 15_000) acquireScreen()
                    if (!sleepMs(min(rem, 500L))) break
                }
            }
            if (!running) return@launch "Dihentikan."
            acquireScreen()
            var done = 0L
            outer@ for (r in 1..rep) {
                for ((i, st) in steps.withIndex()) {
                    for (k in 1..st.total) {
                        if (!running) break@outer
                        if (!Gesture.tap(ctx, st.x, st.y)) return@launch FAIL
                        done++
                        if (k < st.total) {
                            status("Bulatan #${i + 1}: klik $k/${st.total} • berikutnya ${fmtDur(st.intervalMs)}")
                            if (!sleepMs(st.intervalMs)) break@outer
                        }
                    }
                    status("Bulatan #${i + 1} selesai ($done klik)")
                    val last = r == rep && i == steps.size - 1
                    if (!last && !sleepMs(gapMs)) break@outer
                }
            }
            if (running) "Selesai: $done klik." else "Dihentikan ($done klik)."
        }
    }

    private fun startShift() {
        val (w, h) = screen()
        val len = num(shiftLen, 60.0).coerceIn(10.0, 90.0) / 100.0
        val dur = num(shiftMs, 300.0).toLong().coerceIn(50L, 3000L)
        val pauseMs = (num(shiftPause, 5.0).coerceAtLeast(0.1) * 1000).toLong()
        val count = num(shiftCount, 0.0).toLong()
        val cx = w / 2; val cy = h / 2
        val hx = (w * len / 2).toInt(); val hy = (h * len / 2).toInt()
        val (x1, y1, x2, y2) = when (dir) {
            0 -> listOf(cx, cy + hy, cx, cy - hy)
            1 -> listOf(cx, cy - hy, cx, cy + hy)
            2 -> listOf(cx - hx, cy, cx + hx, cy)
            else -> listOf(cx + hx, cy, cx - hx, cy)
        }
        launch {
            if (!sleepMs(800)) return@launch "Dihentikan."
            var n = 0L
            while (running) {
                if (!Gesture.swipe(ctx, x1, y1, x2, y2, dur)) return@launch FAIL
                n++
                if (count > 0 && n >= count) break
                status("Geseran ke-$n • berikutnya ${fmtDur(pauseMs)}")
                if (!sleepMs(pauseMs)) break
            }
            "Selesai: $n geseran."
        }
    }

    // ------------------------------------------------------------ wake lock

    private fun acquireCpu() {
        if (wakeCpu?.isHeld == true) return
        val pm = ctx.getSystemService(PowerManager::class.java)
        wakeCpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aipalzzz:auto").apply {
            setReferenceCounted(false); acquire(12L * 60 * 60 * 1000)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireScreen() {
        if (wakeScreen?.isHeld == true) return
        val pm = ctx.getSystemService(PowerManager::class.java)
        wakeScreen = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "aipalzzz:screen"
        ).apply { setReferenceCounted(false); acquire(12L * 60 * 60 * 1000) }
    }

    private fun releaseLocks() {
        try { if (wakeCpu?.isHeld == true) wakeCpu?.release() } catch (_: Exception) {}
        try { if (wakeScreen?.isHeld == true) wakeScreen?.release() } catch (_: Exception) {}
    }
}
