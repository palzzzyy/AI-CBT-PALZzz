package com.wabot.ai

import android.content.Context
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
}
