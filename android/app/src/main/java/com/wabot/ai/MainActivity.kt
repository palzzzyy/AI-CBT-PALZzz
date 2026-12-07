package com.wabot.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val fields = ArrayList<EditText>()
    private lateinit var phone: EditText
    private lateinit var status: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() { refreshStatus(); ui.postDelayed(this, 1500) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        col.addView(TextView(this).apply { text = "WA Bot AI"; textSize = 24f })
        col.addView(TextView(this).apply {
            text = "Isi API Key (disimpan hanya di HP ini)."
            setPadding(0, dp(4), 0, dp(12))
        })

        val hints = listOf("V1 - Groq (gsk_...)", "V2 - Gemini (AQ.../AIza...)", "V3 - Cohere", "V4 - OpenRouter (sk-or-...)")
        hints.forEachIndexed { i, h ->
            val e = EditText(this).apply {
                hint = h
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setText(Store.get(this@MainActivity, "k${i + 1}"))
                setSingleLine()
            }
            fields.add(e); col.addView(e)
        }
        phone = EditText(this).apply {
            hint = "Nomor WhatsApp kamu (mis. 628123456789)"
            inputType = InputType.TYPE_CLASS_PHONE
            setText(Store.get(this@MainActivity, "phone"))
        }
        col.addView(phone)

        fun btn(t: String, f: () -> Unit) = Button(this).apply {
            text = t; setOnClickListener { f() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        col.addView(btn("Simpan") { save(); toast("Tersimpan") })
        col.addView(btn("1) Mulai Bot WhatsApp") { startBot() })
        col.addView(btn("Hentikan Bot WhatsApp") { stopService(Intent(this, BotService::class.java)) })
        col.addView(btn("2) Jendela Mengambang + Scan") { startOverlay() })

        status = TextView(this).apply { setPadding(0, dp(16), 0, 0); textSize = 15f }
        col.addView(status)

        setContentView(ScrollView(this).apply { addView(col) })

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun save() {
        Store.put(
            this,
            "k1" to fields[0].text.toString(), "k2" to fields[1].text.toString(),
            "k3" to fields[2].text.toString(), "k4" to fields[3].text.toString(),
            "phone" to phone.text.toString()
        )
    }

    private fun startBot() {
        save()
        val ph = phone.text.toString().trim()
        if (ph.isEmpty()) { toast("Isi nomor WhatsApp dulu"); return }
        startForegroundService(Intent(this, BotService::class.java).putExtra("phone", ph))
    }

    private fun startOverlay() {
        save()
        if (!Settings.canDrawOverlays(this)) {
            toast("Izinkan 'Tampil di atas aplikasi lain', lalu kembali dan tekan lagi")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), 100)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 100 && res == RESULT_OK && data != null) {
            startForegroundService(
                Intent(this, OverlayService::class.java).putExtra("code", res).putExtra("data", data)
            )
            moveTaskToBack(true)
        }
    }

    private fun refreshStatus() {
        val s = try { Native.waStatus() } catch (t: Throwable) { "ERROR:${t.message}" }
        status.text = when {
            s.isEmpty() -> "Bot WhatsApp belum berjalan."
            s == "STARTING" -> "Memulai..."
            s.startsWith("CODE:") -> "Kode tautan: ${s.removePrefix("CODE:")}\n\nBuka WhatsApp > Perangkat tertaut > Tautkan perangkat > Tautkan dengan nomor telepon, lalu masukkan kode ini."
            s.startsWith("QR:") -> "Menunggu penautan. Gunakan kode tautan (isi nomor WhatsApp lalu mulai ulang bot)."
            s == "CONNECTED" -> "Terhubung. Buka chat 'Kirim pesan ke diri sendiri' di WhatsApp dan ketik pertanyaanmu. Ketik /reset untuk hapus riwayat."
            else -> s
        }
    }

    override fun onResume() { super.onResume(); ui.post(poll) }
    override fun onPause() { ui.removeCallbacks(poll); super.onPause() }
}
