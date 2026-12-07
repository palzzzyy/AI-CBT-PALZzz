package com.wabot.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

class BotService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("bot", "Bot WhatsApp", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, "bot")
            .setContentTitle("Bot WhatsApp AI aktif")
            .setContentText("Kirim pesan ke diri sendiri di WhatsApp untuk bertanya")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
        if (Auth.current(this) == null) { stopSelf(); return START_NOT_STICKY }
        val phone = intent?.getStringExtra("phone") ?: Store.get(this, "phone")
        NetBinder.start(this, "bot")
        Native.setConfig(Store.configJson(this))
        Native.startWhatsApp(filesDir.absolutePath, phone)
        return START_STICKY
    }

    override fun onDestroy() {
        try { Native.stopWhatsApp() } catch (_: Throwable) {}
        NetBinder.stop(this, "bot")
        super.onDestroy()
    }
}
