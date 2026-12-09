package com.wabot.ai

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * AURALYX: pemutar musik. Daftar lagu, playlist, favorit, lirik, podcast, mood, dan rekomendasi.
 * Pemutaran sendiri berjalan di [MusicService] sehingga musik tetap menyala setelah layar ini ditutup.
 */
class AuralyxActivity : Activity() {

    private class MaxScroll(c: Context, private val maxH: Int) : ScrollView(c) {
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
        }
    }

    private class Full(
        val view: FrameLayout, val art: ImageView, val title: TextView, val artist: TextView, val tag: TextView,
        val err: TextView, val seek: SeekBar, val cur: TextView, val tot: TextView, val play: TextView,
        val shuf: TextView, val rep: TextView, val fav: TextView, val lyrBox: ScrollView, val lyr: TextView,
        val sleep: TextView, val speed: TextView, val skipRow: View
    )

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(3) { r -> Thread(r).apply { isDaemon = true } }

    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private val tabViews = ArrayList<TextView>()
    private var tab = 0
    private var gen = 0
    private var favs: MutableSet<String> = HashSet()
    private var sheet: View? = null

    private var lastQuery = ""
    private var lastPod = ""
    private var lastLyr = ""
    private var searchHead: TextView? = null
    private var searchBox: LinearLayout? = null
    private var podBox: LinearLayout? = null
    private var lyrResBox: LinearLayout? = null
    private var localAll: List<Track>? = null

    private lateinit var miniBar: LinearLayout
    private lateinit var miniArt: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniSub: TextView
    private lateinit var miniPlay: TextView

    private var full: Full? = null
    private var seeking = false
    private var lyrShown = false
    private var lyrFor = ""
    private var curLyrics: Lyrics? = null
    private var lyrLine = -1
    private val lyrCache = ConcurrentHashMap<String, Lyrics>()

    private val listener: () -> Unit = { refreshMini(); refreshFull() }
    private val ticker = object : Runnable {
        override fun run() { tickFull(); ui.postDelayed(this, 500) }
    }

    private val TABS = arrayOf("🔍 Cari", "🎧 Untukmu", "🌙 Mood", "🎼 Playlist", "❤️ Favorit", "🎙 Podcast", "🎤 Lirik", "📱 Lokal")

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun toast(s: String) = Themed.toast(this, s)
    private fun opt(label: String, f: () -> Unit): Pair<String, () -> Unit> = Pair(label, f)

    // ------------------------------------------------------------------ siklus hidup

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        if (Auth.current(this) == null) { finish(); return }
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        @Suppress("DEPRECATION")
        if (Theme.cur.light) window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        main.addView(header(), LinearLayout.LayoutParams(Ui.MATCH, dp(52)).apply { leftMargin = dp(12); rightMargin = dp(12); topMargin = dp(8) })
        main.addView(tabBar(), LinearLayout.LayoutParams(Ui.MATCH, dp(46)).apply { topMargin = dp(6) })
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(16)) }
        scroll = ScrollView(this).apply { addView(content) }
        main.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        buildMini()
        main.addView(miniBar, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { leftMargin = dp(12); rightMargin = dp(12); bottomMargin = dp(10); topMargin = dp(4) })
        root.addView(main, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        setContentView(root)

        favs = AuralyxStore.favoriteIds(this)
        showTab(0)
        refreshMini()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 12)
    }

    override fun onStart() {
        super.onStart()
        if (!::root.isInitialized) return
        favs = AuralyxStore.favoriteIds(this)
        Player.listeners.add(listener)
        refreshMini()
        refreshFull()
        if (full != null) { ui.removeCallbacks(ticker); ui.post(ticker) }
    }

    override fun onStop() {
        Player.listeners.remove(listener)
        ui.removeCallbacks(ticker)
        super.onStop()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        io.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            sheet != null -> dismissSheet()
            full != null -> closeFull()
            else -> super.onBackPressed()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 11 && tab == 7) showLocal()
    }

    // ------------------------------------------------------------------ kerangka

    private fun header(): View {
        val h = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(this@AuralyxActivity, Ui.CARD, 22, Ui.BORDER, 1)
            setPadding(dp(4), 0, dp(16), 0)
        }
        h.addView(Ui.text(this, "‹", 30f, Ui.TEXT, true).apply {
            gravity = Gravity.CENTER; isClickable = true; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), Ui.MATCH))
        h.addView(Ui.text(this, "AURALYX", 18f, Ui.TEXT, true).apply { letterSpacing = 0.18f }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        h.addView(Ui.text(this, "♫", 22f, Ui.SECONDARY, true))
        return h
    }

    private fun tabBar(): View {
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(12), 0)
        }
        TABS.forEachIndexed { i, name ->
            val tv = Ui.text(this, name, 13.5f, Ui.TEXT, true).apply {
                gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); isClickable = true
                setOnClickListener { showTab(i) }
            }
            tabViews.add(tv)
            row.addView(tv, LinearLayout.LayoutParams(Ui.WRAP, dp(38)).apply { rightMargin = dp(8) })
        }
        hs.addView(row)
        return hs
    }

    private fun styleTabs() {
        tabViews.forEachIndexed { i, tv ->
            val on = i == tab
            tv.background = Ui.round(this, if (on) Ui.PRIMARY else Ui.CARD, 19, if (on) 0 else Ui.BORDER, 1)
            tv.setTextColor(if (on) Ui.ON else Ui.TEXT)
        }
    }

    private fun showTab(i: Int) {
        tab = i
        styleTabs()
        when (i) {
            0 -> showSearch()
            1 -> showForYou()
            2 -> showMood()
            3 -> showPlaylists()
            4 -> showFavorites()
            5 -> showPodcasts()
            6 -> showLyricsTab()
            else -> showLocal()
        }
    }

    // ------------------------------------------------------------------ pembantu tampilan

    private fun clear() { gen++; content.removeAllViews(); scroll.scrollTo(0, 0) }

    private fun lp(top: Int = 10) = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(top) }

    private fun title(t: String) = content.addView(Ui.text(this, t, 18f, Ui.TEXT, true), lp(4))

    private fun note(t: String, color: Int = Ui.TEXT2): TextView =
        Ui.text(this, t, 12.5f, color).apply { setPadding(0, dp(4), 0, dp(2)) }

    private fun vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun loadingRow(): View = Ui.text(this, "Memuat…", 13f, Ui.TEXT2).apply {
        gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(14))
    }

    private fun backRow(label: String, f: () -> Unit): View =
        Ui.text(this, label, 14f, Ui.SECONDARY, true).apply {
            setPadding(0, dp(8), dp(12), dp(8)); isClickable = true; setOnClickListener { f() }
        }

    private fun fmt(ms: Long): String {
        if (ms <= 0) return "--:--"
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
        else "%d:%02d".format(s / 60, s % 60)
    }

    private fun hideKb(v: View) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
    }

    private fun <T> async(work: () -> T, done: (T?, String?) -> Unit) {
        val g = gen
        io.execute {
            var res: T? = null
            var err: String? = null
            try { res = work() } catch (t: Throwable) { err = t.message ?: t.toString() }
            ui.post { if (g == gen && !isFinishing && !isDestroyed) done(res, err) }
        }
    }

    private fun input(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        setHintTextColor(Ui.HINT)
        setTextColor(Ui.TEXT)
        textSize = 15f
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setSingleLine(true)
        background = Ui.inputBg(this@AuralyxActivity)
        setPadding(dp(14), 0, dp(14), 0)
    }

    private fun searchBar(hint: String, initial: String, onGo: (String) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val et = input(hint).apply { setText(initial) }
        fun go() { val q = et.text.toString().trim(); hideKb(et); onGo(q) }
        et.setOnEditorActionListener { _, _, _ -> go(); true }
        row.addView(et, LinearLayout.LayoutParams(0, dp(48), 1f))
        row.addView(
            Ui.button(this, "Cari", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 14), Ui.ON, heightDp = 48) { go() }
                .apply { layoutParams = LinearLayout.LayoutParams(dp(76), dp(48)).apply { leftMargin = dp(8) } }
        )
        return row
    }

    private fun coverView(url: String, radius: Int = 12): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = Ui.round(this@AuralyxActivity, Ui.BG2, radius, Ui.BORDER, 1)
        val r = Ui.dpf(this@AuralyxActivity, radius.toFloat())
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, r) }
        }
        clipToOutline = true
        tag = url
        if (url.isNotBlank()) AuralyxImages.load(this, url)
    }

    private fun setCover(iv: ImageView, url: String) {
        if (iv.tag == url) return
        if (url.isBlank()) { iv.tag = ""; iv.setImageDrawable(null) } else AuralyxImages.load(iv, url)
    }

    private fun txtBtn(label: String, sp: Float, color: Int = Ui.TEXT, f: () -> Unit): TextView =
        Ui.text(this, label, sp, color, true).apply {
            gravity = Gravity.CENTER; isClickable = true; setOnClickListener { f() }
        }

    private fun chip(label: String, f: () -> Unit): TextView = Ui.text(this, label, 13f, Ui.TEXT, true).apply {
        gravity = Gravity.CENTER
        background = Ui.ripple(this@AuralyxActivity, Ui.round(this@AuralyxActivity, Ui.CARD, 14, Ui.BORDER, 1), 14)
        isClickable = true
        setOnClickListener { f() }
        layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(4); rightMargin = dp(4) }
    }

    // ------------------------------------------------------------------ lembar pilihan & input

    private fun dismissSheet() {
        sheet?.let { try { root.removeView(it) } catch (_: Exception) {} }
        sheet = null
    }

    private fun showSheet(title: String, items: List<Pair<String, () -> Unit>>) {
        dismissSheet()
        val dim = FrameLayout(this).apply { setBackgroundColor(Color.argb(160, 0, 0, 0)); isClickable = true }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(this@AuralyxActivity, Ui.BG, 24, Ui.PRIMARY, 2)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
        }
        card.addView(Ui.text(this, title, 15f, Ui.TEXT, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, 0, 0, dp(4)) })
        val col = vbox()
        items.forEach { (label, act) ->
            col.addView(Ui.button(this, label, Ui.round(this, Ui.CARD, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 46) {
                dismissSheet(); act()
            })
        }
        val sv = MaxScroll(this, (resources.displayMetrics.heightPixels * 0.55f).toInt())
        sv.addView(col)
        card.addView(sv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        card.addView(Ui.button(this, "Batal", Ui.round(this, Ui.BG2, 14), Ui.TEXT2, heightDp = 44) { dismissSheet() })
        dim.addView(card, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM).apply { leftMargin = dp(12); rightMargin = dp(12); bottomMargin = dp(12) })
        dim.setOnClickListener { dismissSheet() }
        sheet = dim
        root.addView(dim, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    private fun showInput(title: String, hint: String, initial: String = "", ok: (String) -> Unit) {
        dismissSheet()
        val dim = FrameLayout(this).apply { setBackgroundColor(Color.argb(160, 0, 0, 0)); isClickable = true }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(this@AuralyxActivity, Ui.BG, 24, Ui.PRIMARY, 2)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
        }
        card.addView(Ui.text(this, title, 15f, Ui.TEXT, true))
        val et = input(hint).apply { setText(initial); setSelection(initial.length) }
        card.addView(et, LinearLayout.LayoutParams(Ui.MATCH, dp(48)).apply { topMargin = dp(10) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Ui.button(this, "Batal", Ui.round(this, Ui.CARD, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 46) { hideKb(et); dismissSheet() }
            .apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { topMargin = dp(12); rightMargin = dp(6) } })
        row.addView(Ui.button(this, "Simpan", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 14), Ui.ON, heightDp = 46) {
            val v = et.text.toString().trim(); hideKb(et); dismissSheet(); ok(v)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { topMargin = dp(12); leftMargin = dp(6) } })
        card.addView(row)
        dim.addView(card, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.CENTER).apply { leftMargin = dp(20); rightMargin = dp(20) })
        dim.setOnClickListener { hideKb(et); dismissSheet() }
        sheet = dim
        root.addView(dim, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        et.requestFocus()
        ui.postDelayed({
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    // ------------------------------------------------------------------ daftar lagu

    private fun toggleFav(t: Track) {
        val on = AuralyxStore.toggleFav(this, t)
        if (on) favs.add(t.id) else favs.remove(t.id)
        toast(if (on) "Ditambahkan ke Favorit ♥" else "Dihapus dari Favorit")
        refreshFull()
    }

    private fun trackRow(t: Track, list: List<Track>, i: Int, extra: List<Pair<String, () -> Unit>>): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.ripple(this@AuralyxActivity, Ui.round(this@AuralyxActivity, Ui.CARD, 16, Ui.BORDER, 1), 16)
            setPadding(dp(10), dp(8), dp(4), dp(8))
            isClickable = true
            setOnClickListener { Player.play(this@AuralyxActivity, list, i) }
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
        }
        row.addView(coverView(t.art), LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(10) })
        val col = vbox()
        col.addView(Ui.text(this, t.title, 14.5f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        val sub = if (t.isPodcast) "${fmt(t.durationMs)} · ${t.artist}"
        else "${t.artist.ifBlank { "Artis tidak diketahui" }} · ${t.tag()}"
        col.addView(Ui.text(this, sub, 11.5f, Ui.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val fav = Ui.text(this, if (t.id in favs) "♥" else "♡", 22f, Ui.SECONDARY, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(6), dp(8), dp(6)); isClickable = true
        }
        fav.setOnClickListener { toggleFav(t); fav.text = if (t.id in favs) "♥" else "♡" }
        row.addView(fav)
        row.addView(txtBtn("⋮", 22f) { trackMenu(t, extra) }.apply { setPadding(dp(10), dp(6), dp(10), dp(6)) })
        return row
    }

    private fun playBar(list: List<Track>): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Ui.button(this, "▶ Putar semua", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 14), Ui.ON, heightDp = 44) {
            Player.shuffle = false; Player.play(this, list, 0)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(6) } })
        row.addView(Ui.button(this, "🔀 Acak", Ui.round(this, Ui.CARD, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 44) {
            Player.shuffle = true; Player.play(this, list, Random.nextInt(list.size))
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(6) } })
        return row
    }

    private fun addTracks(
        box: LinearLayout, list: List<Track>,
        extra: (Track, Int) -> List<Pair<String, () -> Unit>> = { _, _ -> emptyList() }
    ) {
        if (list.size > 1) box.addView(playBar(list), lp(4))
        list.forEachIndexed { i, t -> box.addView(trackRow(t, list, i, extra(t, i))) }
    }

    private fun runList(box: LinearLayout, work: () -> List<Track>, emptyMsg: String = "Tidak ada hasil.") {
        gen++
        box.removeAllViews()
        box.addView(loadingRow())
        async(work) { r, e ->
            box.removeAllViews()
            if (r == null) box.addView(note("Gagal memuat: ${e ?: "periksa koneksi internet"}", Ui.ERR))
            else if (r.isEmpty()) box.addView(note(emptyMsg))
            else addTracks(box, r)
        }
    }

    private fun trackMenu(t: Track, extra: List<Pair<String, () -> Unit>>) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add(opt("Putar berikutnya") { Player.enqueue(this, t, true); toast("Akan diputar berikutnya") })
        items.add(opt("Tambah ke antrean") { Player.enqueue(this, t, false); toast("Ditambahkan ke antrean") })
        items.add(opt("Tambah ke playlist…") { pickPlaylist(t) })
        items.add(opt(if (t.id in favs) "Hapus dari favorit" else "Tambah ke favorit") { toggleFav(t) })
        items.add(opt("Cari lirik") { lyricsOf(t) })
        items.addAll(extra)
        showSheet(t.title, items)
    }

    private fun pickPlaylist(t: Track) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add(opt("＋ Playlist baru…") {
            showInput("Nama playlist", "mis. Santai sore") { n ->
                if (n.isNotBlank()) {
                    val pl = AuralyxStore.createPlaylist(this, n)
                    AuralyxStore.addToPlaylist(this, pl.id, t)
                    toast("Disimpan ke \"${pl.name}\"")
                }
            }
        })
        AuralyxStore.playlists(this).forEach { pl ->
            items.add(opt("${pl.name} (${pl.tracks.size})") {
                toast(if (AuralyxStore.addToPlaylist(this, pl.id, t)) "Ditambahkan ke \"${pl.name}\"" else "Sudah ada di \"${pl.name}\"")
            })
        }
        showSheet("Tambah ke playlist", items)
    }

    // ------------------------------------------------------------------ tab: Cari (Music Search)

    private fun showSearch() {
        clear()
        content.addView(searchBar("Cari lagu, artis, atau album…", lastQuery) { q -> lastQuery = q; fillSearch(q) }, lp(4))
        content.addView(note("Audius = lagu penuh (musisi independen) · Deezer = cuplikan 30 detik. Musik di perangkat ada di tab Lokal."))
        val head = Ui.text(this, "", 16f, Ui.TEXT, true)
        searchHead = head
        content.addView(head, lp(10))
        val box = vbox()
        searchBox = box
        content.addView(box, lp(2))
        fillSearch(lastQuery)
    }

    private fun fillSearch(q: String) {
        val box = searchBox ?: return
        searchHead?.text = if (q.isBlank()) "Populer sekarang" else "Hasil untuk \"$q\""
        runList(box, { if (q.isBlank()) AuralyxApi.charts() else AuralyxApi.search(q) }, "Tidak ada hasil untuk \"$q\".")
    }

    // ------------------------------------------------------------------ tab: Untukmu (Recommendation)

    private fun showForYou() {
        clear()
        title("Untukmu")
        content.addView(note("Dipilih dari artis di Favorit dan lagu yang baru kamu putar. Makin sering kamu memutar dan memfavoritkan, makin cocok hasilnya."))
        val box = vbox()
        content.addView(Ui.button(this, "↻ Segarkan rekomendasi", Ui.round(this, Ui.CARD, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 44) { fillForYou(box) }, lp(8))
        content.addView(box, lp(4))
        fillForYou(box)
        val rec = AuralyxStore.recents(this)
        if (rec.isNotEmpty()) {
            content.addView(Ui.text(this, "Terakhir diputar", 16f, Ui.TEXT, true), lp(18))
            val rb = vbox()
            content.addView(rb, lp(2))
            addTracks(rb, rec.take(20))
        }
    }

    private fun fillForYou(box: LinearLayout) {
        val seeds = AuralyxStore.favorites(this) + AuralyxStore.favorites(this) + AuralyxStore.recents(this).take(15)
        runList(box, { AuralyxApi.recommend(seeds) }, "Belum ada rekomendasi.")
    }

    // ------------------------------------------------------------------ tab: Mood

    private fun showMood() {
        clear()
        title("Musik sesuai mood")
        content.addView(note("Pilih suasana hatimu, AURALYX mencarikan lagunya."))
        val head = Ui.text(this, "", 15f, Ui.TEXT, true)
        val box = vbox()
        fun pick(m: AuralyxApi.Mood) {
            head.text = "${m.emoji} Mood: ${m.name}"
            runList(box, { AuralyxApi.mood(m) }, "Belum menemukan lagu untuk mood ini.")
        }
        content.addView(Ui.button(this, "✨ Sesuai waktu sekarang", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON, heightDp = 48) {
            pick(AuralyxApi.moodNow())
        }, lp(8))
        val moods = AuralyxApi.MOODS
        var i = 0
        while (i < moods.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0..1) {
                val m = moods.getOrNull(i + k)
                val cell: View = if (m == null) View(this)
                else Ui.button(this, "${m.emoji} ${m.name}", Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT, heightDp = 52) { pick(m) }
                cell.layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                    topMargin = dp(8)
                    if (k == 0) rightMargin = dp(6) else leftMargin = dp(6)
                }
                row.addView(cell)
            }
            content.addView(row)
            i += 2
        }
        content.addView(head, lp(16))
        content.addView(box, lp(2))
    }

    // ------------------------------------------------------------------ tab: Playlist (Playlist Manager)

    private fun showPlaylists() {
        clear()
        title("Playlist saya")
        content.addView(Ui.button(this, "＋ Playlist baru", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON, heightDp = 48) {
            showInput("Nama playlist", "mis. Santai sore") { n ->
                if (n.isNotBlank()) { AuralyxStore.createPlaylist(this, n); showPlaylists() }
            }
        }, lp(8))
        val pls = AuralyxStore.playlists(this)
        if (pls.isEmpty()) {
            content.addView(note("Belum ada playlist. Buat satu di atas, lalu tambahkan lagu lewat menu ⋮ pada lagu mana pun."), lp(8))
            return
        }
        pls.forEach { pl ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.ripple(this@AuralyxActivity, Ui.round(this@AuralyxActivity, Ui.CARD, 16, Ui.BORDER, 1), 16)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                isClickable = true
                setOnClickListener { showPlaylist(pl.id) }
            }
            row.addView(Ui.text(this, "🎼 ${pl.name}", 15f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            row.addView(Ui.text(this, "${pl.tracks.size} lagu", 12f, Ui.TEXT2))
            content.addView(row, lp(8))
        }
    }

    private fun showPlaylist(id: String) {
        val pl = AuralyxStore.playlists(this).firstOrNull { it.id == id } ?: run { showPlaylists(); return }
        clear()
        content.addView(backRow("‹ Semua playlist") { showPlaylists() })
        title("🎼 ${pl.name}")
        content.addView(note("${pl.tracks.size} lagu"))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Ui.button(this, "Ganti nama", Ui.round(this, Ui.CARD, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 42) {
            showInput("Ganti nama playlist", "Nama playlist", pl.name) { n ->
                if (n.isNotBlank()) { AuralyxStore.renamePlaylist(this, id, n); showPlaylist(id) }
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) } })
        row.addView(Ui.button(this, "Hapus playlist", Ui.round(this, Ui.tint(Ui.ERR, 0x1A), 14, Ui.ERR, 1), Ui.ERR, heightDp = 42) {
            showSheet("Hapus playlist \"${pl.name}\"?", listOf(opt("Ya, hapus") { AuralyxStore.deletePlaylist(this, id); showPlaylists() }))
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(6) } })
        content.addView(row, lp(6))
        if (pl.tracks.isEmpty()) {
            content.addView(note("Playlist ini masih kosong. Tambahkan lagu lewat menu ⋮ pada lagu."), lp(10))
            return
        }
        val box = vbox()
        content.addView(box, lp(4))
        addTracks(box, pl.tracks.toList()) { t, _ ->
            listOf(
                opt("Naikkan urutan") { AuralyxStore.moveInPlaylist(this, id, t.id, -1); showPlaylist(id) },
                opt("Turunkan urutan") { AuralyxStore.moveInPlaylist(this, id, t.id, 1); showPlaylist(id) },
                opt("Hapus dari playlist") { AuralyxStore.removeFromPlaylist(this, id, t.id); showPlaylist(id) }
            )
        }
    }

    // ------------------------------------------------------------------ tab: Favorit

    private fun showFavorites() {
        clear()
        title("Lagu favorit ♥")
        val list = AuralyxStore.favorites(this)
        if (list.isEmpty()) {
            content.addView(note("Belum ada favorit. Ketuk ♡ pada lagu mana pun untuk menyimpannya di sini."), lp(8))
            return
        }
        content.addView(note("${list.size} lagu"))
        val box = vbox()
        content.addView(box, lp(4))
        addTracks(box, list)
    }

    // ------------------------------------------------------------------ tab: Podcast

    private fun showPodcasts() {
        clear()
        title("Podcast")
        content.addView(searchBar("Cari podcast…", lastPod) { q -> lastPod = q; fillPodcasts(q) }, lp(6))
        val box = vbox()
        podBox = box
        content.addView(box, lp(6))
        fillPodcasts(lastPod)
    }

    private fun fillPodcasts(q: String) {
        val box = podBox ?: return
        gen++
        box.removeAllViews()
        box.addView(loadingRow())
        async({ AuralyxApi.podcastSearch(q.ifBlank { "podcast indonesia" }) }) { r, e ->
            box.removeAllViews()
            if (r == null) box.addView(note("Gagal memuat: ${e ?: "periksa koneksi internet"}", Ui.ERR))
            else if (r.isEmpty()) box.addView(note("Podcast tidak ditemukan."))
            else r.forEach { s -> box.addView(showRow(s)) }
        }
    }

    private fun showRow(s: AuralyxApi.Show): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.ripple(this@AuralyxActivity, Ui.round(this@AuralyxActivity, Ui.CARD, 16, Ui.BORDER, 1), 16)
            setPadding(dp(10), dp(10), dp(12), dp(10))
            isClickable = true
            setOnClickListener { showEpisodes(s) }
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
        }
        row.addView(coverView(s.art), LinearLayout.LayoutParams(dp(56), dp(56)).apply { rightMargin = dp(12) })
        val col = vbox()
        col.addView(Ui.text(this, s.name, 14.5f, Ui.TEXT, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        col.addView(Ui.text(this, s.author, 12f, Ui.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        return row
    }

    private fun showEpisodes(s: AuralyxApi.Show) {
        clear()
        content.addView(backRow("‹ Podcast") { showPodcasts() })
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(coverView(s.art, 16), LinearLayout.LayoutParams(dp(72), dp(72)).apply { rightMargin = dp(14) })
        val col = vbox()
        col.addView(Ui.text(this, s.name, 16f, Ui.TEXT, true).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
        col.addView(Ui.text(this, s.author, 12.5f, Ui.TEXT2))
        head.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        content.addView(head, lp(4))
        content.addView(note("Posisi putar terakhir tiap episode diingat otomatis."))
        val box = vbox()
        content.addView(box, lp(4))
        box.addView(loadingRow())
        async({ AuralyxApi.episodes(s) }) { r, e ->
            box.removeAllViews()
            if (r == null) box.addView(note("Gagal memuat episode: ${e ?: "periksa koneksi internet"}", Ui.ERR))
            else if (r.isEmpty()) box.addView(note("Tidak ada episode yang bisa diputar."))
            else addTracks(box, r)
        }
    }

    // ------------------------------------------------------------------ tab: Lirik (Lyrics Finder)

    private fun showLyricsTab() {
        clear()
        title("Pencari lirik")
        content.addView(note("Ketik judul lagu (boleh dengan nama artis). Lirik berwaktu akan menyorot baris yang sedang dinyanyikan di layar pemutar."))
        content.addView(searchBar("mis. Hotel California Eagles", lastLyr) { q -> lastLyr = q; fillLyrics(q) }, lp(6))
        val cur = Player.current
        if (cur != null) {
            content.addView(Ui.button(this, "🎤 Lirik lagu yang sedang diputar", Ui.round(this, Ui.CARD, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 44) {
                showLyricsFor(cur)
            }, lp(8))
        }
        val box = vbox()
        lyrResBox = box
        content.addView(box, lp(6))
        if (lastLyr.isNotBlank()) fillLyrics(lastLyr)
    }

    private fun fillLyrics(q: String) {
        val box = lyrResBox ?: return
        if (q.isBlank()) { box.removeAllViews(); return }
        gen++
        box.removeAllViews()
        box.addView(loadingRow())
        async({ AuralyxApi.lyricsSearch(q) }) { r, e ->
            box.removeAllViews()
            if (r == null) box.addView(note("Gagal memuat: ${e ?: "periksa koneksi internet"}", Ui.ERR))
            else if (r.isEmpty()) box.addView(note("Lirik tidak ditemukan. Coba judul saja atau ejaan lain."))
            else r.forEach { l ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Ui.ripple(this@AuralyxActivity, Ui.round(this@AuralyxActivity, Ui.CARD, 16, Ui.BORDER, 1), 16)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    isClickable = true
                    setOnClickListener { showLyricsView(l) }
                }
                row.addView(Ui.text(this, l.title.ifBlank { "Tanpa judul" }, 14.5f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                row.addView(Ui.text(this, l.artist + if (l.synced.isNotEmpty()) " · berwaktu" else "", 12f, Ui.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                box.addView(row, lp(8))
            }
        }
    }

    private fun lyricsOf(t: Track) {
        closeFull()
        tab = 6
        styleTabs()
        showLyricsFor(t)
    }

    private fun lyricsCached(t: Track): Lyrics {
        lyrCache[t.id]?.let { return it }
        val l = AuralyxApi.lyricsFor(t) ?: Lyrics("", emptyList())
        lyrCache[t.id] = l
        return l
    }

    private fun showLyricsFor(t: Track) {
        clear()
        content.addView(backRow("‹ Pencari lirik") { showLyricsTab() })
        title(t.title)
        content.addView(note(t.artist))
        val box = vbox()
        content.addView(box, lp(8))
        box.addView(loadingRow())
        async({ lyricsCached(t) }) { r, e ->
            box.removeAllViews()
            if (r == null) box.addView(note("Gagal memuat: ${e ?: "periksa koneksi internet"}", Ui.ERR))
            else if (!r.hasText()) box.addView(note("Lirik tidak ditemukan untuk lagu ini. Coba cari manual dengan ejaan lain."))
            else box.addView(Ui.text(this, r.text(), 15f, Ui.TEXT).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.25f) })
        }
    }

    private fun showLyricsView(l: Lyrics) {
        clear()
        content.addView(backRow("‹ Pencari lirik") { showLyricsTab() })
        title(l.title.ifBlank { "Lirik" })
        content.addView(note(l.artist))
        content.addView(Ui.text(this, l.text(), 15f, Ui.TEXT).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.25f) }, lp(10))
    }

    // ------------------------------------------------------------------ tab: Lokal

    private fun showLocal() {
        clear()
        title("Musik di perangkat")
        if (!LocalMusic.hasPermission(this)) {
            content.addView(note("Izinkan akses ke file musik agar lagu di HP bisa diputar di sini (diputar penuh, tanpa internet)."), lp(6))
            content.addView(Ui.button(this, "Izinkan akses musik", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON, heightDp = 50) {
                requestPermissions(arrayOf(LocalMusic.permission()), 11)
            }, lp(10))
            return
        }
        val et = input("Filter judul / artis…")
        content.addView(et, LinearLayout.LayoutParams(Ui.MATCH, dp(48)).apply { topMargin = dp(6) })
        val box = vbox()
        content.addView(box, lp(6))
        fun render(all: List<Track>, q: String) {
            box.removeAllViews()
            val f = if (q.isBlank()) all else all.filter { it.title.contains(q, true) || it.artist.contains(q, true) }
            if (f.isEmpty()) box.addView(note(if (all.isEmpty()) "Tidak ada file musik ditemukan di perangkat." else "Tidak ada yang cocok."))
            else {
                if (f.size > 150) box.addView(note("Menampilkan 150 dari ${f.size} lagu. Ketik di kolom filter untuk mempersempit."))
                addTracks(box, f.take(150))
            }
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { render(localAll ?: emptyList(), s?.toString() ?: "") }
        })
        val cached = localAll
        if (cached != null) render(cached, "")
        else {
            box.addView(loadingRow())
            async({ LocalMusic.load(this) }) { r, e ->
                if (r == null) { box.removeAllViews(); box.addView(note("Gagal membaca musik: ${e ?: "-"}", Ui.ERR)) }
                else { localAll = r; render(r, et.text.toString()) }
            }
        }
    }

    // ------------------------------------------------------------------ mini player

    private fun buildMini() {
        miniBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(this@AuralyxActivity, Ui.CARD, 20, Ui.PRIMARY, 2)
            setPadding(dp(10), dp(8), dp(4), dp(8))
            visibility = View.GONE
            isClickable = true
            setOnClickListener { openFull() }
            elevation = Ui.dpf(this@AuralyxActivity, 4f)
        }
        miniArt = coverView("", 12)
        miniBar.addView(miniArt, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(10) })
        val col = vbox()
        miniTitle = Ui.text(this, "", 14f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        miniSub = Ui.text(this, "", 11.5f, Ui.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        col.addView(miniTitle); col.addView(miniSub)
        miniBar.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        miniPlay = txtBtn("▶", 22f, Ui.SECONDARY) { Player.toggle(this) }.apply { setPadding(dp(12), dp(4), dp(12), dp(4)) }
        miniBar.addView(miniPlay)
        miniBar.addView(txtBtn("⏭", 22f, Ui.TEXT) { Player.next() }.apply { setPadding(dp(10), dp(4), dp(12), dp(4)) })
    }

    private fun refreshMini() {
        if (!::miniBar.isInitialized) return
        val t = Player.current
        if (t == null) { miniBar.visibility = View.GONE; return }
        miniBar.visibility = View.VISIBLE
        miniTitle.text = t.title
        miniSub.text = Player.error ?: if (Player.preparing) "Memuat…" else t.artist
        miniPlay.text = if (Player.playing) "❚❚" else "▶"
        setCover(miniArt, t.art)
    }

    // ------------------------------------------------------------------ pemutar penuh (Music Player)

    private fun speedLabel(s: Float): String = if (s == s.toInt().toFloat()) "${s.toInt()}x" else "${s}x"

    private fun openFull() {
        if (full != null || Player.current == null) return
        val w = resources.displayMetrics.widthPixels
        val artSize = minOf((w * 0.70f).toInt(), dp(300))
        val v = FrameLayout(this).apply { setBackgroundColor(Ui.BG); isClickable = true }
        val sv = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(10), dp(20), dp(24))
        }

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(txtBtn("⌄", 30f) { closeFull() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        top.addView(Ui.text(this, "SEDANG DIPUTAR", 12f, Ui.TEXT2, true).apply { gravity = Gravity.CENTER; letterSpacing = 0.15f }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        top.addView(txtBtn("⋮", 24f) { Player.current?.let { trackMenu(it, emptyList()) } }, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(top, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val artIv = coverView("", 24)
        col.addView(artIv, LinearLayout.LayoutParams(artSize, artSize).apply { topMargin = dp(14) })

        val title = Ui.text(this, "", 20f, Ui.TEXT, true).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val artist = Ui.text(this, "", 14f, Ui.TEXT2).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val tag = Ui.pill(this, "", Ui.SECONDARY)
        val err = Ui.text(this, "", 12.5f, Ui.ERR).apply { gravity = Gravity.CENTER }
        col.addView(title, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(16) })
        col.addView(artist, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(2) })
        col.addView(tag, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = dp(8) })
        col.addView(err, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })

        val cur = Ui.text(this, "0:00", 12f, Ui.TEXT2)
        val tot = Ui.text(this, "--:--", 12f, Ui.TEXT2)
        val seek = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(Ui.PRIMARY)
            thumbTintList = ColorStateList.valueOf(Ui.SECONDARY)
            progressBackgroundTintList = ColorStateList.valueOf(Ui.BORDER)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) cur.text = fmt(p.toLong()) }
                override fun onStartTrackingTouch(s: SeekBar?) { seeking = true }
                override fun onStopTrackingTouch(s: SeekBar?) { seeking = false; Player.seek(s?.progress ?: 0) }
            })
        }
        col.addView(seek, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(14) })
        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), 0, dp(4), 0) }
        times.addView(cur, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        times.addView(tot)
        col.addView(times, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val ctl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val shuf = txtBtn("🔀", 22f) { Player.toggleShuffle() }
        val rep = txtBtn("🔁", 22f) { Player.cycleRepeat() }
        val play = txtBtn("▶", 28f, Ui.ON) { Player.toggle(this) }.apply { background = Ui.round(this@AuralyxActivity, Ui.PRIMARY, 34) }
        ctl.addView(shuf, LinearLayout.LayoutParams(0, dp(56), 1f))
        ctl.addView(txtBtn("⏮", 26f) { Player.prev() }, LinearLayout.LayoutParams(0, dp(56), 1f))
        ctl.addView(play, LinearLayout.LayoutParams(dp(68), dp(68)))
        ctl.addView(txtBtn("⏭", 26f) { Player.next() }, LinearLayout.LayoutParams(0, dp(56), 1f))
        ctl.addView(rep, LinearLayout.LayoutParams(0, dp(56), 1f))
        col.addView(ctl, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })

        val skip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        skip.addView(chip("⏪ 15 dtk") { Player.seek(maxOf(0, Player.position() - 15_000)) })
        skip.addView(chip("30 dtk ⏩") { Player.seek(Player.position() + 30_000) })
        col.addView(skip, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })

        val fav = chip("♡ Favorit") { Player.current?.let { toggleFav(it) } }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(fav)
        row1.addView(chip("🎤 Lirik") { toggleLyrics() })
        row1.addView(chip("＋ Playlist") { Player.current?.let { pickPlaylist(it) } })
        col.addView(row1, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10) })

        val sleep = chip("⏱ Timer") { sleepSheet() }
        val speed = chip("1x") { speedSheet() }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(chip("☰ Antrean") { queueSheet() })
        row2.addView(sleep)
        row2.addView(speed)
        col.addView(row2, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) })

        val lyr = Ui.text(this, "", 15f, Ui.TEXT).apply { setLineSpacing(0f, 1.3f); setPadding(dp(14), dp(12), dp(14), dp(12)) }
        val lyrBox = MaxScroll(this, dp(240)).apply {
            background = Ui.round(this@AuralyxActivity, Ui.CARD, 16, Ui.BORDER, 1)
            visibility = if (lyrShown) View.VISIBLE else View.GONE
            addView(lyr)
        }
        col.addView(lyrBox, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) })

        sv.addView(col)
        v.addView(sv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        root.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        full = Full(v, artIv, title, artist, tag, err, seek, cur, tot, play, shuf, rep, fav, lyrBox, lyr, sleep, speed, skip)
        lyrFor = ""
        refreshFull()
        ui.removeCallbacks(ticker)
        ui.post(ticker)
    }

    private fun closeFull() {
        ui.removeCallbacks(ticker)
        full?.let { try { root.removeView(it.view) } catch (_: Exception) {} }
        full = null
    }

    private fun refreshFull() {
        val f = full ?: return
        val t = Player.current
        if (t == null) { closeFull(); return }
        f.title.text = t.title
        f.artist.text = t.artist.ifBlank { "—" }
        Ui.setPill(this, f.tag, t.tag(), Ui.SECONDARY)
        val e = Player.error
        f.err.text = e ?: ""
        f.err.visibility = if (e != null) View.VISIBLE else View.GONE
        f.play.text = if (Player.playing) "❚❚" else if (Player.preparing) "…" else "▶"
        f.shuf.setTextColor(if (Player.shuffle) Ui.SECONDARY else Ui.TEXT2)
        f.rep.text = if (Player.repeat == 2) "🔂" else "🔁"
        f.rep.setTextColor(if (Player.repeat != 0) Ui.SECONDARY else Ui.TEXT2)
        f.fav.text = if (t.id in favs) "♥ Favorit" else "♡ Favorit"
        f.speed.text = speedLabel(Player.speed)
        f.skipRow.visibility = if (t.isPodcast) View.VISIBLE else View.GONE
        setCover(f.art, t.art)
        if (lyrFor != t.id) {
            lyrFor = t.id
            curLyrics = null
            lyrLine = -1
            f.lyr.text = ""
            if (lyrShown) loadFullLyrics(t)
        }
    }

    private fun tickFull() {
        val f = full ?: return
        val dur = Player.duration()
        val pos = Player.position()
        if (!seeking) {
            if (dur > 0 && f.seek.max != dur) f.seek.max = dur
            f.seek.progress = pos
            f.cur.text = fmt(pos.toLong())
        }
        f.tot.text = fmt(dur.toLong())
        val left = Player.sleepAtMs - System.currentTimeMillis()
        f.sleep.text = if (Player.sleepAtMs > 0 && left > 0) "⏱ ${left / 60_000 + 1} mnt" else "⏱ Timer"
        updateLyricsHighlight(pos)
    }

    private fun toggleLyrics() {
        val f = full ?: return
        lyrShown = !lyrShown
        f.lyrBox.visibility = if (lyrShown) View.VISIBLE else View.GONE
        if (lyrShown) Player.current?.let { loadFullLyrics(it) }
    }

    private fun loadFullLyrics(t: Track) {
        val f = full ?: return
        curLyrics = null
        lyrLine = -1
        val cached = lyrCache[t.id]
        if (cached != null) { applyLyrics(cached); return }
        f.lyr.text = "Mencari lirik…"
        io.execute {
            val l = try { AuralyxApi.lyricsFor(t) } catch (_: Throwable) { null }
            val res = l ?: Lyrics("", emptyList())
            lyrCache[t.id] = res
            ui.post { if (Player.current?.id == t.id) applyLyrics(res) }
        }
    }

    private fun applyLyrics(l: Lyrics) {
        val f = full ?: return
        curLyrics = l
        if (!l.hasText()) f.lyr.text = "Lirik tidak ditemukan untuk lagu ini.\nCoba cari manual di tab Lirik."
        else if (l.synced.isNotEmpty()) { lyrLine = -2; updateLyricsHighlight(Player.position()) }
        else f.lyr.text = l.plain
    }

    private fun updateLyricsHighlight(pos: Int) {
        val f = full ?: return
        val l = curLyrics ?: return
        if (!lyrShown || l.synced.isEmpty()) return
        var idx = -1
        for (i in l.synced.indices) { if (l.synced[i].first <= pos + 300) idx = i else break }
        if (idx == lyrLine) return
        lyrLine = idx
        val sb = StringBuilder()
        var start = 0
        var end = 0
        l.synced.forEachIndexed { i, p ->
            if (i == idx) start = sb.length
            sb.append(p.second.ifBlank { "♪" })
            if (i == idx) end = sb.length
            sb.append("\n")
        }
        val sp = SpannableString(sb.toString())
        if (idx >= 0) {
            sp.setSpan(ForegroundColorSpan(Ui.SECONDARY), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        f.lyr.text = sp
        if (idx >= 0) f.lyr.post {
            val lay = f.lyr.layout
            if (lay != null) {
                val y = lay.getLineTop(lay.getLineForOffset(start))
                f.lyrBox.smoothScrollTo(0, maxOf(0, y - f.lyrBox.height / 3))
            }
        }
    }

    private fun sleepSheet() {
        val items = ArrayList<Pair<String, () -> Unit>>()
        for (m in intArrayOf(15, 30, 45, 60, 90)) {
            items.add(opt("Berhenti dalam $m menit") {
                if (Player.svc == null) toast("Putar lagu dulu") else { Player.setSleep(m); toast("Musik berhenti otomatis dalam $m menit") }
            })
        }
        items.add(opt("Matikan timer") { Player.setSleep(0); toast("Timer dimatikan") })
        showSheet("Timer tidur", items)
    }

    private fun speedSheet() {
        val items = ArrayList<Pair<String, () -> Unit>>()
        for (s in floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 2f)) {
            items.add(opt("Kecepatan ${speedLabel(s)}") { Player.changeSpeed(s) })
        }
        showSheet("Kecepatan putar", items)
    }

    private fun queueSheet() {
        val q = Player.queue
        if (q.isEmpty()) { toast("Antrean kosong"); return }
        val items = ArrayList<Pair<String, () -> Unit>>()
        q.take(100).forEachIndexed { i, t ->
            items.add(opt((if (i == Player.index) "▶ " else "") + t.title + " — " + t.artist) { Player.jump(this, i) })
        }
        showSheet("Antrean (${q.size} lagu)", items)
    }
}
