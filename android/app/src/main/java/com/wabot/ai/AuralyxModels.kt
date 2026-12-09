package com.wabot.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Baca string dari JSON dengan aman: nilai null JSON menjadi "" (bukan teks "null"). */
fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k, "")

/** Satu lagu / episode. [source]: deezer (cuplikan 30 dtk), audius (penuh), local (perangkat), podcast. */
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val art: String = "",
    val url: String = "",
    val durationMs: Long = 0L,
    val source: String = "local",
    val artistId: String = ""
) {
    val isPreview: Boolean get() = source == "deezer"
    val isPodcast: Boolean get() = source == "podcast"

    fun tag(): String = when (source) {
        "deezer" -> "Deezer · cuplikan 30 dtk"
        "audius" -> "Audius · lagu penuh"
        "local" -> "Di perangkat"
        else -> "Podcast"
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("artist", artist).put("album", album)
        .put("art", art).put("url", url).put("dur", durationMs).put("src", source).put("aid", artistId)

    companion object {
        fun fromJson(o: JSONObject) = Track(
            o.str("id"), o.str("title"), o.str("artist"), o.str("album"), o.str("art"),
            o.str("url"), o.optLong("dur", 0L), o.str("src").ifBlank { "local" }, o.str("aid")
        )
    }
}

/** Lirik dari LRCLIB: [plain] teks biasa, [synced] daftar (milidetik, baris) bila tersedia. */
class Lyrics(
    val plain: String,
    val synced: List<Pair<Long, String>>,
    val title: String = "",
    val artist: String = ""
) {
    fun hasText() = plain.isNotBlank() || synced.isNotEmpty()
    fun text(): String = if (plain.isNotBlank()) plain else synced.joinToString("\n") { it.second }
}

/** Penyimpanan lokal AURALYX: favorit, playlist, riwayat putar, posisi terakhir podcast. */
object AuralyxStore {
    class Playlist(val id: String, var name: String, val tracks: MutableList<Track>)

    private fun p(c: Context) = c.getSharedPreferences("auralyx", Context.MODE_PRIVATE)

    private fun readTracks(c: Context, key: String): MutableList<Track> {
        val raw = p(c).getString(key, null) ?: return ArrayList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Track>()
            for (i in 0 until a.length()) out.add(Track.fromJson(a.getJSONObject(i)))
            out
        } catch (_: Exception) { ArrayList() }
    }

    private fun writeTracks(c: Context, key: String, list: List<Track>) {
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        p(c).edit().putString(key, a.toString()).apply()
    }

    // ---- favorit
    fun favorites(c: Context): MutableList<Track> = readTracks(c, "fav")

    fun favoriteIds(c: Context): MutableSet<String> = favorites(c).map { it.id }.toMutableSet()

    /** @return true bila sekarang menjadi favorit, false bila dihapus dari favorit. */
    fun toggleFav(c: Context, t: Track): Boolean {
        val l = favorites(c)
        val i = l.indexOfFirst { it.id == t.id }
        return if (i >= 0) {
            l.removeAt(i); writeTracks(c, "fav", l); false
        } else {
            l.add(0, t); writeTracks(c, "fav", l); true
        }
    }

    // ---- riwayat
    fun recents(c: Context): MutableList<Track> = readTracks(c, "rec")

    fun addRecent(c: Context, t: Track) {
        val l = recents(c)
        l.removeAll { it.id == t.id }
        l.add(0, t)
        while (l.size > 60) l.removeAt(l.size - 1)
        writeTracks(c, "rec", l)
    }

    // ---- playlist
    fun playlists(c: Context): MutableList<Playlist> {
        val raw = p(c).getString("pls", null) ?: return ArrayList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Playlist>()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val ts = ArrayList<Track>()
                val ta = o.optJSONArray("tracks")
                if (ta != null) for (k in 0 until ta.length()) ts.add(Track.fromJson(ta.getJSONObject(k)))
                out.add(Playlist(o.str("id"), o.str("name"), ts))
            }
            out
        } catch (_: Exception) { ArrayList() }
    }

    private fun savePlaylists(c: Context, l: List<Playlist>) {
        val a = JSONArray()
        l.forEach { pl ->
            val ta = JSONArray()
            pl.tracks.forEach { ta.put(it.toJson()) }
            a.put(JSONObject().put("id", pl.id).put("name", pl.name).put("tracks", ta))
        }
        p(c).edit().putString("pls", a.toString()).apply()
    }

    fun createPlaylist(c: Context, name: String): Playlist {
        val l = playlists(c)
        val pl = Playlist("pl" + System.currentTimeMillis(), name.trim(), ArrayList())
        l.add(pl)
        savePlaylists(c, l)
        return pl
    }

    fun renamePlaylist(c: Context, id: String, name: String) {
        val l = playlists(c)
        l.firstOrNull { it.id == id }?.name = name.trim()
        savePlaylists(c, l)
    }

    fun deletePlaylist(c: Context, id: String) {
        val l = playlists(c)
        l.removeAll { it.id == id }
        savePlaylists(c, l)
    }

    /** @return false bila lagu sudah ada di playlist itu. */
    fun addToPlaylist(c: Context, plId: String, t: Track): Boolean {
        val l = playlists(c)
        val pl = l.firstOrNull { it.id == plId } ?: return false
        if (pl.tracks.any { it.id == t.id }) return false
        pl.tracks.add(t)
        savePlaylists(c, l)
        return true
    }

    fun removeFromPlaylist(c: Context, plId: String, trackId: String) {
        val l = playlists(c)
        l.firstOrNull { it.id == plId }?.tracks?.removeAll { it.id == trackId }
        savePlaylists(c, l)
    }

    fun moveInPlaylist(c: Context, plId: String, trackId: String, delta: Int) {
        val l = playlists(c)
        val pl = l.firstOrNull { it.id == plId } ?: return
        val i = pl.tracks.indexOfFirst { it.id == trackId }
        val j = i + delta
        if (i < 0 || j < 0 || j >= pl.tracks.size) return
        val t = pl.tracks.removeAt(i)
        pl.tracks.add(j, t)
        savePlaylists(c, l)
    }

    // ---- posisi terakhir podcast
    fun getPos(c: Context, id: String): Int = p(c).getInt("pos:$id", 0)
    fun setPos(c: Context, id: String, ms: Int) { p(c).edit().putInt("pos:$id", ms).apply() }
}
