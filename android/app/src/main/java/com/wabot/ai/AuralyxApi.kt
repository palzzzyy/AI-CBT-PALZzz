package com.wabot.ai

import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Xml
import android.widget.ImageView
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Sumber data AURALYX (semua gratis, tanpa kunci API):
 *  - Audius  : lagu penuh dari musisi independen (api.audius.co)
 *  - Deezer  : katalog besar, tetapi hanya cuplikan 30 detik (api.deezer.com)
 *  - LRCLIB  : lirik biasa + lirik berwaktu (lrclib.net)
 *  - iTunes  : pencarian podcast, episode dibaca dari RSS feed-nya
 */
object AuralyxApi {
    const val APP = "AURALYX"
    private const val UA = "AURALYX/1.0 (Android)"
    private const val AUDIUS = "https://api.audius.co/v1"
    private const val DEEZER = "https://api.deezer.com"

    private val pool = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** Buka koneksi dan ikuti redirect secara manual (termasuk http -> https, yang tidak diikuti otomatis). */
    fun open(url0: String, timeoutMs: Int = 12000): HttpURLConnection {
        var url = url0
        for (i in 0 until 6) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept", "*/*")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrBlank()) throw IOException("Redirect tanpa tujuan")
                url = URL(URL(url), loc).toString()
                continue
            }
            if (code !in 200..299) { c.disconnect(); throw IOException("HTTP $code") }
            return c
        }
        throw IOException("Terlalu banyak redirect")
    }

    private fun get(url: String): String {
        val c = open(url)
        try { return c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    private fun json(url: String) = JSONObject(get(url))

    /** Jalankan beberapa pekerjaan sekaligus; yang gagal dianggap kosong. */
    private fun parTracks(jobs: List<() -> List<Track>>): List<List<Track>> {
        val fs = jobs.map { j -> pool.submit(Callable<List<Track>> { try { j() } catch (_: Throwable) { emptyList() } }) }
        return fs.map { try { it.get(25, TimeUnit.SECONDS) } catch (_: Throwable) { emptyList() } }
    }

    private fun interleave(a: List<Track>, b: List<Track>): List<Track> {
        val out = ArrayList<Track>()
        var i = 0
        while (i < a.size || i < b.size) {
            if (i < a.size) out.add(a[i])
            if (i < b.size) out.add(b[i])
            i++
        }
        return out.distinctBy { it.id }
    }

    // ------------------------------------------------------------------ Deezer

    private fun dzTrack(o: JSONObject): Track? {
        val prev = o.str("preview")
        if (prev.isBlank()) return null
        val ar = o.optJSONObject("artist")
        val al = o.optJSONObject("album")
        return Track(
            id = "dz:" + o.optLong("id"),
            title = o.str("title"),
            artist = ar?.str("name") ?: "",
            album = al?.str("title") ?: "",
            art = al?.str("cover_medium") ?: "",
            url = prev,
            durationMs = 30_000L,
            source = "deezer",
            artistId = if (ar != null) ar.optLong("id").toString() else ""
        )
    }

    private fun dzList(url: String): List<Track> {
        val d = json(url).optJSONArray("data") ?: return emptyList()
        val out = ArrayList<Track>()
        for (i in 0 until d.length()) dzTrack(d.getJSONObject(i))?.let { out.add(it) }
        return out
    }

    fun deezerSearch(q: String, limit: Int = 20) = dzList("$DEEZER/search?q=${enc(q)}&limit=$limit")
    fun deezerChart(limit: Int = 20) = dzList("$DEEZER/chart/0/tracks?limit=$limit")

    // ------------------------------------------------------------------ Audius

    private fun auTrack(o: JSONObject): Track? {
        val id = o.str("id")
        if (id.isBlank()) return null
        if (o.has("is_streamable") && !o.optBoolean("is_streamable", true)) return null
        val art = o.optJSONObject("artwork")
        var img = art?.str("480x480") ?: ""
        if (img.isBlank()) img = art?.str("150x150") ?: ""
        return Track(
            id = "au:$id",
            title = o.str("title"),
            artist = o.optJSONObject("user")?.str("name") ?: "",
            art = img,
            url = "$AUDIUS/tracks/$id/stream?app_name=$APP",
            durationMs = o.optLong("duration") * 1000L,
            source = "audius"
        )
    }

    private fun auList(url: String): List<Track> {
        val d = json(url).optJSONArray("data") ?: return emptyList()
        val out = ArrayList<Track>()
        for (i in 0 until d.length()) auTrack(d.getJSONObject(i))?.let { out.add(it) }
        return out
    }

    fun audiusSearch(q: String, limit: Int = 20) = auList("$AUDIUS/tracks/search?query=${enc(q)}&limit=$limit&app_name=$APP")
    fun audiusTrending(limit: Int = 15) = auList("$AUDIUS/tracks/trending?limit=$limit&app_name=$APP")

    // ------------------------------------------------------------------ pencarian & rekomendasi

    fun search(q: String): List<Track> {
        val r = parTracks(listOf({ audiusSearch(q) }, { deezerSearch(q) }))
        return interleave(r[0], r[1])
    }

    fun charts(): List<Track> {
        val r = parTracks(listOf({ audiusTrending(12) }, { deezerChart(15) }))
        return interleave(r[0], r[1])
    }

    class Mood(val name: String, val emoji: String, val queries: List<String>)

    val MOODS = listOf(
        Mood("Semangat", "⚡", listOf("workout energy", "upbeat motivation", "gym hits", "semangat pagi")),
        Mood("Santai", "🌿", listOf("chill acoustic", "relax lofi", "easy listening", "santai sore")),
        Mood("Bahagia", "😊", listOf("happy pop", "feel good hits", "good vibes", "lagu ceria")),
        Mood("Sedih", "🌧", listOf("sad songs", "heartbreak ballad", "lagu sedih", "galau")),
        Mood("Romantis", "💕", listOf("love songs", "romantic ballad", "lagu cinta", "slow rnb")),
        Mood("Fokus", "🎯", listOf("lofi study", "focus instrumental", "deep focus", "piano study")),
        Mood("Tidur", "🌙", listOf("sleep ambient", "calm piano", "relaxing sleep music", "nature sounds")),
        Mood("Pesta", "🎉", listOf("party hits", "club edm", "dance remix", "dangdut koplo"))
    )

    /** Mood yang cocok dengan jam sekarang. */
    fun moodNow(): Mood {
        val name = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..10 -> "Semangat"
            in 11..15 -> "Fokus"
            in 16..18 -> "Santai"
            in 19..22 -> "Romantis"
            else -> "Tidur"
        }
        return MOODS.first { it.name == name }
    }

    fun mood(m: Mood): List<Track> {
        val qs = m.queries.shuffled().take(2)
        val r = parTracks(listOf(
            { audiusSearch(qs[0], 12) }, { deezerSearch(qs[0], 12) },
            { audiusSearch(qs[1], 12) }, { deezerSearch(qs[1], 12) }
        ))
        return interleave(interleave(r[0], r[1]), interleave(r[2], r[3])).shuffled()
    }

    private fun artistId(name: String): Long? {
        val d = json("$DEEZER/search/artist?q=${enc(name)}&limit=1").optJSONArray("data") ?: return null
        val o = d.optJSONObject(0) ?: return null
        val id = o.optLong("id")
        return if (id > 0) id else null
    }

    private fun forArtist(name: String): List<Track> {
        val id = artistId(name) ?: return emptyList()
        val out = ArrayList<Track>()
        out.addAll(dzList("$DEEZER/artist/$id/top?limit=3"))
        val rel = json("$DEEZER/artist/$id/related?limit=3").optJSONArray("data")
        if (rel != null) {
            for (i in 0 until rel.length()) {
                val rid = rel.getJSONObject(i).optLong("id")
                if (rid > 0) out.addAll(dzList("$DEEZER/artist/$rid/top?limit=3"))
            }
        }
        return out
    }

    /** Rekomendasi dari artis yang paling sering muncul di favorit / riwayat putar. */
    fun recommend(seeds: List<Track>): List<Track> {
        val exclude = seeds.map { it.id }.toSet()
        val names = seeds.map { it.artist }.filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
            .take(3).map { it.key }
        if (names.isEmpty()) return charts()
        val r = parTracks(names.map { n -> { forArtist(n) } })
        val all = r.flatten().filter { it.id !in exclude }.distinctBy { it.id }.shuffled()
        return if (all.isEmpty()) charts() else all
    }

    /** Alamat audio yang segar: tautan cuplikan Deezer kedaluwarsa, tautan Audius perlu diikuti sampai file aslinya. */
    fun resolveUrl(t: Track): String = when (t.source) {
        "deezer" -> try {
            json("$DEEZER/track/${t.id.removePrefix("dz:")}").str("preview").ifBlank { t.url }
        } catch (_: Throwable) { t.url }
        "audius" -> try {
            val c = open(t.url)
            val u = c.url.toString()
            c.disconnect()
            u
        } catch (_: Throwable) { t.url }
        else -> t.url
    }

    // ------------------------------------------------------------------ lirik (LRCLIB)

    private fun cleanTitle(s: String): String =
        s.replace(Regex("\\s*[\\(\\[].*?[\\)\\]]"), "").replace(Regex("\\s+-\\s+.*$"), "").trim()

    private fun parseLrc(s: String): List<Pair<Long, String>> {
        if (s.isBlank()) return emptyList()
        val re = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?\\]\\s*(.*)")
        val out = ArrayList<Pair<Long, String>>()
        for (line in s.lines()) {
            val m = re.find(line) ?: continue
            val mm = m.groupValues[1].toLongOrNull() ?: continue
            val ss = m.groupValues[2].toLongOrNull() ?: continue
            val fr = m.groupValues[3]
            val ms = if (fr.isEmpty()) 0L else (fr.padEnd(3, '0').take(3).toLongOrNull() ?: 0L)
            out.add(Pair(mm * 60_000L + ss * 1000L + ms, m.groupValues[4].trim()))
        }
        return out.sortedBy { it.first }
    }

    private fun lrc(o: JSONObject) = Lyrics(o.str("plainLyrics"), parseLrc(o.str("syncedLyrics")), o.str("trackName"), o.str("artistName"))

    fun lyricsSearch(q: String): List<Lyrics> {
        val a = JSONArray(get("https://lrclib.net/api/search?q=${enc(q)}"))
        val out = ArrayList<Lyrics>()
        for (i in 0 until minOf(a.length(), 15)) {
            val l = lrc(a.getJSONObject(i))
            if (l.hasText()) out.add(l)
        }
        return out
    }

    fun lyricsFor(t: Track): Lyrics? {
        val title = cleanTitle(t.title)
        try {
            var url = "https://lrclib.net/api/get?artist_name=${enc(t.artist)}&track_name=${enc(title)}"
            if (!t.isPreview && t.durationMs > 0) url += "&duration=${t.durationMs / 1000}"
            val l = lrc(json(url))
            if (l.hasText()) return l
        } catch (_: Throwable) { /* 404 = tidak ada; lanjut cari */ }
        return lyricsSearch("${t.artist} $title").firstOrNull()
    }

    // ------------------------------------------------------------------ podcast

    class Show(val name: String, val author: String, val art: String, val feed: String)

    fun podcastSearch(q: String): List<Show> {
        val d = json("https://itunes.apple.com/search?media=podcast&entity=podcast&limit=25&term=${enc(q)}")
            .optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Show>()
        for (i in 0 until d.length()) {
            val o = d.getJSONObject(i)
            val feed = o.str("feedUrl")
            if (feed.isNotBlank()) out.add(Show(o.str("collectionName"), o.str("artistName"), o.str("artworkUrl600"), feed))
        }
        return out
    }

    private fun parseDur(s: String): Long {
        val p = s.trim().split(":").mapNotNull { it.toLongOrNull() }
        return when (p.size) {
            1 -> p[0]
            2 -> p[0] * 60 + p[1]
            3 -> p[0] * 3600 + p[1] * 60 + p[2]
            else -> 0L
        }
    }

    fun episodes(show: Show, max: Int = 40): List<Track> {
        val c = open(show.feed, 20000)
        try {
            val p = Xml.newPullParser()
            p.setInput(c.inputStream, null)
            val out = ArrayList<Track>()
            var inItem = false
            var title = ""; var url = ""; var guid = ""; var dur = 0L
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT && out.size < max) {
                if (ev == XmlPullParser.START_TAG) {
                    val n = p.name
                    if (n == "item") { inItem = true; title = ""; url = ""; guid = ""; dur = 0L }
                    else if (inItem) {
                        when (n) {
                            "title" -> title = p.nextText().trim()
                            "guid" -> guid = p.nextText().trim()
                            "enclosure" -> url = p.getAttributeValue(null, "url") ?: ""
                            "itunes:duration", "duration" -> dur = parseDur(p.nextText())
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG && p.name == "item") {
                    inItem = false
                    if (url.isNotBlank()) {
                        val key = show.feed + guid.ifBlank { url }
                        out.add(Track("pod:" + key.hashCode(), title.ifBlank { "Episode" }, show.name, show.name, show.art, url, dur * 1000L, "podcast"))
                    }
                }
                ev = p.next()
            }
            return out
        } finally { c.disconnect() }
    }
}

/** Pemuat gambar sampul sederhana dengan cache memori (tanpa library tambahan). */
object AuralyxImages {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3) { r -> Thread(r).apply { isDaemon = true } }

    fun cached(url: String): Bitmap? = cache.get(url)

    fun fetchBlocking(url: String): Bitmap? {
        cache.get(url)?.let { return it }
        return try {
            val c = AuralyxApi.open(url, 10000)
            val bytes = try { c.inputStream.readBytes() } finally { c.disconnect() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 600) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (bmp != null) cache.put(url, bmp)
            bmp
        } catch (_: Throwable) { null }
    }

    fun load(iv: ImageView, url: String) {
        iv.tag = url
        val hit = cache.get(url)
        if (hit != null) { iv.setImageBitmap(hit); return }
        iv.setImageDrawable(null)
        pool.execute {
            val b = fetchBlocking(url)
            if (b != null) iv.post { if (iv.tag == url) iv.setImageBitmap(b) }
        }
    }
}

/** Musik yang tersimpan di perangkat (MediaStore). */
object LocalMusic {
    fun permission(): String =
        if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO
        else android.Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasPermission(c: Context): Boolean =
        c.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED

    fun load(c: Context): List<Track> {
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val proj = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION
        )
        val sel = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 20000"
        val out = ArrayList<Track>()
        c.contentResolver.query(uri, proj, sel, null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC")?.use { cur ->
            val iId = cur.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val iT = cur.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val iA = cur.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val iAl = cur.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val iD = cur.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            while (cur.moveToNext()) {
                val id = cur.getLong(iId)
                val artist = (cur.getString(iA) ?: "").let { if (it == "<unknown>") "" else it }
                out.add(Track(
                    "loc:$id", cur.getString(iT) ?: "Tanpa judul", artist, cur.getString(iAl) ?: "", "",
                    ContentUris.withAppendedId(uri, id).toString(), cur.getLong(iD), "local"
                ))
            }
        }
        return out
    }
}
