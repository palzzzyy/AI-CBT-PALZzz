package com.wabot.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Pairing ADB nirkabel dengan dua cara yang bisa dipilih pengguna:
 *  - "overlay": panel mengambang yang BISA DIGESER dan diperkecil.
 *  - "notif"  : notifikasi dengan kolom balas (seperti Shizuku): cukup ketik kode 6 digit di notifikasi.
 * Port pairing dicari otomatis lewat mDNS; bila tidak terdeteksi, isi manual ("PORT KODE" di notifikasi).
 */
class PairService : Service() {
    companion object {
        const val ACTION_CODE = "com.wabot.ai.PAIR_CODE"
        const val ACTION_MODE_OVERLAY = "com.wabot.ai.PAIR_MODE_OVERLAY"
        const val ACTION_MODE_NOTIF = "com.wabot.ai.PAIR_MODE_NOTIF"
        const val ACTION_STOP = "com.wabot.ai.PAIR_STOP"
        private const val NID = 3
        private const val CH_OVERLAY = "pair"
        private const val CH_NOTIF = "pair_notif"

        /** "overlay" (bawaan) atau "notif". */
        fun mode(c: Context): String = if (Store.get(c, "pair_mode") == "notif") "notif" else "overlay"
    }

    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private var panel: LinearLayout? = null
    private var body: LinearLayout? = null
    private var titleView: TextView? = null
    private var portField: EditText? = null
    private var statusView: TextView? = null
    private lateinit var lp: WindowManager.LayoutParams
    private var fullW = 0
    private var collapsed = false
    private var autoFilled = ""

    private var watch: AdbDiscovery.Watch? = null
    @Volatile private var pairPort = 0
    private var statusText = ""
    private var fgStarted = false
    @Volatile private var busy = false

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Theme.load(this)
        nm.createNotificationChannel(NotificationChannel(CH_OVERLAY, "Pairing ADB", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_NOTIF, "Pairing ADB (isi kode)", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false)
        })
        if (Auth.current(this) == null) { showForeground(); stopSelf(); return START_NOT_STICKY }

        when (intent?.action) {
            ACTION_STOP -> { showForeground(); stopSelf(); return START_NOT_STICKY }
            ACTION_MODE_OVERLAY -> Store.put(this, "pair_mode" to "overlay")
            ACTION_MODE_NOTIF -> Store.put(this, "pair_mode" to "notif")
        }
        if (mode(this) == "notif" && !nm.areNotificationsEnabled()) {
            Store.put(this, "pair_mode" to "overlay")
            Themed.toast(this, "Notifikasi dimatikan untuk aplikasi ini, memakai layar mengambang.")
        }
        showForeground()
        if (intent?.action == ACTION_CODE) { startWatch(); handleReply(intent); return START_NOT_STICKY }
        applyMode()
        return START_NOT_STICKY
    }

    private fun showForeground() {
        val n = currentNotification()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NID, n)
            fgStarted = true
        } catch (_: Throwable) {}
    }

    private fun applyMode() {
        startWatch()
        if (mode(this) == "overlay") {
            if (panel == null) buildPanel()
        } else removePanel()
        refreshNotif()
    }

    private fun switchMode(m: String) {
        Store.put(this, "pair_mode" to m)
        if (m == "notif" && !nm.areNotificationsEnabled()) {
            Store.put(this, "pair_mode" to "overlay")
            Themed.toast(this, "Aktifkan notifikasi untuk aplikasi ini dulu di Pengaturan.")
            return
        }
        applyMode()
        Themed.toast(this, if (m == "notif") "Mode notifikasi: tarik bar notifikasi lalu ketik kode pairing." else "Mode layar mengambang.")
    }

    // ------------------------------------------------------------------ penemuan port pairing (mDNS)

    private fun startWatch() {
        if (watch != null) return
        watch = AdbDiscovery.watch(this, AdbDiscovery.PAIRING) { p ->
            pairPort = p ?: 0
            ui.post { onPortChanged() }
        }
    }

    private fun onPortChanged() {
        val f = portField
        if (f != null && pairPort > 0) {
            val cur = f.text.toString()
            if (cur.isBlank() || cur == autoFilled) { autoFilled = pairPort.toString(); f.setText(autoFilled) }
        }
        if (!busy) {
            statusText = if (pairPort > 0) "Port pairing terdeteksi otomatis ($pairPort). Tinggal isi kode 6 digit."
            else "Menunggu dialog 'Pasangkan dengan kode pairing' dibuka…"
            statusView?.text = statusText
        }
        refreshNotif()
    }

    // ------------------------------------------------------------------ proses pairing

    private fun say(t: String) {
        ui.post {
            statusText = t
            statusView?.let {
                it.text = t
                it.setTextColor(if (t.contains("gagal", true) || t.contains("salah", true)) Ui.ERR else Ui.SECONDARY)
            }
            refreshNotif()
        }
    }

    private fun doPair(port: Int, code: String) {
        if (busy) return
        busy = true
        say("Memasangkan…")
        io.execute {
            val ok = AdbHelper.pair(this, port, code)
            if (!ok) {
                busy = false
                say("Pairing gagal: ${AdbHelper.lastError}. Pastikan dialog kode pairing masih terbuka, lalu coba lagi.")
                return@execute
            }
            say("Pairing berhasil. Menghubungkan…")
            val c = AdbHelper.connect(this)
            busy = false
            if (c) {
                say("ADB terhubung ✓ Siap dipakai.")
                ui.postDelayed({ stopSelf() }, 2500)
            } else {
                say("Pairing berhasil, tapi gagal menyambung: ${AdbHelper.lastError}\nNyalakan WiFi & Debugging nirkabel, lalu tekan 'Hubungkan ADB' di aplikasi.")
            }
        }
    }

    /** Balasan dari kolom notifikasi: "123456" (port otomatis) atau "PORT KODE". */
    private fun handleReply(intent: Intent) {
        val txt = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("code")?.toString() ?: ""
        val nums = Regex("\\d+").findAll(txt).map { it.value }.toList()
        val code = nums.firstOrNull { it.length == 6 }
        val port = nums.firstOrNull { it.length in 3..5 }?.toIntOrNull() ?: pairPort.takeIf { it > 0 }
        when {
            code == null -> say("Kode harus 6 digit. Ketik kodenya saja, atau 'PORT KODE' (mis. 39909 123456).")
            port == null -> say("Port pairing belum terdeteksi. Ketik 'PORT KODE', mis. 39909 $code (lihat port di dialog pairing).")
            else -> doPair(port, code)
        }
    }

    // ------------------------------------------------------------------ notifikasi

    private fun currentNotification(): Notification =
        if (mode(this) == "notif") notifPairing() else Themed.notification(this, 3)

    private fun refreshNotif() {
        if (!fgStarted) return
        try { nm.notify(NID, currentNotification()) } catch (_: Throwable) {}
    }

    private fun svcPi(code: Int, action: String, mutable: Boolean = false): PendingIntent {
        var f = PendingIntent.FLAG_UPDATE_CURRENT
        f = f or if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(this, code, Intent(this, PairService::class.java).setAction(action), f)
    }

    private fun notifPairing(): Notification {
        val label = if (pairPort > 0) "Kode 6 digit" else "PORT KODE (mis. 39909 123456)"
        val ri = RemoteInput.Builder("code").setLabel(label).build()
        val reply = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_edit), "Masukkan kode", svcPi(1, ACTION_CODE, true)
        ).addRemoteInput(ri).build()
        val toOverlay = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_more), "Layar mengambang", svcPi(2, ACTION_MODE_OVERLAY)
        ).build()
        val close = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Tutup", svcPi(3, ACTION_STOP)
        ).build()
        val open = PendingIntent.getActivity(
            this, 0, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = statusText.ifBlank {
            if (pairPort > 0) "Port pairing terdeteksi ($pairPort). Ketuk 'Masukkan kode' lalu ketik kode 6 digit."
            else "Buka Debugging nirkabel > Pasangkan dengan kode pairing, lalu ketuk 'Masukkan kode'."
        }
        return Notification.Builder(this, CH_NOTIF)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Pairing ADB nirkabel")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(reply).addAction(toOverlay).addAction(close)
            .build()
    }

    // ------------------------------------------------------------------ panel mengambang

    private fun field(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        setHintTextColor(Ui.HINT)
        setTextColor(Ui.TEXT)
        textSize = 16f
        inputType = InputType.TYPE_CLASS_NUMBER
        background = Ui.inputBg(this@PairService)
        setPadding(dp(14), 0, dp(14), 0)
        layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(48)).apply { topMargin = dp(8) }
    }

    private fun headBtn(label: String, size: Float, f: () -> Unit): TextView = Ui.text(this, label, size, Ui.TEXT, true).apply {
        gravity = Gravity.CENTER
        isClickable = true
        setOnClickListener { f() }
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
    }

    private fun buildPanel() {
        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(this@PairService, Ui.BG, 24, Ui.PRIMARY, 2)
            setPadding(dp(16), dp(6), dp(10), dp(16))
        }

        // kepala panel: tahan & geser untuk memindahkan
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = Ui.text(this, "✥ Pairing ADB Nirkabel", 16f, Ui.TEXT, true).apply { gravity = Gravity.CENTER_VERTICAL }
        titleView = title
        head.addView(title, LinearLayout.LayoutParams(0, dp(44), 1f))
        head.addView(headBtn("🔔", 17f) { switchMode("notif") })
        head.addView(headBtn("–", 24f) { toggleCollapse() })
        p.addView(head, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, dp(6), 0) }
        b.addView(Ui.text(
            this,
            "1) Buka Opsi Developer > Debugging nirkabel > Pasangkan perangkat dengan kode pairing.\n" +
                "2) Port terisi otomatis bila terdeteksi. Isi KODE 6 digit lalu tekan Pairing.\n" +
                "Tahan judul untuk menggeser panel, – untuk memperkecil, 🔔 untuk pindah ke notifikasi.",
            12f, Ui.TEXT2
        ).apply { setPadding(0, dp(2), 0, 0) })

        val port = field("Port pairing (otomatis / mis. 37215)")
        val code = field("Kode pairing 6 digit")
        portField = port
        b.addView(port)
        b.addView(code)

        val st = Ui.text(this, statusText, 12.5f, Ui.SECONDARY).apply { setPadding(0, dp(10), 0, 0) }
        statusView = st

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(
            Ui.button(this, "Pairing", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 14), Ui.ON, heightDp = 46) {
                val pt = port.text.toString().trim().toIntOrNull() ?: pairPort.takeIf { it > 0 }
                val cd = code.text.toString().trim()
                if (pt == null || cd.length < 6) { st.text = "Isi port dan kode 6 digit dulu."; return@button }
                doPair(pt, cd)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { topMargin = dp(12); rightMargin = dp(8) } }
        )
        row.addView(
            Ui.button(this, "Tutup", Ui.round(this, Ui.CARD, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 46) { stopSelf() }
                .apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { topMargin = dp(12) } }
        )
        b.addView(row)
        b.addView(st)
        p.addView(b)
        body = b

        val dm = resources.displayMetrics
        fullW = minOf(dp(330), dm.widthPixels - dp(24))
        lp = WindowManager.LayoutParams(
            fullW, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = Store.get(this@PairService, "pair_x").toIntOrNull() ?: ((dm.widthPixels - fullW) / 2)
            y = Store.get(this@PairService, "pair_y").toIntOrNull() ?: dp(40)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }

        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        head.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; true }
                MotionEvent.ACTION_MOVE -> {
                    val d = resources.displayMetrics
                    lp.x = (ox + (e.rawX - sx)).toInt().coerceIn(0, maxOf(0, d.widthPixels - p.width))
                    lp.y = (oy + (e.rawY - sy)).toInt().coerceIn(0, maxOf(0, d.heightPixels - dp(80)))
                    try { wm.updateViewLayout(p, lp) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    Store.put(this, "pair_x" to lp.x.toString(), "pair_y" to lp.y.toString())
                    true
                }
                else -> false
            }
        }

        Ui.applyFont(p)
        panel = p
        collapsed = false
        wm.addView(p, lp)
        onPortChanged()
    }

    private fun toggleCollapse() {
        val p = panel ?: return
        collapsed = !collapsed
        body?.visibility = if (collapsed) View.GONE else View.VISIBLE
        titleView?.text = if (collapsed) "✥ ADB" else "✥ Pairing ADB Nirkabel"
        lp.width = if (collapsed) WindowManager.LayoutParams.WRAP_CONTENT else fullW
        // saat diperkecil jangan mencuri fokus, supaya dialog kode pairing di belakangnya tetap aktif
        lp.flags = if (collapsed) lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        else lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        try { wm.updateViewLayout(p, lp) } catch (_: Exception) {}
    }

    private fun removePanel() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null; body = null; portField = null; statusView = null; titleView = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        removePanel()
        watch?.stop()
        watch = null
        io.shutdownNow()
        super.onDestroy()
    }
}
