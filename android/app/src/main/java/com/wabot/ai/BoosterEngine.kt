package com.wabot.ai

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Debug
import android.os.Process
import android.provider.Settings
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs

/**
 * Fungsi sistem Game Booster. Semuanya memakai API resmi Android tanpa root:
 * killBackgroundProcesses, Jangan Ganggu (izin akses kebijakan notifikasi), Settings.System (izin ubah setelan sistem),
 * UsageStats (izin akses penggunaan) dan BatteryManager.
 */
object BoosterEngine {
    class AppInfo(val pkg: String, val label: String, val system: Boolean)
    class Mem(val totalMb: Long, val availMb: Long) {
        val usedPct: Int get() = if (totalMb <= 0) 0 else (((totalMb - availMb) * 100) / totalMb).toInt()
    }
    class Batt(
        val pct: Int, val charging: Boolean, val tempC: Float, val mv: Int, val health: String,
        val mA: Int, val watts: Float, val hoursLeft: Float?
    )

    // ------------------------------------------------------------------ memori, CPU, jaringan

    fun mem(c: Context): Mem {
        val mi = ActivityManager.MemoryInfo()
        c.getSystemService(ActivityManager::class.java).getMemoryInfo(mi)
        return Mem(mi.totalMem / 1048576L, mi.availMem / 1048576L)
    }

    fun appMemMb(): Float {
        val mi = Debug.MemoryInfo()
        Debug.getMemoryInfo(mi)
        return mi.totalPss / 1024f
    }

    /** (MHz tertinggi yang terbaca, jumlah inti). MHz 0 bila sysfs tidak bisa dibaca di HP ini. */
    fun cpu(): Pair<Int, Int> {
        val cores = Runtime.getRuntime().availableProcessors()
        var best = 0
        for (i in 0 until cores) {
            try {
                val khz = File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq").readText().trim().toLong()
                best = maxOf(best, (khz / 1000).toInt())
            } catch (_: Throwable) {}
        }
        return Pair(best, cores)
    }

    fun netType(c: Context): String {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "Offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Seluler"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Lain"
        }
    }

    /** Ping = waktu sambung TCP ke 1.1.1.1:443 (median 3 kali). Panggil dari thread latar. */
    fun ping(): Int? {
        val times = ArrayList<Int>()
        for (i in 0 until 3) {
            try {
                val t0 = System.nanoTime()
                Socket().use { it.connect(InetSocketAddress("1.1.1.1", 443), 2000) }
                times.add(((System.nanoTime() - t0) / 1_000_000L).toInt())
            } catch (_: Throwable) {}
        }
        return if (times.isEmpty()) null else times.sorted()[times.size / 2]
    }

    // ------------------------------------------------------------------ cache aplikasi sendiri

    private fun dirSize(f: File?): Long {
        if (f == null || !f.exists()) return 0L
        if (f.isFile) return f.length()
        var s = 0L
        f.listFiles()?.forEach { s += dirSize(it) }
        return s
    }

    fun cacheBytes(c: Context): Long = dirSize(c.cacheDir) + dirSize(c.externalCacheDir)

    fun clearCache(c: Context): Long {
        val before = cacheBytes(c)
        c.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        c.externalCacheDir?.listFiles()?.forEach { it.deleteRecursively() }
        return maxOf(0L, before - cacheBytes(c))
    }

    // ------------------------------------------------------------------ daftar aplikasi & RAM

    fun launchableApps(c: Context): List<AppInfo> {
        val pm = c.packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val out = ArrayList<AppInfo>()
        for (p in pm.queryIntentActivities(q, 0).map { it.activityInfo.packageName }.distinct()) {
            try {
                val ai = pm.getApplicationInfo(p, 0)
                out.add(AppInfo(p, pm.getApplicationLabel(ai).toString(), (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0))
            } catch (_: Throwable) {}
        }
        return out.sortedBy { it.label.lowercase() }
    }

    fun icon(c: Context, pkg: String): Drawable? = try { c.packageManager.getApplicationIcon(pkg) } catch (_: Throwable) { null }

    private fun protectedPkgs(c: Context): Set<String> {
        val s = HashSet<String>()
        s.add(c.packageName)
        try {
            Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')?.let { s.add(it) }
        } catch (_: Throwable) {}
        try {
            val home = c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            home?.activityInfo?.packageName?.let { s.add(it) }
        } catch (_: Throwable) {}
        return s
    }

    /**
     * Hentikan proses latar aplikasi lain (killBackgroundProcesses). Ini aman: aplikasi yang sedang tampil, keyboard,
     * launcher, dan aplikasi ini tidak disentuh. Hasilnya = selisih RAM kosong; bisa kecil (Android memuat ulang sebagian).
     * Panggil dari thread latar.
     */
    fun cleanRam(c: Context, keep: Set<String>): Long {
        val before = mem(c).availMb
        val am = c.getSystemService(ActivityManager::class.java)
        val skip = protectedPkgs(c) + keep
        for (a in launchableApps(c)) {
            if (a.pkg in skip) continue
            try { am.killBackgroundProcesses(a.pkg) } catch (_: Throwable) {}
        }
        try { Thread.sleep(700) } catch (_: InterruptedException) {}
        return maxOf(0L, mem(c).availMb - before)
    }

    // ------------------------------------------------------------------ izin

    fun hasDnd(c: Context): Boolean = c.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
    fun canWriteSettings(c: Context): Boolean = Settings.System.canWrite(c)
    fun canOverlay(c: Context): Boolean = Settings.canDrawOverlays(c)
    fun notificationsOn(c: Context): Boolean = c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    @Suppress("DEPRECATION")
    fun hasUsage(c: Context): Boolean = try {
        val ao = c.getSystemService(AppOpsManager::class.java)
        ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) { false }

    // ------------------------------------------------------------------ Jangan Ganggu

    fun dndFilter(c: Context): Int = c.getSystemService(NotificationManager::class.java).currentInterruptionFilter

    fun setDndFilter(c: Context, f: Int) {
        try { if (hasDnd(c)) c.getSystemService(NotificationManager::class.java).setInterruptionFilter(f) } catch (_: Throwable) {}
    }

    // ------------------------------------------------------------------ baterai

    fun battery(c: Context): Batt {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else 0
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val temp = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val mv = i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val health = when (i?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0) ?: 0) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Baik"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Terlalu panas"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Rusak"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Tegangan berlebih"
            BatteryManager.BATTERY_HEALTH_COLD -> "Terlalu dingin"
            else -> "Tidak diketahui"
        }
        val bm = c.getSystemService(BatteryManager::class.java)
        val raw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        // sebagian HP melaporkan mikroampere, sebagian miliampere
        val mAabs = if (abs(raw) < 10000) abs(raw) else abs(raw) / 1000
        val mA = if (charging) mAabs else -mAabs
        val watts = mAabs / 1000f * mv / 1000f
        val counterUah = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val hours = if (!charging && mAabs > 0 && counterUah > 0) (counterUah / 1000f) / mAabs else null
        return Batt(pct, charging, temp, mv, health, mA, watts, hours)
    }

    // ------------------------------------------------------------------ sesi game: terapkan & kembalikan

    private fun sess(c: Context) = c.getSharedPreferences("booster_sess", Context.MODE_PRIVATE)

    fun sessionActive(c: Context): String = sess(c).getString("active", "") ?: ""

    /** Terapkan profil. Keadaan awal disimpan SEKALI (di disk) agar tetap bisa dikembalikan walau proses mati. */
    fun applyProfile(c: Context, g: GameProfile): List<String> {
        val sp = sess(c)
        val cr = c.contentResolver
        val notes = ArrayList<String>()
        if (sessionActive(c).isEmpty()) {
            val e = sp.edit()
            e.putInt("dnd", if (hasDnd(c)) dndFilter(c) else -1)
            e.putInt("bm", Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 1))
            e.putInt("bv", Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128))
            val syncOn = try { ContentResolver.getMasterSyncAutomatically() } catch (_: Throwable) { true }
            e.putInt("sync", if (syncOn) 1 else 0)
            e.putFloat("minhz", Settings.System.getFloat(cr, "min_refresh_rate", 0f))
            e.putFloat("peakhz", Settings.System.getFloat(cr, "peak_refresh_rate", 0f))
            e.commit()
        }
        sp.edit().putString("active", g.pkg).putLong("t0", System.currentTimeMillis()).commit()

        if (g.dnd) {
            if (hasDnd(c)) { setDndFilter(c, NotificationManager.INTERRUPTION_FILTER_PRIORITY); notes.add("Mode Fokus aktif") }
            else notes.add("Mode Fokus dilewati: izin Jangan Ganggu belum diberikan")
        }
        if (g.brightness > 0) {
            if (canWriteSettings(c)) {
                try {
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (255 * g.brightness / 100).coerceIn(1, 255))
                    notes.add("Kecerahan dikunci ${g.brightness}%")
                } catch (_: Throwable) { notes.add("Kecerahan gagal diubah") }
            } else notes.add("Kecerahan dilewati: izin ubah setelan sistem belum diberikan")
        }
        if (g.pauseSync) {
            try { ContentResolver.setMasterSyncAutomatically(false); notes.add("Sinkronisasi dijeda") } catch (_: Throwable) {}
        }
        if (g.hz > 60 && canWriteSettings(c)) {
            try {
                Settings.System.putFloat(cr, "min_refresh_rate", g.hz.toFloat())
                Settings.System.putFloat(cr, "peak_refresh_rate", g.hz.toFloat())
                notes.add("Refresh rate diminta ${g.hz} Hz (tergantung HP)")
            } catch (_: Throwable) {}
        }
        return notes
    }

    /** Kembalikan semua pengaturan ke keadaan sebelum game. @return true bila ada sesi yang dikembalikan. */
    fun restore(c: Context): Boolean {
        val sp = sess(c)
        if (sessionActive(c).isEmpty()) return false
        val cr = c.contentResolver
        val dnd = sp.getInt("dnd", -1)
        if (dnd > 0) setDndFilter(c, dnd)
        try {
            if (canWriteSettings(c)) {
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, sp.getInt("bm", 1))
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, sp.getInt("bv", 128))
                Settings.System.putFloat(cr, "min_refresh_rate", sp.getFloat("minhz", 0f))
                Settings.System.putFloat(cr, "peak_refresh_rate", sp.getFloat("peakhz", 0f))
            }
        } catch (_: Throwable) {}
        try { ContentResolver.setMasterSyncAutomatically(sp.getInt("sync", 1) == 1) } catch (_: Throwable) {}
        sp.edit().clear().commit()
        return true
    }

    /** Akhiri sesi tanpa mengembalikan pengaturan (profil dengan "Balik Normal" dimatikan). */
    fun forgetSession(c: Context) { sess(c).edit().clear().commit() }

    fun sessionStart(c: Context): Long = sess(c).getLong("t0", 0L)
}
