package com.wabot.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Date
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Pengelola koneksi ADB nirkabel ke HP ini sendiri (pairing satu kali, lalu connect). */
object AdbHelper {
    private class Manager(private val key: PrivateKey, private val cert: Certificate) : AbsAdbConnectionManager() {
        init { setApi(Build.VERSION.SDK_INT) }
        override fun getPrivateKey(): PrivateKey = key
        override fun getCertificate(): Certificate = cert
        override fun getDeviceName(): String = "AI-PALZzz"
    }

    @Volatile private var mgr: AbsAdbConnectionManager? = null
    @Volatile var connected: Boolean = false
    @Volatile var lastError: String = ""

    @Synchronized
    private fun manager(c: Context): AbsAdbConnectionManager {
        mgr?.let { return it }
        val (key, cert) = keys(c)
        return Manager(key, cert).also { mgr = it }
    }

    /** Kunci RSA + sertifikat aplikasi (dipakai juga untuk ADB ke HP kedua / Cloud Phone). */
    @Synchronized
    fun keys(c: Context): Pair<PrivateKey, Certificate> {
        val keyFile = File(c.filesDir, "adb_key.pk8")
        val certFile = File(c.filesDir, "adb_cert.der")
        val key: PrivateKey
        val cert: Certificate
        if (keyFile.exists() && certFile.exists()) {
            key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certFile.readBytes()))
        } else {
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val name = X500Name("CN=AI PALZzz")
            val now = System.currentTimeMillis()
            val builder = JcaX509v3CertificateBuilder(
                name, BigInteger.valueOf(now), Date(now - 86_400_000L), Date(now + 3_650L * 86_400_000L), name, kp.public
            )
            val signer = JcaContentSignerBuilder("SHA512withRSA").build(kp.private)
            key = kp.private
            cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
            keyFile.writeBytes(key.encoded)
            certFile.writeBytes(cert.encoded)
        }
        return Pair(key, cert)
    }

    @Volatile var needsPairing: Boolean = false

    /** True bila HP ini pernah berhasil dipasangkan (kunci disimpan di aplikasi). */
    fun isPaired(c: Context): Boolean = Store.get(c, "adb_paired") == "1"

    /** Pairing satu kali. port + kode diambil dari layar "Pasangkan perangkat dengan kode pairing". */
    fun pair(c: Context, port: Int, code: String): Boolean = try {
        val ok = manager(c).pair("127.0.0.1", port, code)
        if (ok) { Store.put(c, "adb_paired" to "1"); needsPairing = false } else lastError = "Port atau kode pairing salah"
        ok
    } catch (e: Throwable) {
        lastError = e.message ?: e.toString(); false
    }

    /** Sambung dengan batas waktu (port yang bukan ADB bisa membuat connect menggantung). */
    private fun connectTimed(m: AbsAdbConnectionManager, port: Int, timeoutSec: Long): Boolean {
        val task = pool.submit(Callable { m.connect("127.0.0.1", port) })
        try {
            return task.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            task.cancel(true)
            throw java.io.IOException("Waktu habis menyambung ke port $port")
        } catch (e: java.util.concurrent.ExecutionException) {
            throw (e.cause ?: e)
        }
    }

    /** Port TCP di loopback yang sedang listen pada rentang [from]..[to]. */
    private fun openLoopbackPorts(from: Int, to: Int): List<Int> {
        val found = ConcurrentLinkedQueue<Int>()
        val ex = Executors.newFixedThreadPool(96) { r -> Thread(r).apply { isDaemon = true } }
        for (p in from..to) ex.execute {
            try { Socket().use { it.connect(InetSocketAddress("127.0.0.1", p), 150); found.add(p) } } catch (_: Throwable) {}
        }
        ex.shutdown()
        ex.awaitTermination(25, TimeUnit.SECONDS)
        return found.sorted()
    }

    /** Port ADB-TLS menjawab paket CNXN dengan paket STLS; port lain tidak. */
    private fun isAdbTls(port: Int): Boolean = try {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), 400)
            s.soTimeout = 1500
            val data = "host::\u0000".toByteArray()
            val cmd = 0x4e584e43 // "CNXN"
            val hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            hdr.putInt(cmd).putInt(0x01000001).putInt(256 * 1024).putInt(data.size).putInt(0).putInt(cmd.inv())
            val out = s.getOutputStream()
            out.write(hdr.array()); out.write(data); out.flush()
            val resp = ByteArray(24)
            var n = 0
            val ins = s.getInputStream()
            while (n < 24) { val r = ins.read(resp, n, 24 - n); if (r < 0) break; n += r }
            n >= 4 && resp[0] == 'S'.code.toByte() && resp[1] == 'T'.code.toByte() && resp[2] == 'L'.code.toByte() && resp[3] == 'S'.code.toByte()
        }
    } catch (_: Throwable) { false }

    /** Cari port Debugging nirkabel dengan memindai loopback (cadangan bila mDNS tidak berfungsi). */
    private fun scanAdbPorts(): List<Int> {
        var firstOpen: List<Int> = emptyList()
        for ((i, r) in listOf(30000..50000, 50001..65535, 1024..29999).withIndex()) {
            val open = openLoopbackPorts(r.first, r.last)
            if (i == 0) firstOpen = open
            val probes = open.map { port -> port to pool.submit(Callable { isAdbTls(port) }) }
            val tls = probes.filter { (_, f) -> try { f.get(6, TimeUnit.SECONDS) } catch (_: Throwable) { false } }.map { it.first }
            if (tls.isNotEmpty()) return tls
        }
        // pemeriksaan STLS tidak mengenali apa pun: coba beberapa port terbuka langsung
        return firstOpen.take(4)
    }

    /**
     * Hubungkan ke adbd lewat Debugging nirkabel. Tidak bergantung pada satu cara saja:
     * 1) port terakhir yang berhasil, 2) mDNS (NsdManager + MulticastLock), 3) pindai port loopback.
     * Semua lewat 127.0.0.1 sehingga tidak terpengaruh pengalihan jaringan aplikasi (NetBinder).
     */
    @Synchronized
    fun connect(c: Context): Boolean {
        if (test(c)) return true
        needsPairing = false
        // koneksi lama yang mati bisa dianggap "masih tersambung" oleh library: buat pengelola baru
        try { (mgr as? java.io.Closeable)?.close() } catch (_: Throwable) {}
        mgr = null
        val m = manager(c)
        var err = ""
        fun attempt(port: Int): Boolean = try {
            val ok = connectTimed(m, port, 8)
            if (ok) {
                connected = true
                lastError = ""
                Store.put(c, "adb_port" to port.toString(), "adb_paired" to "1")
            }
            ok
        } catch (t: Throwable) {
            if (t.javaClass.simpleName.contains("PairingRequired", true)) needsPairing = true
            err = t.message ?: t.toString()
            false
        }

        val last = Store.get(c, "adb_port").toIntOrNull()
        if (last != null && attempt(last)) return true
        val viaMdns = AdbDiscovery.findOnce(c, AdbDiscovery.CONNECT, 3500)
        if (viaMdns != null && viaMdns != last && attempt(viaMdns)) return true
        if (!needsPairing) {
            for (p in scanAdbPorts()) if (p != last && p != viaMdns && attempt(p)) return true
        }
        connected = false
        lastError = when {
            needsPairing -> "HP belum dipasangkan atau izinnya dicabut. Lakukan Pairing ADB lagi."
            err.isNotBlank() -> err
            else -> "Debugging nirkabel tidak ditemukan. Pastikan WiFi tersambung dan Debugging nirkabel menyala."
        }
        return false
    }

    /** Cepat bila sudah tersambung; kalau tidak, coba sambung ulang. */
    fun ensure(c: Context): Boolean = connected || connect(c)

    /** Jalankan perintah shell lewat ADB (dengan batas waktu supaya tidak menggantung bila koneksi mati). */
    fun exec(c: Context, cmd: String): String = String(readService(c, "shell:$cmd", 8))

    fun test(c: Context): Boolean = try {
        val ok = String(readService(c, "shell:echo ok", 4)).contains("ok")
        connected = ok
        ok
    } catch (_: Throwable) {
        connected = false; false
    }

    // ------------------------------------------------------------ tangkap layar tanpa transmisi

    private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }

    /** Baca seluruh keluaran satu layanan adbd (biner-aman). Dibatasi waktu supaya tidak menggantung. */
    private fun readService(c: Context, service: String, timeoutSec: Long): ByteArray {
        // manager() diambil di thread pemanggil: connect() memegang kunci AdbHelper, jadi thread lain akan menunggu terus
        val m = manager(c)
        val task = pool.submit(Callable {
            val s = m.openStream(service)
            try {
                s.openInputStream().readBytes()
            } finally {
                (s as? java.io.Closeable)?.close()
            }
        })
        try {
            return task.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            task.cancel(true)
            throw java.io.IOException("Waktu habis saat mengambil layar lewat ADB")
        } catch (e: java.util.concurrent.ExecutionException) {
            throw (e.cause ?: e)
        }
    }

    private fun isPng(b: ByteArray) =
        b.size > 8 && b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte()

    /** Adbd lama memakai pty di "shell:" sehingga \n berubah jadi \r\n dan merusak PNG; kembalikan seperti semula. */
    private fun fixCrlf(b: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            if (b[i] == 0x0D.toByte() && i + 1 < b.size && b[i + 1] == 0x0A.toByte()) { out.write(0x0A); i += 2 }
            else { out.write(b[i].toInt()); i++ }
        }
        return out.toByteArray()
    }

    /** Cuplikan awal data untuk pesan galat (biasanya berisi teks galat dari screencap bila bukan PNG). */
    private fun preview(b: ByteArray): String {
        val sb = StringBuilder()
        for (x in b.take(60)) { val ch = x.toInt() and 0xFF; sb.append(if (ch in 32..126) ch.toChar() else '.') }
        return sb.toString()
    }

    private fun pngToBitmap(b: ByteArray): Bitmap {
        if (!isPng(b)) throw java.io.IOException("bukan PNG (${b.size} byte: ${preview(b)})")
        return BitmapFactory.decodeByteArray(b, 0, b.size) ?: throw java.io.IOException("PNG tidak bisa dibaca")
    }

    /** `screencap` tanpa -p: header (w, h, format[, dataspace]) lalu piksel RGBA_8888 mentah. */
    private fun rawToBitmap(b: ByteArray): Bitmap {
        if (b.size < 16) throw java.io.IOException("data mentah terlalu kecil (${b.size} byte: ${preview(b)})")
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val w = bb.getInt(0); val h = bb.getInt(4); val f = bb.getInt(8)
        if (f != 1 || w <= 0 || h <= 0 || w > 10000 || h > 10000) throw java.io.IOException("format mentah $f ($w x $h) tidak didukung")
        val need = w * h * 4
        val header = b.size - need
        if (header != 12 && header != 16) throw java.io.IOException("ukuran data mentah tidak cocok (${b.size} byte)")
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(b, header, need))
        return bmp
    }

    /** screencap ditulis ke folder milik aplikasi, lalu dibaca langsung: tidak ada data besar lewat aliran ADB. */
    private fun shotViaFile(c: Context): Bitmap {
        val dir = c.getExternalFilesDir(null) ?: throw java.io.IOException("folder penyimpanan tidak tersedia")
        val f = java.io.File(dir, "shot.png")
        f.delete()
        val out = String(readService(c, "shell:screencap -p '${f.absolutePath}' 2>&1; echo rc=\$?", 12))
        if (!f.exists() || f.length() < 100) throw java.io.IOException("file tidak terbuat: ${out.trim().take(120)}")
        val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: throw java.io.IOException("file PNG tidak bisa dibaca")
        f.delete()
        return bmp
    }

    /**
     * Foto seluruh layar lewat `screencap` milik adbd. TIDAK memakai MediaProjection, jadi tidak ada
     * ikon/penanda transmisi layar dan perekam layar aplikasi lain tidak ikut terhenti.
     * Mencoba beberapa cara berurutan; bila semuanya gagal, pesan galat berisi alasan tiap cara.
     */
    fun screenshot(c: Context): Bitmap {
        val errs = ArrayList<String>()
        fun attempt(name: String, f: () -> Bitmap): Bitmap? = try {
            f()
        } catch (t: Throwable) {
            errs.add("$name: ${t.message ?: t.javaClass.simpleName}")
            null
        }

        val bmp = attempt("exec") { pngToBitmap(readService(c, "exec:screencap -p", 12)) }
            ?: attempt("file") { shotViaFile(c) }
            ?: attempt("shell") { pngToBitmap(fixCrlf(readService(c, "shell:screencap -p", 15))) }
            ?: attempt("raw") { rawToBitmap(readService(c, "exec:screencap", 12)) }
        if (bmp != null) { connected = true; return bmp }

        lastError = errs.joinToString(" | ")
        test(c) // koneksi benar-benar putus atau hanya screencap yang gagal? flag connected disesuaikan
        throw java.io.IOException(lastError)
    }
}
