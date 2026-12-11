package com.wabot.ai

import android.annotation.SuppressLint
import android.app.KeyguardManager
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
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.input.InputManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Gravity
import android.view.InputDevice
import android.view.View
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/*
 * AI CONTROL GAME — pendamping gaming untuk Game Booster.
 *
 * Yang dilakukan:
 *  - mendeteksi apakah layar sedang menerima sentuhan (jendela sensor 1x1 piksel + FLAG_WATCH_OUTSIDE_TOUCH,
 *    API resmi WindowManager; sistem hanya memberi tahu "ada sentuhan", tanpa koordinat)
 *  - memantau game yang sedang di layar (Akses Penggunaan / UsageStatsManager)
 *  - mengingatkan pengguna bila tidak ada interaksi selama 30/45/60 detik (notifikasi, getar, banner)
 *  - menghentikan pengingat otomatis begitu pengguna menyentuh layar lagi
 *  - (v2) membaca aktivitas tombol & joystick kontroler fisik lewat layanan Aksesibilitas pengamat
 *    (AiInputService, opsional) dan mendeteksi gamepad yang terhubung (InputManager)
 *  - (v3.2) Android 14 ke bawah: joystick analog tidak bisa diamati tanpa mengambilnya dari game, jadi dipakai
 *    pengganti yang aman: sensor gerak kontroler (InputDevice.getSensorManager, Android 12+), konfirmasi lewat
 *    tombol gamepad (semua versi), dan toleransi otomatis saat gamepad terhubung
 *  - (v2) Idle Activity Assistant: tahap "mungkin idle" + toleransi joystick, peringatan awal,
 *    pengingat bertingkat, statistik sesi, dan log real-time
 *
 * Yang TIDAK dilakukan (sengaja): mengirim sentuhan/input otomatis, menghindari sistem AFK,
 * membaca/mengubah memori game, memodifikasi APK, atau butuh root.
 */

// ============================================================================ penyimpanan

object AiControlStore {
    const val L_INFO = 0
    const val L_OK = 1
    const val L_WARN = 2

    class Entry(val ts: Long, val level: Int, val msg: String)

    private fun p(c: Context) = c.getSharedPreferences("ai_control", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = p(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, v: Boolean) {
        if (enabled(c) == v) return
        p(c).edit().putBoolean("enabled", v).apply()
        log(c, L_INFO, if (v) "AI Control Game diaktifkan" else "AI Control Game dimatikan")
    }

    fun interval(c: Context): Int = p(c).getInt("interval", 30).let { if (it == 30 || it == 45 || it == 60) it else 30 }
    fun setInterval(c: Context, s: Int) {
        p(c).edit().putInt("interval", s).apply()
        log(c, L_INFO, "Interval pemeriksaan diubah ke $s detik")
    }

    fun flag(c: Context, k: String, def: Boolean): Boolean = p(c).getBoolean(k, def)
    fun putFlag(c: Context, k: String, v: Boolean) { p(c).edit().putBoolean(k, v).apply() }

    /** Toleransi joystick (detik) sebelum pengingat pertama: 0 / 10 / 20. */
    fun tolerance(c: Context): Int = p(c).getInt("tol", 10).let { if (it == 0 || it == 10 || it == 20) it else 10 }
    fun setTolerance(c: Context, s: Int) {
        p(c).edit().putInt("tol", s).apply()
        log(c, L_INFO, "Toleransi joystick diubah ke $s detik")
    }

    // ---- pendengar real-time (log baru / perubahan status) — dipanggil di thread utama
    val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    fun ping() { main.post { for (l in listeners) try { l() } catch (_: Throwable) {} } }

    // ---- log aktivitas (disimpan, maks 80 baris)
    private val mem = ArrayList<Entry>()
    private var loaded = false
    @Volatile var version = 0
        private set

    @Synchronized
    private fun load(c: Context) {
        if (loaded) return
        loaded = true
        try {
            val a = JSONArray(p(c).getString("log", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                mem.add(Entry(o.optLong("t"), o.optInt("l"), o.optString("m")))
            }
        } catch (_: Exception) {}
    }

    @Synchronized
    private fun save(c: Context) {
        val a = JSONArray()
        for (e in mem) a.put(JSONObject().put("t", e.ts).put("l", e.level).put("m", e.msg))
        p(c).edit().putString("log", a.toString()).apply()
    }

    @Synchronized
    fun log(c: Context, level: Int, msg: String) {
        load(c)
        mem.add(0, Entry(System.currentTimeMillis(), level, msg))
        while (mem.size > 80) mem.removeAt(mem.size - 1)
        version++
        save(c)
        ping()
    }

    @Synchronized
    fun logs(c: Context): List<Entry> { load(c); return ArrayList(mem) }

    @Synchronized
    fun clearLogs(c: Context) { load(c); mem.clear(); version++; save(c); ping() }
}

// ============================================================================ game target

object AiGames {
    /** Paket resmi di Play Store. */
    val KNOWN = linkedMapOf(
        "com.dts.freefireth" to "Free Fire",
        "com.dts.freefiremax" to "Free Fire MAX",
        "com.mobile.legends" to "Mobile Legends: Bang Bang"
    )

    fun installed(c: Context, pkg: String): Boolean =
        try { c.packageManager.getLaunchIntentForPackage(pkg) != null } catch (_: Throwable) { false }

    /** Game yang dipantau: pilihan bawaan + (opsional) semua game di daftar Game Booster. */
    fun targets(c: Context): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        for ((pkg, name) in KNOWN) if (AiControlStore.flag(c, "g_$pkg", true)) m[pkg] = name
        if (AiControlStore.flag(c, "boosterGames", false)) {
            for (g in BoosterStore.games(c)) if (!m.containsKey(g.pkg)) m[g.pkg] = g.name
        }
        return m
    }
}

// ============================================================================ AI Assistance (pesan)

object AiAssist {
    /** Pesan pengingat bertingkat: makin lama tidak aktif, makin tegas. */
    fun reminder(game: String, idleSec: Long, n: Int): String = when {
        n <= 1 -> "$game: tidak ada sentuhan selama $idleSec detik. Ayo kembali bermain!"
        n == 2 -> "Masih di sana? Sudah $idleSec detik tanpa interaksi di $game. Tim dan karaktermu menunggu."
        n == 3 -> "$idleSec detik tidak aktif. Game bisa menganggapmu AFK dan memberi penalti. Kembali sekarang."
        else -> "Pengingat ke-$n: $game sudah $idleSec detik tanpa interaksi. Ketuk notifikasi ini untuk kembali ke game."
    }

    fun welcomeBack(game: String, awaySec: Long, via: String): String =
        "$via terdeteksi setelah $awaySec detik di $game. Selamat datang kembali, notifikasi pengingat dihentikan otomatis."

    fun earlyWarning(game: String, leftSec: Long): String =
        "$game: $leftSec detik lagi kamu dianggap tidak aktif. Sentuh layar bila masih bermain."

    fun signalName(kind: Int): String = when (kind) {
        AiControlService.SIG_PAD -> "Tombol kontroler"
        AiControlService.SIG_STICK -> "Gerakan joystick"
        AiControlService.SIG_KEY -> "Tombol keyboard"
        AiControlService.SIG_TOUCH -> "Sentuhan layar"
        AiControlService.SIG_MOTION -> "Gerakan kontroler"
        else -> "Interaksi"
    }

    fun dur(ms: Long): String {
        val s = ms / 1000L
        return if (s >= 60L) "${s / 60L} mnt ${s % 60L} dtk" else "$s dtk"
    }
}

// ============================================================================ indikator cincin

/** Cincin aktivitas: terisi seiring lamanya layar tanpa interaksi. */
class IdleRingView(c: Context) : View(c) {
    private var frac = 0f
    private var main = "—"
    private var sub = ""
    private var col = Ui.PRIMARY

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    fun show(fraction: Float, mainText: String, subText: String, color: Int) {
        frac = fraction.coerceIn(0f, 1f)
        main = mainText
        sub = subText
        col = color
        invalidate()
    }

    override fun onDraw(cv: Canvas) {
        val s = minOf(width, height).toFloat()
        if (s <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val sw = s * 0.075f
        val r = s / 2f - sw * 1.6f
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)

        glow.strokeWidth = sw * 2.2f
        glow.color = Ui.tint(col, 0x22)
        cv.drawCircle(cx, cy, r, glow)

        track.strokeWidth = sw
        track.color = Ui.BORDER
        cv.drawCircle(cx, cy, r, track)

        arc.strokeWidth = sw
        arc.color = col
        if (frac > 0f) cv.drawArc(rect, -90f, 360f * frac, false, arc)

        // titik skala di luar cincin
        dot.color = Ui.TEXT2
        val ro = r + sw * 1.25f
        for (i in 0 until 24) {
            val a = Math.toRadians(i * 15.0 - 90.0)
            cv.drawCircle(cx + (ro * Math.cos(a)).toFloat(), cy + (ro * Math.sin(a)).toFloat(), if (i % 6 == 0) sw * 0.22f else sw * 0.12f, dot)
        }

        txt.color = Ui.TEXT
        txt.textSize = s * 0.19f
        cv.drawText(main, cx, cy + txt.textSize * 0.2f, txt)
        txt.color = col
        txt.textSize = s * 0.068f
        cv.drawText(sub, cx, cy + s * 0.17f, txt)
    }
}

// ============================================================================ layanan

class AiControlService : Service() {
    companion object {
        const val ACTION_START = "com.wabot.ai.AIC_START"
        const val ACTION_STOP = "com.wabot.ai.AIC_STOP"
        private const val NID = 31
        private const val NID_ALERT = 32
        private const val CH = "ai_control"
        private const val CH_ALERT_OLD = "ai_control_alert"
        private const val CH_ALERT = "ai_control_alert_v2"   // v2: boleh menembus Mode Fokus bila diizinkan
        private const val LEAVE_DELAY_MS = 4000L
        private const val AUTO_STOP_MS = 180_000L
        const val MAX_REMINDERS = 5

        const val ST_OFF = 0
        const val ST_WAIT = 1
        const val ST_ACTIVE = 2
        const val ST_IDLE = 3
        const val ST_PAUSED = 4
        const val ST_SUSPECT = 5            // melewati interval tapi masih dalam toleransi joystick

        const val SIG_TOUCH = 1
        const val SIG_PAD = 2
        const val SIG_STICK = 3
        const val SIG_KEY = 4
        const val SIG_MOTION = 5            // kontroler digerakkan/dipegang (sensor gerak gamepad)

        private const val GYRO_TH = 0.12f   // rad/s: di atas getaran tangan halus, di bawah gerakan main
        private const val ACC_TH = 0.35f    // m/s² perubahan antar sampel
        const val AUTO_TOL_SEC = 15

        /** Joystick analog bisa diamati tanpa mengganggu game (Android 15+ dan sensor kontroler aktif). */
        val analogObservable: Boolean get() = Build.VERSION.SDK_INT >= 35 && AiInputService.connected

        @Volatile var running = false
        @Volatile var state = ST_OFF
        @Volatile var lastTouchAt = 0L      // SystemClock.elapsedRealtime()
        @Volatile var gameName = ""
        @Volatile var gamePkg = ""
        @Volatile var reminders = 0
        @Volatile var touches = 0L
        @Volatile var usageMode = true      // false = tanpa Akses Penggunaan, semua layar dipantau

        // sinyal aktivitas terakhir (sentuh / kontroler)
        @Volatile var lastSignal = 0
        @Volatile var lastSignalAt = 0L
        @Volatile var padEvents = 0L
        @Volatile var lastPadAt = 0L        // tombol atau joystick kontroler
        @Volatile var stickLevel = 0f       // 0..1 besar defleksi joystick terakhir
        @Volatile var lastPadKind = 0       // jenis sinyal kontroler terakhir
        @Volatile var gamepadName = ""      // kontroler fisik yang terhubung ("" = tidak ada)
        @Volatile var padMotion = false     // sensor gerak kontroler sedang dipakai
        @Volatile var padMotionKind = ""    // "giroskop" / "akselerometer"
        @Volatile var effTolSec = 0         // toleransi yang benar-benar dipakai (termasuk otomatis)
        @Volatile var autoTolOn = false

        // statistik Idle Activity Assistant (sesi berjalan)
        @Volatile var sessionStartAt = 0L
        @Volatile var idleEpisodes = 0
        @Volatile var totalIdleMs = 0L
        @Volatile var longestIdleMs = 0L
        @Volatile var totalReminders = 0
        @Volatile var nextActionAt = 0L     // elapsedRealtime tindakan asisten berikutnya (0 = tidak ada)
        @Volatile var nextActionLabel = ""

        @Volatile private var inst: AiControlService? = null

        /** Dipanggil AiInputService (thread utama) saat ada tombol/joystick kontroler. */
        fun signal(kind: Int, level: Float = 0f) { inst?.onActivity(kind, level) }

        // bayangan notifikasi & dialog sistem tidak dihitung sebagai "keluar dari game"
        private val IGNORE = setOf(
            "com.android.systemui", "com.google.android.permissioncontroller", "com.android.permissioncontroller"
        )

        fun start(c: Context) {
            c.startForegroundService(Intent(c, AiControlService::class.java).setAction(ACTION_START))
        }

        fun stop(c: Context) {
            if (running) c.startService(Intent(c, AiControlService::class.java).setAction(ACTION_STOP))
        }

        fun stateLabel(s: Int): String = when (s) {
            ST_WAIT -> "MENUNGGU GAME"
            ST_ACTIVE -> "AKTIF BERMAIN"
            ST_IDLE -> "TIDAK AKTIF"
            ST_PAUSED -> "LAYAR MATI"
            ST_SUSPECT -> "MUNGKIN IDLE"
            else -> "NONAKTIF"
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private val pm by lazy { getSystemService(Context.POWER_SERVICE) as PowerManager }
    private val km by lazy { getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager }

    private var sensor: View? = null
    private var begun = false
    private var tickN = 0
    private var targets: Map<String, String> = emptyMap()
    @Volatile private var pollBusy = false
    private var fgSeen = ""               // thread utama
    private var fgPkg = ""                // thread latar
    private var lastEventTs = 0L          // thread latar
    private var notGameSince = 0L
    private var leftAt = 0L
    private var warnedEarly = false
    private var padSensorMgr: SensorManager? = null
    private var padSensorDev = -1
    private var accPrev: FloatArray? = null
    private var lastMotionSig = 0L
    private var autoTolLogged = false
    private val padSensorListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val v = e.values
            if (v.size < 3) return
            val gyro = e.sensor.type == Sensor.TYPE_GYROSCOPE
            val level: Float
            if (gyro) {
                level = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            } else {
                val p = accPrev
                accPrev = floatArrayOf(v[0], v[1], v[2])
                if (p == null) return
                level = abs(v[0] - p[0]) + abs(v[1] - p[1]) + abs(v[2] - p[2])
            }
            val th = if (gyro) GYRO_TH else ACC_TH
            if (level < th) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastMotionSig < 250L) return
            lastMotionSig = now
            onActivity(SIG_MOTION, (level / (th * 6f)).coerceIn(0f, 1f))
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
    private var suspectLogged = false
    private val inputListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) { scanPads(true) }
        override fun onInputDeviceRemoved(id: Int) { scanPads(true) }
        override fun onInputDeviceChanged(id: Int) { scanPads(false) }
    }

    private val loop = object : Runnable {
        override fun run() {
            try { tick() } catch (_: Throwable) {}
            ui.postDelayed(this, 1000L)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Theme.load(this)
        nm.createNotificationChannel(NotificationChannel(CH, "AI Control Game", NotificationManager.IMPORTANCE_LOW))
        try { nm.deleteNotificationChannel(CH_ALERT_OLD) } catch (_: Throwable) {}
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "Pengingat AI Control Game", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Muncul saat layar tidak disentuh selama interval yang dipilih"
                enableVibration(false) // getar diatur sendiri lewat opsi di aplikasi
                setBypassDnd(true)     // hanya berlaku bila sistem mengizinkan
            }
        )
        inst = this
        try { getSystemService(InputManager::class.java).registerInputDeviceListener(inputListener, ui) } catch (_: Throwable) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startFg()
        if (intent?.action == ACTION_STOP) {
            AiControlStore.putFlag(this, "session", false)
            AiControlStore.log(this, AiControlStore.L_INFO, "AI Control dihentikan (Stop)")
            stopSelf()
            return START_NOT_STICKY
        }
        // dimulai ulang oleh sistem tanpa intent: lanjut hanya bila sesi memang sedang berjalan
        if (intent == null && !AiControlStore.flag(this, "session", false)) { stopSelf(); return START_NOT_STICKY }
        if (!AiControlStore.enabled(this)) { stopSelf(); return START_NOT_STICKY }
        if (!Settings.canDrawOverlays(this)) {
            AiControlStore.log(this, AiControlStore.L_WARN, "Gagal mulai: izin 'Tampil di atas aplikasi lain' belum diberikan")
            AiControlStore.putFlag(this, "session", false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!begun) begin()
        return START_STICKY
    }

    private fun begin() {
        begun = true
        running = true
        AiControlStore.putFlag(this, "session", true)
        usageMode = BoosterEngine.hasUsage(this)
        targets = AiGames.targets(this)
        reminders = 0
        touches = 0L
        gamePkg = ""
        gameName = ""
        lastTouchAt = SystemClock.elapsedRealtime()
        lastSignal = 0
        lastSignalAt = 0L
        padEvents = 0L
        lastPadAt = 0L
        stickLevel = 0f
        sessionStartAt = lastTouchAt
        idleEpisodes = 0
        totalIdleMs = 0L
        longestIdleMs = 0L
        totalReminders = 0
        nextActionAt = 0L
        nextActionLabel = ""
        warnedEarly = false
        suspectLogged = false
        autoTolOn = false
        autoTolLogged = false
        effTolSec = AiControlStore.tolerance(this)
        state = ST_WAIT
        addSensor()
        scanPads(false)
        AiInputService.setWatching(true)
        val names = targets.values.joinToString(", ").ifEmpty { "(belum ada game dipilih)" }
        AiControlStore.log(
            this, AiControlStore.L_OK,
            "AI Control Game dimulai • interval ${AiControlStore.interval(this)} dtk • toleransi joystick ${AiControlStore.tolerance(this)} dtk • " +
                if (usageMode) "memantau: $names" else "tanpa Akses Penggunaan: semua layar dipantau"
        )
        AiControlStore.log(
            this, AiControlStore.L_INFO,
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • sentuhan ✓ • tombol kontroler " +
                (if (AiInputService.connected) "✓" else "✗ (sensor kontroler belum aktif)") +
                " • joystick analog " + (if (analogObservable) "✓" else if (Build.VERSION.SDK_INT >= 35) "✗ (aktifkan sensor kontroler)" else "✗ → pengganti aktif") +
                (if (gamepadName.isNotEmpty()) " • gamepad: $gamepadName" else "")
        )
        refreshNotif()
        ui.removeCallbacks(loop)
        ui.post(loop)
    }

    override fun onDestroy() {
        if (begun) {
            val dur = SystemClock.elapsedRealtime() - sessionStartAt
            AiControlStore.log(
                this, AiControlStore.L_INFO,
                "Ringkasan sesi: ${AiAssist.dur(dur)} • $idleEpisodes kali tidak aktif • total idle ${AiAssist.dur(totalIdleMs)} • " +
                    "terlama ${AiAssist.dur(longestIdleMs)} • $totalReminders pengingat"
            )
        }
        ui.removeCallbacksAndMessages(null)
        io.shutdownNow()
        removeSensor()
        clearAlert()
        AiInputService.setWatching(false)
        detachPadSensor()
        try { getSystemService(InputManager::class.java).unregisterInputDeviceListener(inputListener) } catch (_: Throwable) {}
        if (inst === this) inst = null
        nextActionAt = 0L
        running = false
        state = ST_OFF
        reminders = 0
        gamePkg = ""
        gameName = ""
        AiControlStore.ping()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ sensor sentuhan

    /**
     * Jendela 1x1 piksel di pojok kiri atas. Dengan FLAG_WATCH_OUTSIDE_TOUCH sistem mengirim
     * MotionEvent.ACTION_OUTSIDE setiap kali jari menyentuh layar di luar jendela ini (koordinat
     * dikosongkan oleh sistem demi privasi). Sentuhan tetap diteruskan ke game seperti biasa.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun addSensor() {
        if (sensor != null) return
        val v = View(this)
        v.setOnTouchListener { _, _ -> onActivity(SIG_TOUCH, 0f); false }
        val lp = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            title = "AiControlSensor"
        }
        try {
            wm.addView(v, lp)
            sensor = v
        } catch (e: Throwable) {
            AiControlStore.log(this, AiControlStore.L_WARN, "Sensor sentuhan gagal dipasang: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun removeSensor() {
        val v = sensor ?: return
        sensor = null
        try { wm.removeViewImmediate(v) } catch (_: Throwable) {}
    }

    /**
     * Satu titik masuk untuk semua sinyal aktivitas (sentuhan, tombol/joystick kontroler).
     * Membatalkan notifikasi & pengingat begitu pengguna kembali berinteraksi.
     */
    fun onActivity(kind: Int, level: Float) {
        if (!running) return
        val now = SystemClock.elapsedRealtime()
        val prev = lastTouchAt
        lastTouchAt = now
        lastSignal = kind
        lastSignalAt = now
        if (kind == SIG_TOUCH) touches++ else {
            padEvents++
            lastPadAt = now
            lastPadKind = kind
            if (kind == SIG_STICK || kind == SIG_MOTION) stickLevel = level.coerceIn(0f, 1f)
        }
        warnedEarly = false
        val game = gameName.ifEmpty { "game" }
        if (reminders > 0) {
            val away = now - prev
            idleEpisodes++
            totalIdleMs += away
            if (away > longestIdleMs) longestIdleMs = away
            AiControlStore.log(this, AiControlStore.L_OK, AiAssist.welcomeBack(game, (away / 1000L).coerceAtLeast(1L), AiAssist.signalName(kind)))
            reminders = 0
            clearAlert()
            setState(ST_ACTIVE)
        } else if (state == ST_SUSPECT) {
            AiControlStore.log(
                this, AiControlStore.L_OK,
                "${AiAssist.signalName(kind)} terdeteksi setelah ${AiAssist.dur(now - prev)} — masih dalam toleransi, tidak ada pengingat dikirim"
            )
            setState(ST_ACTIVE)
        }
        suspectLogged = false
    }

    /** Kontroler fisik yang terhubung (InputManager, API resmi). */
    private fun scanPads(announce: Boolean) {
        var name = ""
        var dev: InputDevice? = null
        try {
            for (id in InputDevice.getDeviceIds()) {
                val d = InputDevice.getDevice(id) ?: continue
                val src = d.sources
                val pad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                    (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                val ext = Build.VERSION.SDK_INT < 29 || d.isExternal
                if (pad && ext && !d.isVirtual) { name = d.name ?: "Gamepad"; dev = d; break }
            }
        } catch (_: Throwable) {}
        if (name != gamepadName) {
            val old = gamepadName
            gamepadName = name
            if (announce && running) {
                AiControlStore.log(
                    this, AiControlStore.L_INFO,
                    if (name.isNotEmpty()) "🎮 Gamepad terhubung: $name" +
                        (if (AiInputService.connected) "" else " (aktifkan sensor kontroler agar tombol & joystick terbaca)")
                    else "🎮 Gamepad terputus: $old"
                )
            } else AiControlStore.ping()
        }
        if (running) attachPadSensor(dev)
    }

    /**
     * Pengganti joystick analog di Android 12–14 (dan tambahan di 15+): giroskop/akselerometer di dalam
     * kontroler (mis. DualShock 4, DualSense) lewat InputDevice.getSensorManager(). Tidak butuh izin,
     * tidak menyentuh input game. Kontroler yang dipegang & dimainkan bergerak; yang ditaruh diam tidak.
     */
    private fun attachPadSensor(d: InputDevice?) {
        if (Build.VERSION.SDK_INT < 31) return
        if (d != null && d.id == padSensorDev && padSensorMgr != null) return
        detachPadSensor()
        if (d == null) return
        try {
            val sm = d.sensorManager
            val sensor = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            if (sm.registerListener(padSensorListener, sensor, SensorManager.SENSOR_DELAY_UI, ui)) {
                padSensorMgr = sm
                padSensorDev = d.id
                padMotion = true
                padMotionKind = if (sensor.type == Sensor.TYPE_GYROSCOPE) "giroskop" else "akselerometer"
                AiControlStore.log(this, AiControlStore.L_OK, "Sensor gerak kontroler aktif ($padMotionKind) — gerakan gamepad dihitung sebagai aktivitas")
            }
        } catch (_: Throwable) {}
    }

    private fun detachPadSensor() {
        val sm = padSensorMgr
        if (sm != null) try { sm.unregisterListener(padSensorListener) } catch (_: Throwable) {}
        padSensorMgr = null
        padSensorDev = -1
        accPrev = null
        if (padMotion) { padMotion = false; padMotionKind = ""; AiControlStore.ping() }
    }

    /**
     * Toleransi efektif. Bila gamepad terhubung tetapi joystick analognya tidak bisa diamati
     * (Android 14 ke bawah, atau sensor kontroler belum aktif) dan kontroler tidak punya sensor gerak,
     * toleransi dinaikkan otomatis supaya pemain yang hanya menggerakkan analog tidak dianggap diam.
     */
    private fun effectiveTolMs(): Long {
        val user = AiControlStore.tolerance(this)
        val auto = gamepadName.isNotEmpty() && !analogObservable && !padMotion && AiControlStore.flag(this, "autoTol", true)
        val t = if (auto) max(user, AUTO_TOL_SEC) else user
        if (auto != autoTolOn) {
            autoTolOn = auto
            if (auto && !autoTolLogged) {
                autoTolLogged = true
                AiControlStore.log(
                    this, AiControlStore.L_INFO,
                    "Toleransi otomatis +$AUTO_TOL_SEC dtk: joystick analog gamepad tidak bisa dibaca di Android ${Build.VERSION.RELEASE}. Tombol gamepad tetap terbaca."
                )
            }
        }
        effTolSec = t
        return t * 1000L
    }

    // ------------------------------------------------------------------ pemantauan

    private fun tick() {
        tickN++
        if (tickN % 5 == 1) targets = AiGames.targets(this)
        if (usageMode && !pollBusy) {
            pollBusy = true
            io.execute {
                val p = try { foregroundPkg() } catch (_: Throwable) { fgPkg }
                ui.post { fgSeen = p; pollBusy = false }
            }
        }
        evaluate()
    }

    private fun foregroundPkg(): String {
        val um = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val from = if (lastEventTs == 0L) now - 15_000L else lastEventTs - 500L
        val ev = um.queryEvents(from, now)
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            when (e.eventType) {
                1 -> fgPkg = e.packageName                       // ACTIVITY_RESUMED
                2 -> if (e.packageName == fgPkg) fgPkg = ""      // ACTIVITY_PAUSED
            }
            if (e.timeStamp > lastEventTs) lastEventTs = e.timeStamp
        }
        return fgPkg
    }

    private fun evaluate() {
        val now = SystemClock.elapsedRealtime()

        // 1) layar mati / terkunci: jeda
        if (!pm.isInteractive || km.isKeyguardLocked) {
            if (state != ST_PAUSED) {
                AiControlStore.log(this, AiControlStore.L_INFO, "Layar mati/terkunci — pemantauan dijeda")
                reminders = 0
                clearAlert()
                setState(ST_PAUSED)
            }
            lastTouchAt = now
            return
        }

        // 2) status aplikasi game
        if (usageMode) {
            val p = fgSeen
            val name = targets[p]
            when {
                name != null -> {
                    notGameSince = 0L
                    leftAt = 0L
                    if (gamePkg != p) {
                        gamePkg = p
                        gameName = name
                        lastTouchAt = now
                        AiControlStore.log(this, AiControlStore.L_OK, "$name terdeteksi di layar — AI mulai memantau interaksi")
                        refreshNotif()
                    }
                }
                p.isEmpty() || p in IGNORE -> { notGameSince = 0L }
                gamePkg.isNotEmpty() -> {
                    if (notGameSince == 0L) notGameSince = now
                    else if (now - notGameSince > LEAVE_DELAY_MS) {
                        AiControlStore.log(this, AiControlStore.L_INFO, "$gameName keluar dari layar — pemantauan dijeda")
                        gamePkg = ""
                        gameName = ""
                        notGameSince = 0L
                        leftAt = now
                        reminders = 0
                        clearAlert()
                    }
                }
            }
            if (gamePkg.isEmpty()) {
                setState(ST_WAIT)
                lastTouchAt = now
                if (leftAt > 0L && AiControlStore.flag(this, "autoStop", false) && now - leftAt > AUTO_STOP_MS) {
                    AiControlStore.log(this, AiControlStore.L_INFO, "Game tidak dibuka lagi selama 3 menit — AI Control berhenti otomatis")
                    AiControlStore.putFlag(this, "session", false)
                    stopSelf()
                }
                return
            }
        } else {
            gameName = "Layar"
        }

        // 3) Idle Activity Assistant
        if (state == ST_WAIT || state == ST_PAUSED || state == ST_OFF) {
            lastTouchAt = now
            warnedEarly = false
            suspectLogged = false
            setState(ST_ACTIVE)
        }
        val idle = now - lastTouchAt
        val iv = AiControlStore.interval(this) * 1000L
        val tol = effectiveTolMs()
        val first = iv + tol                                   // pengingat pertama
        val dueAt = first + iv * reminders                     // pengingat berikutnya (bertingkat)
        val game = gameName.ifEmpty { "Game" }

        // a) peringatan awal 10 detik sebelum pengingat pertama (opsional, hanya banner)
        if (reminders == 0 && !warnedEarly && AiControlStore.flag(this, "warnEarly", false) && first > 15_000L && idle >= first - 10_000L) {
            warnedEarly = true
            val msg = AiAssist.earlyWarning(game, ((first - idle) / 1000L).coerceAtLeast(1L))
            AiControlStore.log(this, AiControlStore.L_INFO, "Peringatan awal: $msg")
            Themed.toast(this, "🤖 $msg")
        }

        // b) tahap "mungkin idle": interval terlewati tapi masih dalam toleransi joystick
        if (reminders == 0 && tol > 0L && idle >= iv && idle < first) {
            if (state != ST_SUSPECT) setState(ST_SUSPECT)
            if (!suspectLogged) {
                suspectLogged = true
                AiControlStore.log(
                    this, AiControlStore.L_INFO,
                    "Tidak ada sentuhan baru ${iv / 1000L} dtk — mungkin joystick sedang ditahan. Menunggu toleransi ${tol / 1000L} dtk sebelum mengingatkan"
                )
                // konfirmasi lewat tombol gamepad: berfungsi di semua versi Android (tombol selalu terbaca)
                if (gamepadName.isNotEmpty() && AiInputService.connected && AiControlStore.flag(this, "padCheck", true)) {
                    Themed.toast(this, "🎮 Masih main? Tekan tombol apa saja di gamepad untuk konfirmasi")
                    AiControlStore.log(this, AiControlStore.L_INFO, "Konfirmasi kontroler diminta (tekan tombol gamepad apa saja)")
                }
            }
        }

        // c) pengingat bertingkat
        if (reminders < MAX_REMINDERS && idle >= dueAt) {
            reminders++
            totalReminders++
            setState(ST_IDLE)
            remind(idle / 1000L)
            if (reminders == MAX_REMINDERS) {
                AiControlStore.log(this, AiControlStore.L_INFO, "Batas $MAX_REMINDERS pengingat tercapai — AI menunggu kamu kembali tanpa mengirim pengingat lagi")
            }
        }

        // d) jadwal tindakan berikutnya untuk tampilan
        val nextDue = first + iv * reminders
        when {
            reminders >= MAX_REMINDERS -> { nextActionAt = 0L; nextActionLabel = "Menunggu kamu kembali" }
            reminders == 0 && idle < iv && tol > 0L -> { nextActionAt = lastTouchAt + iv; nextActionLabel = "Tahap mungkin idle" }
            else -> { nextActionAt = lastTouchAt + nextDue; nextActionLabel = "Pengingat #${reminders + 1}" }
        }
    }

    private fun setState(s: Int) {
        if (state != s) {
            state = s
            refreshNotif()
            AiControlStore.ping()
        }
    }

    // ------------------------------------------------------------------ pengingat

    private fun remind(idleSec: Long) {
        val game = gameName.ifEmpty { "Game" }
        val msg = AiAssist.reminder(game, idleSec, reminders)
        // Mode Fokus (Jangan Ganggu) dari Game Booster bisa membisukan notifikasi: banner tetap dipakai
        val dnd = try { nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL } catch (_: Throwable) { false }
        AiControlStore.log(
            this, AiControlStore.L_WARN,
            "Pengingat #$reminders: $msg" + if (dnd) " (Mode Fokus aktif: dikirim lewat banner & getar)" else ""
        )

        val open = gameIntent()
        val n = Notification.Builder(this, CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("AI Control Game • tidak aktif ${idleSec} dtk")
            .setContentText(msg)
            .setStyle(Notification.BigTextStyle().bigText(msg))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(System.currentTimeMillis() - idleSec * 1000L)
            .setShowWhen(true)
            .setUsesChronometer(true)        // hitung lama tidak aktif secara langsung
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Kembali ke game", open).build())
            .addAction(Notification.Action.Builder(null, "Stop AI", stopPi()).build())
            .build()
        try { nm.notify(NID_ALERT, n) } catch (_: Throwable) {}

        if (AiControlStore.flag(this, "vibrate", true)) vibrate()
        if (dnd || AiControlStore.flag(this, "banner", true)) Themed.toast(this, "🤖 AI Control Game\n$msg")
    }

    private fun clearAlert() {
        try { nm.cancel(NID_ALERT) } catch (_: Throwable) {}
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        try {
            val v: Vibrator = if (Build.VERSION.SDK_INT >= 31)
                getSystemService(VibratorManager::class.java).defaultVibrator
            else getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            val aa = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            if (v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 160, 110, 160), -1), aa)
        } catch (_: Throwable) {}
    }

    // ------------------------------------------------------------------ notifikasi layanan

    private fun stopPi(): PendingIntent = PendingIntent.getService(
        this, 3, Intent(this, AiControlService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun panelPi(): PendingIntent = PendingIntent.getActivity(
        this, 4, Intent(this, AiControlActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** Ketuk pengingat = buka lagi game yang sedang dimainkan (tindakan pengguna sendiri). */
    private fun gameIntent(): PendingIntent {
        val launch = if (gamePkg.isNotEmpty()) packageManager.getLaunchIntentForPackage(gamePkg) else null
        return if (launch != null) PendingIntent.getActivity(
            this, 5, launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        ) else panelPi()
    }

    private fun buildNotif(): Notification {
        val sub = when (state) {
            ST_WAIT -> "Menunggu Free Fire / MLBB dibuka"
            ST_PAUSED -> "Layar mati, pemantauan dijeda"
            ST_IDLE -> "${gameName.ifEmpty { "Game" }}: tidak ada interaksi"
            ST_SUSPECT -> "${gameName.ifEmpty { "Game" }}: mungkin joystick ditahan"
            ST_ACTIVE -> "${gameName.ifEmpty { "Game" }}: kamu aktif bermain"
            else -> "Memulai…"
        }
        return Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("AI Control Game • ${stateLabel(state)}")
            .setContentText("$sub • interval ${AiControlStore.interval(this)} dtk")
            .setContentIntent(panelPi())
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stopPi()).build())
            .build()
    }

    private fun startFg() {
        val n = buildNotif()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NID, n)
        } catch (_: Throwable) {}
    }

    private fun refreshNotif() {
        if (running) try { nm.notify(NID, buildNotif()) } catch (_: Throwable) {}
    }
}
