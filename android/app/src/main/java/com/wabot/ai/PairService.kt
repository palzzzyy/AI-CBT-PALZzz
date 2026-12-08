package com.wabot.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Panel mengambang untuk pairing ADB nirkabel. Dibuat mengambang supaya kamu bisa mengisi
 * port + kode sambil layar "Pasangkan perangkat dengan kode pairing" tetap terbuka di belakangnya.
 */
class PairService : Service() {
    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private var panel: LinearLayout? = null
    private lateinit var status: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("pair", "Pairing ADB", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, "pair")
            .setContentTitle("Pairing ADB nirkabel")
            .setContentText("Isi port dan kode pairing di panel mengambang")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(3, n)

        if (Auth.current(this) == null) { stopSelf(); return START_NOT_STICKY }
        if (panel == null) buildPanel()
        return START_NOT_STICKY
    }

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

    private fun buildPanel() {
        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(this@PairService, Color.parseColor("#05080F"), 24, Color.parseColor("#1D4ED8"), 2)
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        p.addView(Ui.text(this, "Pairing ADB Nirkabel", 16f, Color.WHITE, true))
        p.addView(Ui.text(
            this,
            "1) Buka Opsi Developer > Debugging nirkabel > Pasangkan perangkat dengan kode pairing.\n" +
                "2) Isi PORT dan KODE yang tampil di sana ke kolom di bawah, lalu tekan Pairing.",
            12f, Ui.TEXT2
        ).apply { setPadding(0, dp(4), 0, 0) })

        val port = field("Port pairing (mis. 37215)")
        val code = field("Kode pairing 6 digit")
        p.addView(port)
        p.addView(code)

        status = Ui.text(this, "", 12.5f, Ui.SECONDARY).apply { setPadding(0, dp(10), 0, 0) }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(
            Ui.button(this, "Pairing", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 14), Color.WHITE, heightDp = 46) {
                val pt = port.text.toString().trim().toIntOrNull()
                val cd = code.text.toString().trim()
                if (pt == null || cd.length < 6) { status.text = "Isi port dan kode 6 digit dulu."; return@button }
                status.text = "Memasangkan..."
                io.execute {
                    val ok = AdbHelper.pair(this, pt, cd)
                    if (!ok) { ui.post { status.text = "Pairing gagal: ${AdbHelper.lastError}" }; return@execute }
                    ui.post { status.text = "Pairing berhasil. Menghubungkan..." }
                    val c = AdbHelper.connect(this)
                    ui.post {
                        if (c) {
                            status.text = "ADB terhubung ✅ Auto Jawab siap dipakai."
                            ui.postDelayed({ stopSelf() }, 2500)
                        } else {
                            status.text = "Pairing berhasil, tapi gagal menghubungkan: ${AdbHelper.lastError}\n" +
                                "Pastikan Debugging nirkabel menyala, lalu tekan 'Hubungkan ADB' di aplikasi."
                        }
                    }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { topMargin = dp(12); rightMargin = dp(8) } }
        )
        row.addView(
            Ui.button(this, "Tutup", Ui.round(this, Ui.CARD, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 46) { stopSelf() }
                .apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { topMargin = dp(12) } }
        )
        p.addView(row)
        p.addView(status)

        val w = minOf(dp(330), resources.displayMetrics.widthPixels - dp(24))
        val lp = WindowManager.LayoutParams(
            w, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(40)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        panel = p
        wm.addView(p, lp)
    }

    override fun onDestroy() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null
        io.shutdownNow()
        super.onDestroy()
    }
}
