package com.wabot.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Profil satu game: apa yang diterapkan saat game dibuka, dan dikembalikan saat ditutup. */
class GameProfile(
    val pkg: String,
    val name: String,
    var mode: Int = 1,            // 0 = hemat, 1 = seimbang, 2 = performa
    var hz: Int = 60,             // refresh rate yang diminta (60/90/120), berlaku bila HP mendukung
    var dnd: Boolean = true,      // Mode Fokus (Jangan Ganggu)
    var brightness: Int = 70,     // kunci kecerahan %, 0 = jangan ubah
    var ping: Boolean = false,    // tampilkan ping di HUD
    var pauseSync: Boolean = false,
    var cleanRam: Boolean = true,
    var restore: Boolean = true,  // kembalikan pengaturan setelah game ditutup
    var lastPlayMin: Int = 0
) {
    fun modeLabel(): String = when (mode) { 0 -> "HEMAT"; 2 -> "PERFORMA"; else -> "SEIMBANG" }

    fun toJson(): JSONObject = JSONObject()
        .put("pkg", pkg).put("name", name).put("mode", mode).put("hz", hz).put("dnd", dnd)
        .put("br", brightness).put("ping", ping).put("sync", pauseSync).put("ram", cleanRam)
        .put("restore", restore).put("last", lastPlayMin)

    companion object {
        fun fromJson(o: JSONObject) = GameProfile(
            o.getString("pkg"), o.optString("name", o.getString("pkg")),
            o.optInt("mode", 1), o.optInt("hz", 60), o.optBoolean("dnd", true), o.optInt("br", 70),
            o.optBoolean("ping", false), o.optBoolean("sync", false), o.optBoolean("ram", true),
            o.optBoolean("restore", true), o.optInt("last", 0)
        )
    }
}

class BoostHistory(val ts: Long, val source: String, val freedMb: Long, val cacheMb: Float)

/** Penyimpanan Game Booster: daftar game + profil, riwayat, dan saklar pengaturan. */
object BoosterStore {
    private fun p(c: Context) = c.getSharedPreferences("booster", Context.MODE_PRIVATE)

    // ---- saklar & angka
    fun flag(c: Context, k: String, def: Boolean): Boolean = p(c).getBoolean(k, def)
    fun putFlag(c: Context, k: String, v: Boolean) { p(c).edit().putBoolean(k, v).apply() }
    fun num(c: Context, k: String, def: Int): Int = p(c).getInt(k, def)
    fun putNum(c: Context, k: String, v: Int) { p(c).edit().putInt(k, v).apply() }

    // ---- game
    @Synchronized
    fun games(c: Context): MutableList<GameProfile> {
        val raw = p(c).getString("games", null) ?: return ArrayList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<GameProfile>()
            for (i in 0 until a.length()) out.add(GameProfile.fromJson(a.getJSONObject(i)))
            out
        } catch (_: Exception) { ArrayList() }
    }

    @Synchronized
    private fun saveGames(c: Context, l: List<GameProfile>) {
        val a = JSONArray()
        l.forEach { a.put(it.toJson()) }
        p(c).edit().putString("games", a.toString()).apply()
    }

    fun find(c: Context, pkg: String): GameProfile? = games(c).firstOrNull { it.pkg == pkg }

    @Synchronized
    fun upsert(c: Context, g: GameProfile) {
        val l = games(c)
        val i = l.indexOfFirst { it.pkg == g.pkg }
        if (i >= 0) l[i] = g else l.add(g)
        saveGames(c, l)
    }

    @Synchronized
    fun remove(c: Context, pkg: String) {
        val l = games(c)
        l.removeAll { it.pkg == pkg }
        saveGames(c, l)
    }

    // ---- catatan waktu bermain (Pencapaian Game)
    class Play(val ts: Long, val pkg: String, val name: String, val min: Int)

    fun plays(c: Context): List<Play> {
        val raw = p(c).getString("plays", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Play(o.optLong("t"), o.optString("p"), o.optString("n"), o.optInt("m"))
            }
        } catch (_: Exception) { emptyList() }
    }

    @Synchronized
    fun addPlay(c: Context, pkg: String, name: String, min: Int) {
        if (min <= 0) return
        val a = JSONArray()
        a.put(JSONObject().put("t", System.currentTimeMillis()).put("p", pkg).put("n", name).put("m", min))
        for (x in plays(c).take(299)) a.put(JSONObject().put("t", x.ts).put("p", x.pkg).put("n", x.name).put("m", x.min))
        p(c).edit().putString("plays", a.toString()).apply()
    }

    fun str(c: Context, k: String): String = p(c).getString(k, "") ?: ""
    fun putStr(c: Context, k: String, v: String) { p(c).edit().putString(k, v).apply() }

    // ---- riwayat
    fun history(c: Context): List<BoostHistory> {
        val raw = p(c).getString("hist", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                BoostHistory(o.optLong("t"), o.optString("s"), o.optLong("f"), o.optDouble("c", 0.0).toFloat())
            }
        } catch (_: Exception) { emptyList() }
    }

    @Synchronized
    fun addHistory(c: Context, source: String, freedMb: Long, cacheMb: Float) {
        val a = JSONArray()
        a.put(JSONObject().put("t", System.currentTimeMillis()).put("s", source).put("f", freedMb).put("c", cacheMb.toDouble()))
        val old = history(c)
        for (h in old.take(29)) a.put(JSONObject().put("t", h.ts).put("s", h.source).put("f", h.freedMb).put("c", h.cacheMb.toDouble()))
        p(c).edit().putString("hist", a.toString()).apply()
    }
}
