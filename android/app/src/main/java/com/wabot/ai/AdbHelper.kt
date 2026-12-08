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
import java.util.Date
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
        return Manager(key, cert).also { mgr = it }
    }

    /** Pairing satu kali. port + kode diambil dari layar "Pasangkan perangkat dengan kode pairing". */
    fun pair(c: Context, port: Int, code: String): Boolean = try {
        manager(c).pair("127.0.0.1", port, code)
    } catch (e: Throwable) {
        lastError = e.message ?: e.toString(); false
    }

    /** Hubungkan ke adbd lewat Debugging nirkabel (port ditemukan otomatis). */
    fun connect(c: Context): Boolean = try {
        val ok = manager(c).autoConnect(c.applicationContext, 12_000L)
        connected = ok
        if (!ok) lastError = "Debugging nirkabel tidak ditemukan. Pastikan WiFi tersambung dan Debugging nirkabel menyala."
        ok
    } catch (e: Throwable) {
        connected = false
        lastError = e.message ?: e.toString(); false
    }

    fun exec(c: Context, cmd: String): String {
        val s = manager(c).openStream("shell:$cmd")
        try {
            return s.openInputStream().bufferedReader().readText()
        } finally {
            (s as? java.io.Closeable)?.close()
        }
    }

    fun test(c: Context): Boolean = try {
        val ok = exec(c, "echo ok").contains("ok")
        connected = ok
        ok
    } catch (_: Throwable) {
        connected = false; false
    }

    // ------------------------------------------------------------ tangkap layar tanpa transmisi

    private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }

    /** Baca seluruh keluaran satu layanan adbd (biner-aman). Dibatasi waktu supaya tidak menggantung. */
    private fun readService(c: Context, service: String, timeoutSec: Long): ByteArray {
        val task = pool.submit(Callable {
            val s = manager(c).openStream(service)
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

    /**
     * Foto seluruh layar lewat `screencap` milik adbd. TIDAK memakai MediaProjection, jadi tidak ada
     * ikon/penanda transmisi layar dan perekam layar aplikasi lain tidak ikut terhenti.
     * Melempar exception bila ADB belum terhubung atau hasilnya bukan gambar yang valid.
     */
    fun screenshot(c: Context): Bitmap {
        try {
            // "exec:" = aliran mentah tanpa pty; jika adbd tidak mengenalnya hasilnya kosong, lalu pakai "shell:".
            var bytes = try { readService(c, "exec:screencap -p", 15) } catch (_: java.io.IOException) { ByteArray(0) }
            if (!isPng(bytes)) bytes = fixCrlf(readService(c, "shell:screencap -p", 15))
            if (!isPng(bytes)) throw java.io.IOException("Hasil screencap bukan gambar PNG (${bytes.size} byte)")
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw java.io.IOException("Gambar screencap tidak bisa dibaca")
        } catch (t: Throwable) {
            connected = false
            lastError = t.message ?: t.toString()
            throw t
        }
    }
}
