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
        Theme.load(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("bot", "Bot WhatsApp", NotificationManager.IMPORTANCE_LOW))
        val n = Themed.notification(this, 1)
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
