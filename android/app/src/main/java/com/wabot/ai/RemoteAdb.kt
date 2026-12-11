package com.wabot.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Koneksi ADB nirkabel ke HP KEDUA yang dijadikan "Cloud Phone".
 * Memakai kunci yang sama dengan [AdbHelper], tapi pengelola koneksi terpisah dan alamat IP HP kedua.
 */
object RemoteAdb {
    private class Manager(private val key: PrivateKey, private val cert: Certificate) : AbsAdbConnectionManager() {
        init { setApi(Build.VERSION.SDK_INT) }
        override fun getPrivateKey(): PrivateKey = key
        override fun getCertificate(): Certificate = cert
        override fun getDeviceName(): String = "AI-PALZzz-Cloud"
    }

    @Volatile private var mgr: AbsAdbConnectionManager? = null
    @Volatile var connected = false
    @Volatile var lastError = ""
    private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }

    fun host(c: Context) = Store.get(c, "cp_host")
    fun port(c: Context) = Store.get(c, "cp_port").toIntOrNull() ?: 0
    fun configured(c: Context) = host(c).isNotBlank() && port(c) > 0

    @Synchronized
    private fun manager(c: Context, fresh: Boolean = false): AbsAdbConnectionManager {
        if (fresh) { try { (mgr as? java.io.Closeable)?.close() } catch (_: Throwable) {}; mgr = null }
        mgr?.let { return it }
        val (k, cert) = AdbHelper.keys(c)
        return Manager(k, cert).also { mgr = it }
    }

    private fun <T> timed(sec: Long, f: () -> T): T {
        val t = pool.submit(Callable { f() })
        try { return t.get(sec, TimeUnit.SECONDS) }
        catch (e: TimeoutException) { t.cancel(true); throw java.io.IOException("Waktu habis ($sec dtk). Cek IP/port dan Wi-Fi HP kedua.") }
        catch (e: java.util.concurrent.ExecutionException) { throw (e.cause ?: e) }
    }

    /** Pairing satu kali dengan kode dari HP kedua (Debugging nirkabel → Sambungkan dengan kode pairing). */
    fun pair(c: Context, host: String, port: Int, code: String): Boolean = try {
        val ok = timed(15) { manager(c, fresh = true).pair(host, port, code) }
        if (!ok) lastError = "Kode atau port pairing salah"
        ok
    } catch (e: Throwable) { lastError = e.message ?: e.toString(); false }

    /** Sambung ke HP kedua. Alamat disimpan bila berhasil. */
    fun connect(c: Context, host: String = host(c), port: Int = port(c)): Boolean {
        if (host.isBlank() || port <= 0) { lastError = "IP dan port HP kedua belum diisi"; return false }
        return try {
            val m = manager(c, fresh = true)
            val ok = timed(10) { m.connect(host, port) }
            connected = ok
            if (ok) { Store.put(c, "cp_host" to host, "cp_port" to port.toString()); lastError = "" }
            else lastError = "Gagal tersambung"
            ok
        } catch (e: Throwable) {
            connected = false
            lastError = if (e.javaClass.simpleName.contains("PairingRequired", true))
                "HP kedua belum dipasangkan. Lakukan pairing dulu." else (e.message ?: e.toString())
            false
        }
    }

    fun ensure(c: Context): Boolean = (connected && test(c)) || connect(c)

    fun test(c: Context): Boolean = try {
        val ok = exec(c, "echo ok", 5).contains("ok"); connected = ok; ok
    } catch (_: Throwable) { connected = false; false }

    private fun read(c: Context, service: String, sec: Long): ByteArray {
        val m = manager(c)
        return timed(sec) {
            val st = m.openStream(service)
            try { st.openInputStream().readBytes() } finally { (st as? java.io.Closeable)?.close() }
        }
    }

    fun exec(c: Context, cmd: String, sec: Long = 10): String = String(read(c, "exec:$cmd", sec))

    /** Foto layar HP kedua (PNG lewat exec:, cadangan format mentah). */
    fun screenshot(c: Context): Bitmap {
        try {
            val b = read(c, "exec:screencap -p", 15)
            BitmapFactory.decodeByteArray(b, 0, b.size)?.let { connected = true; return it }
        } catch (e: Throwable) { lastError = e.message ?: e.toString() }
        val b = read(c, "exec:screencap", 15)
        if (b.size < 16) throw java.io.IOException("Layar tidak bisa diambil: $lastError")
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val w = bb.getInt(0); val h = bb.getInt(4)
        val need = w * h * 4
        val header = b.size - need
        if (w <= 0 || h <= 0 || (header != 12 && header != 16)) throw java.io.IOException("Format layar tidak dikenali")
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(ByteBuffer.wrap(b, header, need)) }
    }

    /** Pasang APK ke HP kedua dengan mengalirkan isinya ke `cmd package install -S`. */
    fun install(c: Context, size: Long, src: InputStream, progress: (Int) -> Unit): String {
        val m = manager(c)
        val st = m.openStream("exec:cmd package install -S $size")
        try {
            val out = st.openOutputStream()
            val buf = ByteArray(64 * 1024)
            var sent = 0L; var last = -1
            while (true) {
                val n = src.read(buf); if (n < 0) break
                out.write(buf, 0, n); sent += n
                val pct = if (size > 0) (sent * 100 / size).toInt() else 0
                if (pct != last) { last = pct; progress(pct) }
            }
            out.flush()
            return timed(120) { String(st.openInputStream().readBytes()) }.trim()
        } finally { (st as? java.io.Closeable)?.close() }
    }

    /** Paket aplikasi yang dipasang pengguna di HP kedua. */
    fun userApps(c: Context): List<String> =
        exec(c, "pm list packages -3", 12).lines().map { it.removePrefix("package:").trim() }.filter { it.isNotEmpty() }.sorted()

    fun launch(c: Context, pkg: String) = exec(c, "monkey -p $pkg -c android.intent.category.LAUNCHER 1")
    fun stop(c: Context, pkg: String) = exec(c, "am force-stop $pkg")
    fun uninstall(c: Context, pkg: String) = exec(c, "pm uninstall $pkg", 30)
    /** Kecualikan dari pengoptimalan baterai supaya tidak dimatikan saat ditinggal. */
    fun keepAlive(c: Context, pkg: String) = exec(c, "cmd deviceidle whitelist +$pkg")

    fun tap(c: Context, x: Int, y: Int) = exec(c, "input tap $x $y")
    fun swipe(c: Context, x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) = exec(c, "input swipe $x1 $y1 $x2 $y2 ${ms.coerceIn(60, 2000)}")
    fun key(c: Context, code: Int) = exec(c, "input keyevent $code")
    fun text(c: Context, t: String) = exec(c, "input text '" + t.replace("'", "").replace(" ", "%s") + "'")

    /** Layar tetap menyala selama dicas + bangunkan layar. */
    fun stayAwake(c: Context) = exec(c, "settings put global stay_on_while_plugged_in 7; input keyevent 224")

    /** Pindah adbd ke port tetap 5555 (mode TCP klasik) supaya port tidak berubah-ubah. */
    fun lockPort(c: Context): String {
        val r = String(read(c, "tcpip:5555", 10)).trim()
        Store.put(c, "cp_port" to "5555")
        connected = false
        return r
    }

    fun deviceName(c: Context): String = try {
        exec(c, "getprop ro.product.manufacturer; getprop ro.product.model; getprop ro.build.version.release", 6)
            .lines().map { it.trim() }.filter { it.isNotEmpty() }.let { if (it.size >= 3) "${it[0]} ${it[1]} • Android ${it[2]}" else it.joinToString(" ") }
    } catch (_: Throwable) { "" }
}
