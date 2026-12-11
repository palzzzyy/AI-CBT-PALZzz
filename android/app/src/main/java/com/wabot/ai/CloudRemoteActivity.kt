package com.wabot.ai

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Cloud Phone = HP Android kedua milik pengguna yang dibiarkan menyala.
 * Dari sini: pairing & sambung lewat ADB nirkabel, pasang APK dari HP ini, buka/stop aplikasi,
 * lihat layar dan kontrol (ketuk/geser). Game tetap jalan di HP kedua walau menu ini ditutup.
 */
class CloudRemoteActivity : Activity() {
    companion object { private const val REQ_APK = 91 }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val shotIo = Executors.newSingleThreadExecutor()
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private var screen: ImageView? = null
    private var fpsTv: TextView? = null
    private var appsBox: LinearLayout? = null
    private var bmp: Bitmap? = null
    @Volatile private var live = true
    @Volatile private var resumed = false
    @Volatile private var looping = false

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun toast(s: String) = Themed.toast(this, s)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        if (Auth.current(this) == null) { finish(); return }
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(10), dp(16), dp(8)) }
        top.addView(Ui.text(this, "‹", 30f, Ui.TEXT, true).apply { setPadding(dp(12), 0, dp(12), dp(4)); setOnClickListener { finish() } })
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tc.addView(Ui.text(this, "📱 HP Kedua (Cloud Phone)", 19f, Ui.TEXT, true))
        status = Ui.text(this, "", 12.5f, Ui.TEXT2, true)
        tc.addView(status)
        top.addView(tc)
        main.addView(top)
        val sv = ScrollView(this)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(24)) }
        sv.addView(body)
        main.addView(sv, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        setContentView(main)
        refresh()
    }

    override fun onResume() { super.onResume(); resumed = true; startLoop() }
    override fun onPause() { resumed = false; super.onPause() }
    override fun onDestroy() { resumed = false; io.shutdownNow(); shotIo.shutdownNow(); super.onDestroy() }

    private fun setStatus(t: String, ok: Boolean) {
        status.text = t
        status.setTextColor(if (ok) Ui.PRIMARY else Ui.TEXT2)
    }

    /** Cek koneksi lalu tampilkan layar pengaturan atau layar kontrol. */
    private fun refresh() {
        setStatus("Memeriksa koneksi…", false)
        io.execute {
            val ok = RemoteAdb.configured(this) && RemoteAdb.ensure(this)
            val name = if (ok) RemoteAdb.deviceName(this) else ""
            ui.post {
                if (isFinishing) return@post
                if (ok) { setStatus("● Tersambung  ${RemoteAdb.host(this)}:${RemoteAdb.port(this)}", true); buildControl(name) }
                else { setStatus("○ Belum tersambung", false); buildSetup() }
            }
        }
    }

    // ================================================================== pengaturan / pairing

    private fun field(hint: String, value: String, number: Boolean) = EditText(this).apply {
        this.hint = hint; setText(value)
        setTextColor(Ui.TEXT); setHintTextColor(Ui.TEXT2); textSize = 15f; setSingleLine(true)
        inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        background = Ui.round(this@CloudRemoteActivity, Ui.CARD, 12, Ui.TEXT2, 1)
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun lp(top: Int) = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(top) }

    private fun buildSetup() {
        body.removeAllViews()
        screen = null; fpsTv = null; appsBox = null
        val g = Ui.card(this)
        g.addView(Ui.text(this, "Siapkan HP kedua (sekali saja)", 16f, Ui.TEXT, true))
        g.addView(Ui.text(this,
            "1. Di HP kedua: Setelan → Tentang ponsel → ketuk Nomor build 7× untuk membuka Opsi pengembang.\n" +
            "2. Opsi pengembang → nyalakan Debugging nirkabel. HP ini dan HP kedua harus di Wi-Fi yang sama.\n" +
            "3. Ketuk Debugging nirkabel → Sambungkan perangkat dengan kode pairing. Isi IP, port, dan kode yang tampil di bawah lalu tekan Pasangkan.\n" +
            "4. Setelah itu isi port yang tertulis di layar Debugging nirkabel (bagian Alamat IP & Port) lalu tekan Sambungkan.\n" +
            "5. Biarkan HP kedua dicas dan tersambung Wi-Fi. Game yang dijalankan di sana tetap online walau menu ini ditutup.",
            13.5f, Ui.TEXT2).apply { setLineSpacing(0f, 1.25f); setPadding(0, dp(8), 0, 0) })
        body.addView(g)

        val p = Ui.card(this)
        p.addView(Ui.text(this, "A. Pairing", 15f, Ui.TEXT, true))
        val ip = field("IP HP kedua, mis. 192.168.1.20", RemoteAdb.host(this), false)
        val pp = field("Port pairing", "", true)
        val code = field("Kode pairing 6 digit", "", true)
        p.addView(ip, lp(10)); p.addView(pp, lp(8)); p.addView(code, lp(8))
        p.addView(Ui.button(this, "Pasangkan", Ui.round(this, Ui.PRIMARY, 14), Ui.ON) {
            val h = ip.text.toString().trim(); val port = pp.text.toString().toIntOrNull() ?: 0; val k = code.text.toString().trim()
            if (h.isEmpty() || port <= 0 || k.length < 6) { toast("Isi IP, port pairing, dan kode 6 digit"); return@button }
            toast("Memasangkan…")
            io.execute {
                val ok = RemoteAdb.pair(this, h, port, k)
                if (ok) Store.put(this, "cp_host" to h)
                ui.post { toast(if (ok) "Pairing berhasil. Sekarang isi port koneksi lalu Sambungkan." else "Pairing gagal: ${RemoteAdb.lastError.take(120)}") }
            }
        }, lp(10))
        body.addView(p, lp(12))

        val c = Ui.card(this)
        c.addView(Ui.text(this, "B. Sambungkan", 15f, Ui.TEXT, true))
        val ip2 = field("IP HP kedua", RemoteAdb.host(this), false)
        val cp = field("Port koneksi (di layar Debugging nirkabel)", if (RemoteAdb.port(this) > 0) RemoteAdb.port(this).toString() else "", true)
        c.addView(ip2, lp(10)); c.addView(cp, lp(8))
        c.addView(Ui.button(this, "Sambungkan", Ui.round(this, Ui.PRIMARY, 14), Ui.ON) {
            val h = ip2.text.toString().trim(); val port = cp.text.toString().toIntOrNull() ?: 0
            if (h.isEmpty() || port <= 0) { toast("Isi IP dan port koneksi"); return@button }
            toast("Menyambungkan…")
            io.execute {
                val ok = RemoteAdb.connect(this, h, port)
                ui.post { if (ok) refresh() else toast("Gagal: ${RemoteAdb.lastError.take(140)}") }
            }
        }, lp(10))
        c.addView(Ui.text(this, "Tip: setelah tersambung, tekan \"Kunci port 5555\" agar port tidak berubah setiap HP kedua dinyalakan ulang. " +
            "Untuk mengontrol dari luar rumah, pasang Tailscale di kedua HP lalu pakai IP Tailscale HP kedua.", 12.5f, Ui.TEXT2)
            .apply { setLineSpacing(0f, 1.2f) }, lp(10))
        body.addView(c, lp(12))
    }

    // ================================================================== layar kontrol

    @SuppressLint("ClickableViewAccessibility")
    private fun buildControl(name: String) {
        body.removeAllViews()
        if (name.isNotEmpty()) body.addView(Ui.text(this, name, 13.5f, Ui.TEXT2, true).apply { setPadding(dp(4), 0, 0, dp(6)) })

        // ---- layar HP kedua
        val frame = FrameLayout(this).apply { background = Ui.round(this@CloudRemoteActivity, 0xFF000000.toInt(), 18, Ui.PRIMARY, 1) }
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(4), dp(4), dp(4), dp(4)) }
        screen = iv
        bmp?.let { iv.setImageBitmap(it) }
        frame.addView(iv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val fps = Ui.text(this, "memuat layar…", 11f, 0xFFFFFFFF.toInt(), true).apply {
            setPadding(dp(8), dp(3), dp(8), dp(3)); background = Ui.round(this@CloudRemoteActivity, 0x99000000.toInt(), 8)
        }
        fpsTv = fps
        frame.addView(fps, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(10), dp(10), 0) })
        val h = (resources.displayMetrics.heightPixels * 0.58f).toInt()
        body.addView(frame, LinearLayout.LayoutParams(Ui.MATCH, h))
        var dx = 0f; var dy = 0f; var t0 = 0L
        iv.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.parent?.requestDisallowInterceptTouchEvent(true); dx = e.x; dy = e.y; t0 = System.currentTimeMillis() }
                MotionEvent.ACTION_UP -> {
                    val a = map(iv, dx, dy); val z = map(iv, e.x, e.y)
                    if (a != null && z != null) {
                        val dur = System.currentTimeMillis() - t0
                        io.execute {
                            try {
                                if (hypot((e.x - dx).toDouble(), (e.y - dy).toDouble()) < dp(10) && dur < 400) RemoteAdb.tap(this, a.first, a.second)
                                else RemoteAdb.swipe(this, a.first, a.second, z.first, z.second, dur)
                            } catch (_: Throwable) {}
                        }
                        nudge()
                    }
                }
            }
            true
        }

        // ---- tombol navigasi
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((label, code) in listOf("◁ Kembali" to 4, "○ Beranda" to 3, "▢ Terbaru" to 187)) {
            nav.addView(small(label) { io.execute { try { RemoteAdb.key(this, code) } catch (_: Throwable) {} }; nudge() }, wlp())
        }
        body.addView(nav, lp(10))
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tools.addView(small(if (live) "⏸ Jeda layar" else "▶ Layar live") { live = !live; buildControl(name); startLoop() }, wlp())
        tools.addView(small("⌨ Ketik") { typeDialog() }, wlp())
        tools.addView(small("💡 Bangunkan") { io.execute { try { RemoteAdb.stayAwake(this) } catch (_: Throwable) {} }; toast("Layar HP kedua menyala & tetap nyala saat dicas"); nudge() }, wlp())
        body.addView(tools, lp(8))

        // ---- aplikasi
        val ac = Ui.card(this)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(this, "Aplikasi di HP kedua", 16f, Ui.TEXT, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(Ui.text(this, "↻", 20f, Ui.PRIMARY, true).apply { setPadding(dp(10), 0, dp(4), 0); setOnClickListener { loadApps() } })
        ac.addView(head)
        ac.addView(Ui.button(this, "+ Pasang APK dari HP ini", Ui.round(this, Ui.PRIMARY, 14), Ui.ON) { pickApk() }, lp(10))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appsBox = box
        ac.addView(box, lp(6))
        body.addView(ac, lp(14))
        loadApps()

        // ---- koneksi
        val cc = Ui.card(this)
        cc.addView(Ui.text(this, "Koneksi", 16f, Ui.TEXT, true))
        cc.addView(Ui.text(this, "\"Jaga\" pada aplikasi mengecualikannya dari penghemat baterai supaya tidak dimatikan saat ditinggal AFK.", 12.5f, Ui.TEXT2), lp(6))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(small("🔒 Kunci port 5555") { lockPort() }, wlp())
        row.addView(small("⏏ Putuskan") {
            Store.put(this, "cp_port" to ""); RemoteAdb.connected = false; bmp = null; refresh()
        }, wlp())
        cc.addView(row, lp(10))
        body.addView(cc, lp(14))
        startLoop()
    }

    private fun wlp() = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(3); marginEnd = dp(3) }

    private fun small(label: String, click: () -> Unit) =
        Ui.button(this, label, Ui.round(this, Ui.CARD, 12, Ui.PRIMARY, 1), Ui.TEXT, heightDp = 44, onClick = click)

    /** Koordinat sentuhan di ImageView → piksel layar HP kedua. */
    private fun map(iv: ImageView, x: Float, y: Float): Pair<Int, Int>? {
        val b = bmp ?: return null
        val vw = iv.width - iv.paddingLeft - iv.paddingRight; val vh = iv.height - iv.paddingTop - iv.paddingBottom
        if (vw <= 0 || vh <= 0) return null
        val sc = minOf(vw.toFloat() / b.width, vh.toFloat() / b.height)
        val ox = iv.paddingLeft + (vw - b.width * sc) / 2; val oy = iv.paddingTop + (vh - b.height * sc) / 2
        val bx = ((x - ox) / sc).toInt(); val by = ((y - oy) / sc).toInt()
        if (bx < 0 || by < 0 || bx >= b.width || by >= b.height) return null
        return Pair(bx, by)
    }

    // ------------------------------------------------------------------ layar live

    private var lastFrame = 0L
    private fun nudge() { lastFrame = 0L }

    private fun startLoop() {
        if (looping || screen == null) return
        looping = true
        shotIo.execute {
            while (resumed && screen != null) {
                if (!live) { if (bmp != null) { Thread.sleep(300); continue } }
                val t = System.currentTimeMillis()
                try {
                    val b = RemoteAdb.screenshot(this)
                    val ms = System.currentTimeMillis() - t
                    ui.post {
                        val old = bmp
                        bmp = b
                        screen?.setImageBitmap(b)
                        if (old != null && old != b) old.recycle()
                        fpsTv?.text = "%.1f fps%s".format(1000f / ms.coerceAtLeast(1), if (live) "" else " • dijeda")
                    }
                    lastFrame = System.currentTimeMillis()
                } catch (e: Throwable) {
                    ui.post { fpsTv?.text = "layar gagal: ${(e.message ?: "").take(40)}" }
                    Thread.sleep(1500)
                }
                if (!live) continue
                Thread.sleep(250)
            }
            looping = false
        }
    }

    // ------------------------------------------------------------------ aplikasi

    private fun loadApps() {
        val box = appsBox ?: return
        box.removeAllViews()
        box.addView(Ui.text(this, "Memuat…", 13f, Ui.TEXT2))
        io.execute {
            val apps = try { RemoteAdb.userApps(this) } catch (e: Throwable) { null }
            ui.post {
                box.removeAllViews()
                if (apps == null) { box.addView(Ui.text(this, "Gagal memuat: ${RemoteAdb.lastError.take(80)}", 13f, Ui.TEXT2)); return@post }
                if (apps.isEmpty()) box.addView(Ui.text(this, "Belum ada aplikasi tambahan. Pasang APK dari HP ini.", 13f, Ui.TEXT2))
                for (pkg in apps) box.addView(appRow(pkg))
            }
        }
    }

    private fun appRow(pkg: String): View {
        val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, dp(6)) }
        val label = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Throwable) { "" }
        r.addView(Ui.text(this, if (label.isNotEmpty()) label else pkg.substringAfterLast('.'), 15f, Ui.TEXT, true))
        r.addView(Ui.text(this, pkg, 11.5f, Ui.TEXT2))
        val b = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun act(t: String, f: () -> String, msg: String) = b.addView(Ui.button(this, t, Ui.round(this, Ui.CARD, 10, Ui.PRIMARY, 1), Ui.PRIMARY, heightDp = 36) {
            io.execute {
                val out = try { f() } catch (e: Throwable) { "ERR ${e.message}" }
                ui.post { toast(if (out.startsWith("ERR")) "Gagal: ${out.take(80)}" else msg) }
            }
            nudge()
        }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6); topMargin = dp(6) })
        act("▶ Buka", { RemoteAdb.launch(this, pkg) }, "Dibuka di HP kedua")
        act("🛡 Jaga", { RemoteAdb.keepAlive(this, pkg) }, "Tidak akan dimatikan penghemat baterai")
        act("■ Stop", { RemoteAdb.stop(this, pkg) }, "Dihentikan")
        b.addView(Ui.button(this, "🗑", Ui.round(this, Ui.CARD, 10, Ui.PRIMARY, 1), Ui.PRIMARY, heightDp = 36) {
            AlertDialog.Builder(this).setMessage("Hapus $pkg dari HP kedua?")
                .setPositiveButton("Hapus") { _, _ ->
                    io.execute {
                        val out = try { RemoteAdb.uninstall(this, pkg) } catch (e: Throwable) { "ERR ${e.message}" }
                        ui.post { toast(if (out.contains("Success")) "Dihapus" else "Gagal: ${out.take(80)}"); loadApps() }
                    }
                }.setNegativeButton("Batal", null).show()
        }, LinearLayout.LayoutParams(dp(44), dp(36)).apply { topMargin = dp(6) })
        r.addView(b)
        return r
    }

    private fun pickApk() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/vnd.android.package-archive", "application/octet-stream")), REQ_APK)
        } catch (_: Throwable) { toast("Pengelola file tidak bisa dibuka") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != REQ_APK || res != RESULT_OK) return
        val u = data?.data ?: return
        installApk(u)
    }

    private fun installApk(u: Uri) {
        var size = -1L; var name = "APK"
        try {
            contentResolver.query(u, arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) { size = it.getLong(0); name = it.getString(1) ?: name }
            }
        } catch (_: Throwable) {}
        if (!name.endsWith(".apk", true)) { toast("Pilih file .apk (APK split/XAPK belum didukung)"); return }
        if (size <= 0) { toast("Ukuran file tidak terbaca"); return }
        val dlg = AlertDialog.Builder(this).setTitle("Memasang $name").setMessage("Mengirim ke HP kedua… 0%").setCancelable(false).show()
        io.execute {
            val out = try {
                contentResolver.openInputStream(u)!!.use { ins ->
                    RemoteAdb.install(this, size, ins) { p -> ui.post { dlg.setMessage(if (p < 100) "Mengirim ke HP kedua… $p%" else "Memasang di HP kedua…") } }
                }
            } catch (e: Throwable) { "ERR ${e.message ?: e}" }
            ui.post {
                dlg.dismiss()
                if (out.contains("Success")) { toast("$name terpasang di HP kedua"); loadApps() }
                else AlertDialog.Builder(this).setTitle("Gagal memasang").setMessage(out.take(400)).setPositiveButton("OK", null).show()
            }
        }
    }

    // ------------------------------------------------------------------ lain-lain

    private fun typeDialog() {
        val et = EditText(this).apply { hint = "Teks untuk diketik di HP kedua"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("Ketik di HP kedua").setView(et)
            .setPositiveButton("Kirim") { _, _ ->
                val t = et.text.toString()
                io.execute { try { RemoteAdb.text(this, t) } catch (_: Throwable) {} }
                nudge()
            }.setNegativeButton("Batal", null).show()
    }

    private fun lockPort() {
        AlertDialog.Builder(this).setTitle("Kunci port 5555")
            .setMessage("ADB di HP kedua dipindah ke port tetap 5555. Jika di HP kedua muncul pertanyaan \"Izinkan debugging?\", centang Selalu izinkan lalu Izinkan. " +
                "Setelah HP kedua dinyalakan ulang, port bisa kembali acak dan perlu disambungkan lagi dari Debugging nirkabel.")
            .setPositiveButton("Kunci") { _, _ ->
                io.execute {
                    val r = try { RemoteAdb.lockPort(this) } catch (e: Throwable) { "ERR ${e.message}" }
                    Thread.sleep(2500)
                    val ok = RemoteAdb.connect(this)
                    ui.post { toast(if (ok) "Tersambung di port 5555" else "Port: ${r.take(60)}. Ketuk Izinkan di HP kedua lalu sambungkan lagi."); refresh() }
                }
            }.setNegativeButton("Batal", null).show()
    }
}
