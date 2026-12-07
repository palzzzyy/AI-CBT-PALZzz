package com.wabot.ai

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Sistem KEY tanpa server.
 * - KEY Admin: dicek lewat hash SHA-256.
 * - KEY User: berisi username + tanggal kadaluarsa, ditandatangani HMAC dengan SECRET di bawah.
 *   Aplikasi memeriksa tanda tangan dan tanggal kadaluarsa langsung di HP.
 * SECRET harus sama di semua APK yang kamu bagikan. Jangan bagikan isi file ini / repo.
 */
object Auth {
    private const val SECRET = "DaX8GFWJXUBoRYFGsfrR5_8r4aTWby95O4gRcNbgJT8"
    private const val ADMIN_HASH = "fdb706503164119af7a45f39e36ad85e060ed6959f5112b434ad1890fa441903"
    const val ADMIN_NAME = "PALZzz"
    private const val PREFIX = "AICBT"

    class Session(val role: String, val username: String, val expiresAt: Long) {
        val isAdmin: Boolean get() = role == "ADMIN"
    }
    class Result(val session: Session?, val error: String?)
    class Entry(val user: String, val exp: Long, val key: String, val created: Long)

    var lastError: String = ""

    private fun prefs(c: Context) = c.getSharedPreferences("wabot_auth", Context.MODE_PRIVATE)

    private fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private val B64 = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    private fun b64(b: ByteArray): String = Base64.encodeToString(b, B64)

    private fun sign(payloadB64: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return b64(mac.doFinal(payloadB64.toByteArray(Charsets.UTF_8)).copyOf(12))
    }

    /** expiresAt = 0 berarti permanen. */
    fun createKey(username: String, expiresAt: Long): String {
        val payload = JSONObject().put("u", username).put("e", expiresAt).put("i", System.currentTimeMillis()).toString()
        val p = b64(payload.toByteArray(Charsets.UTF_8))
        return "$PREFIX.$p.${sign(p)}"
    }

    fun check(c: Context, rawKey: String): Result {
        val key = rawKey.trim()
        if (key.isEmpty()) return Result(null, "Masukkan KEY terlebih dahulu")

        // cegah akal-akalan memundurkan jam HP
        val now = System.currentTimeMillis()
        val last = prefs(c).getLong("last", 0L)
        if (last > 0 && now < last - 5 * 60 * 1000) {
            return Result(null, "Waktu perangkat tidak valid. Perbaiki jam HP kamu.")
        }

        if (sha256Hex(key) == ADMIN_HASH) {
            touch(c, now)
            return Result(Session("ADMIN", ADMIN_NAME, 0L), null)
        }

        val parts = key.split(".")
        if (parts.size != 3 || parts[0] != PREFIX) return Result(null, "KEY tidak valid")
        if (!MessageDigest.isEqual(sign(parts[1]).toByteArray(), parts[2].toByteArray())) {
            return Result(null, "KEY tidak valid")
        }
        val obj = try {
            JSONObject(String(Base64.decode(parts[1], B64), Charsets.UTF_8))
        } catch (_: Exception) { return Result(null, "KEY tidak valid") }
        val user = obj.optString("u", "")
        val exp = obj.optLong("e", -1L)
        if (user.isEmpty() || exp < 0) return Result(null, "KEY tidak valid")
        if (exp != 0L && now > exp) return Result(null, "KEY sudah kadaluarsa (INVALID)")

        touch(c, now)
        return Result(Session("USER", user, exp), null)
    }

    private fun touch(c: Context, now: Long) {
        val last = prefs(c).getLong("last", 0L)
        if (now > last) prefs(c).edit().putLong("last", now).apply()
    }

    fun login(c: Context, key: String): Result {
        val r = check(c, key)
        if (r.session != null) prefs(c).edit().putString("key", key.trim()).apply()
        return r
    }

    /** Sesi yang tersimpan, dicek ulang setiap kali dipanggil. null jika belum login / KEY sudah tidak valid. */
    fun current(c: Context): Session? {
        val k = prefs(c).getString("key", "") ?: ""
        if (k.isEmpty()) { lastError = ""; return null }
        val r = check(c, k)
        if (r.session == null) { lastError = r.error ?: ""; logout(c) }
        return r.session
    }

    fun logout(c: Context) { prefs(c).edit().remove("key").apply() }

    // ---- riwayat KEY yang dibuat admin (disimpan di HP admin)
    fun addHistory(c: Context, user: String, exp: Long, key: String) {
        val arr = JSONArray(prefs(c).getString("hist", "[]"))
        arr.put(JSONObject().put("u", user).put("e", exp).put("k", key).put("c", System.currentTimeMillis()))
        prefs(c).edit().putString("hist", arr.toString()).apply()
    }

    fun history(c: Context): List<Entry> {
        val arr = JSONArray(prefs(c).getString("hist", "[]"))
        val out = ArrayList<Entry>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(Entry(o.optString("u"), o.optLong("e"), o.optString("k"), o.optLong("c")))
        }
        out.reverse()
        return out
    }

    fun removeHistory(c: Context, key: String) {
        val arr = JSONArray(prefs(c).getString("hist", "[]"))
        val n = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("k") != key) n.put(o)
        }
        prefs(c).edit().putString("hist", n.toString()).apply()
    }
}
