package com.wabot.ai

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextPaint
import android.text.TextUtils
import android.view.*
import android.widget.*

/** Dialog, notifikasi sekilas (pengganti Toast), dan notifikasi status yang mengikuti tema. */
object Themed {
    /** Blur asli untuk Liquid Glass (Android 12+, bila HP mendukung blur antar jendela). */
    fun blur(c: Context, lp: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= 31 && Theme.cur.style == Style.GLASS) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = Ui.dp(c, 20)
        }
    }

    fun dialog(a: Activity, title: String, build: (LinearLayout, Dialog) -> Unit) {
        val dlg = Dialog(a)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(a, Ui.CARD, 20, Ui.BORDER, 2)
            val p = Ui.dp(a, 18)
            setPadding(p, p, p, p)
        }
        box.addView(Ui.text(a, title, 18f, Ui.TEXT, true))
        build(box, dlg)
        Ui.applyFont(box)
        dlg.setContentView(ScrollView(a).apply { addView(box) })
        dlg.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.attributes = w.attributes.also { blur(a, it) }
        }
        dlg.show()
        dlg.window?.setLayout((a.resources.displayMetrics.widthPixels * 0.9f).toInt(), Ui.WRAP)
    }

    fun option(c: Context, label: String, onClick: () -> Unit) =
        Ui.button(c, label, Ui.round(c, Ui.BG2, 12, Ui.BORDER, 1), Ui.TEXT, heightDp = 46, onClick = onClick)

    private var banner: View? = null
    private val ui = Handler(Looper.getMainLooper())

    fun toast(c: Context, msg: String) {
        // tanpa izin overlay, pakai Toast bawaan supaya pesan tetap terlihat
        if (!Settings.canDrawOverlays(c)) { Toast.makeText(c, msg, Toast.LENGTH_LONG).show(); return }
        val app = c.applicationContext
        val wm = app.getSystemService(WindowManager::class.java)
        fun remove(v: View?) { if (v != null && v.isAttachedToWindow) wm.removeView(v) }
        remove(banner)
        val v = Ui.text(app, msg, 13.5f, Ui.TEXT, true).apply {
            gravity = Gravity.CENTER
            background = Ui.round(app, Ui.CARD, 16, Ui.BORDER, 2)
            setPadding(Ui.dp(app, 18), Ui.dp(app, 14), Ui.dp(app, 18), Ui.dp(app, 16))
        }
        val lp = WindowManager.LayoutParams(
            (app.resources.displayMetrics.widthPixels * 0.88f).toInt(), Ui.WRAP,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = Ui.dp(app, 90); alpha = 0.8f }
        try { wm.addView(v, lp) } catch (_: Exception) { return }
        banner = v
        ui.postDelayed({ remove(v) }, 3200)
    }

    /** Isi notifikasi digambar sebagai gambar supaya latar, warna, dan font ikut tema. */
    private fun image(c: Context, title: String, text: String): Bitmap {
        val d = c.resources.displayMetrics.density
        val w = (300 * d).toInt(); val h = (48 * d).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(Theme.cur.bg)
        ThemeDrawable(Theme.cur, Ui.CARD, Ui.CARD, Ui.BORDER, d, 12 * d, d).apply { setBounds(0, 0, w, h); draw(cv) }
        fun line(s: String, size: Float, color: Int, bold: Boolean, y: Float) {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size * d; this.color = color
                typeface = Theme.cur.face(if (bold) Typeface.BOLD else Typeface.NORMAL)
            }
            cv.drawText(TextUtils.ellipsize(s, p, w - 24 * d, TextUtils.TruncateAt.END).toString(), 12 * d, y * d, p)
        }
        line(title, 14f, Ui.TEXT, true, 21f)
        line(text, 11f, Ui.TEXT2, false, 37f)
        return bmp
    }

    /** id: 1 = bot, 2 = jendela mengambang, 3 = pairing. */
    fun notification(c: Context, id: Int): Notification {
        val channel = arrayOf("bot", "overlay", "pair")[id - 1]
        val title = arrayOf("Bot WhatsApp AI aktif", "AI PALZzz aktif", "Pairing ADB nirkabel")[id - 1]
        val text = arrayOf("Kirim pesan ke diri sendiri di WhatsApp", "Ketuk ikon bulat untuk membuka menu", "Isi port dan kode di panel mengambang")[id - 1]
        val icon = intArrayOf(android.R.drawable.stat_notify_chat, android.R.drawable.ic_menu_search, android.R.drawable.stat_notify_sync)[id - 1]
        val view = RemoteViews(c.packageName, R.layout.notif).apply {
            setImageViewBitmap(R.id.img, image(c, title, text))
            setContentDescription(R.id.img, "$title. $text")
        }
        val b = Notification.Builder(c, channel)
            .setContentTitle(title).setContentText(text).setSmallIcon(icon)
            .setColor(Ui.PRIMARY)
            .setOnlyAlertOnce(true)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(view)
        if (id == 2) {
            fun action(label: String, a: String, code: Int) = b.addAction(Notification.Action.Builder(
                null, label, PendingIntent.getService(c, code, Intent(c, OverlayService::class.java).setAction(a),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            ).build())
            action("Tampilkan ikon", OverlayService.ACTION_SHOW, 1)
            action("Berhenti", OverlayService.ACTION_STOP, 2)
        }
        return b.build()
    }

    /** Gambar ulang notifikasi yang sedang tampil setelah tema diganti. */
    fun refreshNotifications(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.activeNotifications.filter { it.id == 1 || it.id == 2 }.forEach { nm.notify(it.id, notification(c, it.id)) }
    }
}
