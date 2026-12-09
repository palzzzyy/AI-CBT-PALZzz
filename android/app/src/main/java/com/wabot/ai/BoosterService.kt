package com.wabot.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Pemantau Game Booster (foreground service):
 *  - mendeteksi game yang dibuka (izin Akses Penggunaan) lalu menerapkan profilnya, dan mengembalikannya saat game ditutup
 *  - HUD mini (RAM, suhu, ping, FPS lewat ADB) dan crosshair di atas game
 *  - peringatan suhu
 */
class BoosterService : Service() {
    companion object {
        const val ACTION_START = "com.wabot.ai.BOOST_START"
        const val ACTION_PLAY = "com.wabot.ai.BOOST_PLAY"
        const val ACTION_RESTORE = "com.wabot.ai.BOOST_RESTORE"
        const val ACTION_STOP = "com.wabot.ai.BOOST_STOP"
        const val EXTRA_PKG = "pkg"
        private const val NID = 21
        private const val CH = "booster"
        private const val CH_ALERT = "booster_alert"
        private const val LOOP_MS = 2000L
        private const val LEAVE_DELAY_MS = 4000L

        @Volatile var running = false
        @Volatile var activePkg = ""

        fun start(c: Context) {
            c.startForegroundService(Intent(c, BoosterService::class.java).setAction(ACTION_START))
        }

        fun play(c: Context, pkg: String) {
            c.startForegroundService(Intent(c, BoosterService::class.java).setAction(ACTION_PLAY).putExtra(EXTRA_PKG, pkg))
        }

        fun restoreNow(c: Context) {
            c.startForegroundService(Intent(c, BoosterService::class.java).setAction(ACTION_RESTORE))
        }

        /** Jalankan layanan bila ada yang perlu dipantau (auto-boost / peringatan suhu). */
        fun ensureIfNeeded(c: Context) {
            if (BoosterStore.flag(c, "auto", false) || BoosterStore.flag(c, "tempAlert", false)) start(c)
        }

        // paket yang tidak dianggap "meninggalkan game" (bayangan notifikasi, dialog izin, aplikasi ini)
        private val IGNORE = setOf(
            "com.android.systemui", "com.google.android.permissioncontroller", "com.android.permissioncontroller"
        )
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    private var hud: TextView? = null
    private var cross: View? = null
    private var fgStarted = false
    private var lastEventTs = 0L
    private var fgPkg = ""
    private var notGameSince = 0L
    private var sessionStart = 0L
    private var tick = 0
    private var lastAlert = 0L
    @Volatile private var pingMs: Int? = null
    @Volatile private var fpsVal: Int? = null
    private var fpsLayer: String? = null

    private val loop = object : Runnable {
        override fun run() {
            io.execute { try { poll() } catch (_: Throwable) {} }
            ui.postDelayed(this, LOOP_MS)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Theme.load(this)
        running = true
        nm.createNotificationChannel(NotificationChannel(CH, "Game Booster", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Peringatan suhu", NotificationManager.IMPORTANCE_HIGH))
        // sesi sisa dari proses yang mati: kembalikan bila game itu tidak sedang dibuka
        activePkg = BoosterEngine.sessionActive(this)
        if (activePkg.isNotEmpty()) sessionStart = BoosterEngine.sessionStart(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startFg()
        when (intent?.action) {
            ACTION_PLAY -> {
                val g = BoosterStore.find(this, intent?.getStringExtra(EXTRA_PKG) ?: "")
                if (g != null) startSession(g)
            }
            ACTION_RESTORE -> endSession(true)
            ACTION_STOP -> {
                BoosterStore.putFlag(this, "auto", false)
                BoosterStore.putFlag(this, "tempAlert", false)
                endSession(true)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (intent?.action == ACTION_START &&
            !BoosterStore.flag(this, "auto", false) && !BoosterStore.flag(this, "tempAlert", false) && activePkg.isEmpty()
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        ui.removeCallbacks(loop)
        ui.post(loop)
        return START_STICKY
    }

    // ------------------------------------------------------------------ notifikasi

    private fun svcPi(code: Int, action: String): PendingIntent = PendingIntent.getService(
        this, code, Intent(this, BoosterService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotif(): Notification {
        val g = if (activePkg.isEmpty()) null else BoosterStore.find(this, activePkg)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, BoosterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle(if (g != null) "Game Booster: ${g.name}" else "Game Booster aktif")
            .setContentText(if (g != null) "Profil diterapkan. Dikembalikan saat game ditutup." else "Memantau game yang kamu buka.")
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (g != null) b.addAction(Notification.Action.Builder(null, "Balik normal", svcPi(1, ACTION_RESTORE)).build())
        b.addAction(Notification.Action.Builder(null, "Berhenti", svcPi(2, ACTION_STOP)).build())
        return b.build()
    }

    private fun startFg() {
        val n = buildNotif()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NID, n)
            fgStarted = true
        } catch (_: Throwable) {}
    }

    private fun refreshNotif() {
        if (fgStarted) try { nm.notify(NID, buildNotif()) } catch (_: Throwable) {}
    }

    // ------------------------------------------------------------------ deteksi game (thread latar)

    private fun foregroundPkg(): String {
        val um = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val from = if (lastEventTs == 0L) now - 15_000L else lastEventTs - 500L
        val ev = um.queryEvents(from, now)
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            when (e.eventType) {
                1 -> fgPkg = e.packageName                       // ACTIVITY_RESUMED / MOVE_TO_FOREGROUND
                2 -> if (e.packageName == fgPkg) fgPkg = ""      // ACTIVITY_PAUSED / MOVE_TO_BACKGROUND
            }
            if (e.timeStamp > lastEventTs) lastEventTs = e.timeStamp
        }
        return fgPkg
    }

    private fun poll() {
        tick++
        val watching = BoosterStore.flag(this, "auto", false) || activePkg.isNotEmpty()
        if (watching && BoosterEngine.hasUsage(this)) {
            val pkg = foregroundPkg()
            ui.post { onForeground(pkg) }
        }

        val g = if (activePkg.isEmpty()) null else BoosterStore.find(this, activePkg)
        if (g != null) {
            if (g.ping && tick % 2 == 0) pingMs = BoosterEngine.ping()
            if (BoosterStore.flag(this, "hud", false)) fpsVal = fpsProbe(g.pkg)
        }
        ui.post { updateOverlays() }

        if (BoosterStore.flag(this, "tempAlert", false)) {
            val b = BoosterEngine.battery(this)
            val limit = BoosterStore.num(this, "tempLimit", 38)
            val now = System.currentTimeMillis()
            if (b.tempC >= limit && now - lastAlert > 180_000L) {
                lastAlert = now
                val n = Notification.Builder(this, CH_ALERT)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentTitle("Suhu perangkat tinggi")
                    .setContentText("%.1f°C melewati batas %d°C. Istirahatkan HP sebentar.".format(b.tempC, limit))
                    .setAutoCancel(true)
                    .build()
                try { nm.notify(NID + 1, n) } catch (_: Throwable) {}
            }
        }
    }

    /** FPS game dari `dumpsys SurfaceFlinger --latency` lewat ADB nirkabel (hanya bila ADB sudah tersambung). */
    private fun fpsProbe(pkg: String): Int? {
        if (!AdbHelper.connected) return null
        return try {
            var layer = fpsLayer
            if (layer == null || !layer.contains(pkg)) {
                val list = AdbHelper.exec(this, "dumpsys SurfaceFlinger --list")
                val cands = list.lines().map { it.trim() }
                    .filter { it.contains(pkg) && !it.startsWith("Background") && !it.contains("Splash", true) }
                layer = cands.firstOrNull { it.startsWith("SurfaceView") } ?: cands.firstOrNull()
                fpsLayer = layer
            }
            if (layer == null) return null
            val out = AdbHelper.exec(this, "dumpsys SurfaceFlinger --latency '$layer'")
            val ts = ArrayList<Long>()
            for (ln in out.lines().drop(1)) {
                val parts = ln.trim().split(Regex("\\s+"))
                if (parts.size >= 3) {
                    val t = parts[1].toLongOrNull() ?: continue
                    if (t > 0L && t < Long.MAX_VALUE / 2) ts.add(t)
                }
            }
            if (ts.size < 10) return null
            val span = (ts.maxOrNull()!! - ts.minOrNull()!!) / 1e9
            if (span < 0.2) null else ((ts.size - 1) / span).roundToInt()
        } catch (_: Throwable) { null }
    }

    // ------------------------------------------------------------------ sesi (thread utama)

    private fun onForeground(pkg: String) {
        val g = if (pkg.isEmpty()) null else BoosterStore.find(this, pkg)
        val now = System.currentTimeMillis()
        if (g != null) {
            notGameSince = 0L
            if (activePkg != g.pkg) startSession(g)
        } else if (activePkg.isNotEmpty()) {
            if (pkg == packageName || pkg in IGNORE) { notGameSince = 0L; return }
            if (notGameSince == 0L) notGameSince = now
            else if (now - notGameSince > LEAVE_DELAY_MS) endSession(false)
        }
    }

    private fun startSession(g: GameProfile) {
        if (activePkg == g.pkg) return
        activePkg = g.pkg
        sessionStart = System.currentTimeMillis()
        notGameSince = 0L
        pingMs = null
        fpsVal = null
        fpsLayer = null
        refreshNotif()
        io.execute {
            val notes = BoosterEngine.applyProfile(this, g)
            var freed = 0L
            if (g.cleanRam) freed = BoosterEngine.cleanRam(this, setOf(g.pkg))
            BoosterStore.addHistory(this, "Game: ${g.name}", freed, 0f)
            ui.post {
                val extra = if (g.cleanRam) " • RAM +$freed MB" else ""
                Themed.toast(this, "Game Booster: ${g.name}$extra" + if (notes.isEmpty()) "" else "\n" + notes.joinToString(" • "))
                updateOverlays()
            }
        }
    }

    private fun endSession(force: Boolean) {
        val g = if (activePkg.isEmpty()) null else BoosterStore.find(this, activePkg)
        val had = activePkg.isNotEmpty() || BoosterEngine.sessionActive(this).isNotEmpty()
        if (!had) return
        val minutes = if (sessionStart > 0) ((System.currentTimeMillis() - sessionStart) / 60_000L).toInt() else 0
        activePkg = ""
        notGameSince = 0L
        hideOverlays()
        refreshNotif()
        io.execute {
            if (g == null || g.restore || force) BoosterEngine.restore(this) else BoosterEngine.forgetSession(this)
            if (g != null) { g.lastPlayMin = minutes; BoosterStore.upsert(this, g) }
            ui.post {
                Themed.toast(this, "Game Booster: pengaturan dikembalikan")
                refreshNotif()
                if (!BoosterStore.flag(this, "auto", false) && !BoosterStore.flag(this, "tempAlert", false) && activePkg.isEmpty()) stopSelf()
            }
        }
    }

    // ------------------------------------------------------------------ overlay (HUD + crosshair)

    private fun overlayLp(w: Int, h: Int, gravity: Int, x: Int, y: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply { this.gravity = gravity; this.x = x; this.y = y }

    private fun updateOverlays() {
        val g = if (activePkg.isEmpty()) null else BoosterStore.find(this, activePkg)
        if (g == null || !BoosterEngine.canOverlay(this)) { hideOverlays(); return }

        if (BoosterStore.flag(this, "hud", false)) {
            val m = BoosterEngine.mem(this)
            val b = BoosterEngine.battery(this)
            val parts = ArrayList<String>()
            parts.add("RAM ${m.usedPct}%")
            parts.add("%.0f°C".format(b.tempC))
            if (g.ping) parts.add(pingMs?.let { "$it ms" } ?: "— ms")
            parts.add(fpsVal?.let { "$it FPS" } ?: "FPS —")
            val v = hud ?: TextView(this).apply {
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextColor(Ui.TEXT)
                setPadding(Ui.dp(this@BoosterService, 8), Ui.dp(this@BoosterService, 4), Ui.dp(this@BoosterService, 8), Ui.dp(this@BoosterService, 4))
                background = Ui.round(this@BoosterService, Ui.tint(Ui.BG, 0xCC), 10, Ui.PRIMARY, 1)
                try {
                    wm.addView(this, overlayLp(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START, Ui.dp(this@BoosterService, 8), Ui.dp(this@BoosterService, 36)))
                } catch (_: Throwable) {}
            }.also { hud = it }
            v.text = parts.joinToString("  ")
        } else removeHud()

        if (BoosterStore.flag(this, "cross", false)) {
            if (cross == null) {
                val size = Ui.dp(this, 56)
                val col = intArrayOf(0xFF00FF9C.toInt(), 0xFF00E5FF.toInt(), 0xFFFF4D6D.toInt(), 0xFFFFD166.toInt())[BoosterStore.num(this, "crossColor", 2).coerceIn(0, 3)]
                val cv = CrosshairView(this, BoosterStore.num(this, "crossShape", 0), col)
                try { wm.addView(cv, overlayLp(size, size, Gravity.CENTER, 0, 0)); cross = cv } catch (_: Throwable) {}
            }
        } else removeCross()
    }

    private fun removeHud() { hud?.let { try { wm.removeView(it) } catch (_: Throwable) {} }; hud = null }
    private fun removeCross() { cross?.let { try { wm.removeView(it) } catch (_: Throwable) {} }; cross = null }
    private fun hideOverlays() { removeHud(); removeCross() }

    override fun onDestroy() {
        running = false
        ui.removeCallbacksAndMessages(null)
        hideOverlays()
        io.shutdownNow()
        super.onDestroy()
    }
}
