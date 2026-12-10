package com.wabot.ai

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Game Space: bola mengambang + panel ala "game space" yang muncul HANYA saat sesi Game Booster aktif.
 *  - Bola: bisa digeser, menempel ke tepi, memudar saat diam. Ketuk = buka panel, tahan = sembunyikan sampai game berikutnya.
 *  - Panel: FPS / CPU / RAM / SUHU, mode SAVER / BALANCE / BOOST, alat cepat, pintasan aplikasi chat, balik normal, buka APP.
 * Dikendalikan oleh [BoosterService] (semua panggilan dari thread utama).
 */
class GameSpace(private val s: BoosterService) {
    companion object {
        /** Aplikasi chat yang boleh dibuka tanpa mengakhiri sesi game. */
        val SIDE_APPS = listOf("com.whatsapp", "org.telegram.messenger", "com.discord")

        private val BG = Color.parseColor("#F0121210")
        private val RAIL = Color.parseColor("#F01A1914")
        private val CARD = Color.parseColor("#FF1D1C17")
        private val CARD2 = Color.parseColor("#FF26241D")
        private val GOLD = Color.parseColor("#FFF5C542")
        private val GOLD2 = Color.parseColor("#FFC9962A")
        private val LINE = Color.parseColor("#FF3A3628")
        private val WHITE = Color.parseColor("#FFF4F2EA")
        private val GRAY = Color.parseColor("#FFA9A493")
        private val GREEN = Color.parseColor("#FF3DFF7A")
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val wm = s.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val audio = s.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var g: GameProfile? = null
    private var startedAt = 0L
    var hiddenFor = ""
    @Volatile var panelOpen = false
        private set
    @Volatile private var recording = false
    private var lastFps: Int? = null
    private var lastPing: Int? = null

    private var ball: FrameLayout? = null
    private var ballLp: WindowManager.LayoutParams? = null
    private var panel: FrameLayout? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var tab = 0                       // 0 Home, 1 Perform, 2 Display, 3 Catatan
    private var body: LinearLayout? = null
    private var sub: TextView? = null
    private val rail = ArrayList<Pair<Int, LinearLayout>>()
    private var fpsG: GsGauge? = null
    private var pingG: GsGauge? = null
    private var battTv: TextView? = null
    private var clockTv: TextView? = null
    private val usage = HashMap<String, TextView>()
    private var musicT: TextView? = null
    private var musicBtn: ImageView? = null

    private fun dp(v: Int) = Ui.dp(s, v)
    private fun dpf(v: Float) = Ui.dpf(s, v)
    private fun toast(m: String) = Themed.toast(s, m)

    private fun screen(): Pair<Int, Int> = if (Build.VERSION.SDK_INT >= 30) {
        val b = wm.currentWindowMetrics.bounds
        Pair(b.width(), b.height())
    } else {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
        Pair(dm.widthPixels, dm.heightPixels)
    }

    // ================================================================== bola mengambang

    fun show(game: GameProfile) {
        if (g?.pkg != game.pkg) startedAt = System.currentTimeMillis()
        g = game
        if (hiddenFor == game.pkg) { removeBall(); return }
        if (ball != null) return
        val size = dp(50)
        val root = FrameLayout(s)
        root.addView(View(s).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; colors = intArrayOf(GOLD, GOLD2, GOLD); gradientType = GradientDrawable.SWEEP_GRADIENT }
        }, FrameLayout.LayoutParams(size, size))
        root.addView(ImageView(s).apply {
            setImageResource(R.drawable.bubble_icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.BLACK) }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }, FrameLayout.LayoutParams(size - dp(6), size - dp(6), Gravity.CENTER))
        root.addView(View(s).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(GREEN); setStroke(dp(2), Color.BLACK) }
        }, FrameLayout.LayoutParams(dp(13), dp(13), Gravity.TOP or Gravity.END))
        root.elevation = dpf(6f)
        val (sw, sh) = screen()
        val right = BoosterStore.flag(s, "ballRight", false)
        val yPct = BoosterStore.num(s, "ballY", 35).coerceIn(0, 100)
        val lp = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (right) sw - size else 0
            y = ((sh - size) * yPct / 100).coerceAtLeast(0)
        }
        attachDrag(root, lp)
        try { wm.addView(root, lp); ball = root; ballLp = lp; scheduleDim() } catch (_: Throwable) {}
    }

    private val dim = Runnable { ball?.animate()?.alpha(0.45f)?.scaleX(0.86f)?.scaleY(0.86f)?.setDuration(250)?.start() }
    private fun scheduleDim() { ui.removeCallbacks(dim); ui.postDelayed(dim, 3000) }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(v: View, lp: WindowManager.LayoutParams) {
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false; var longDone = false
        val longPress = Runnable {
            if (!moved) {
                longDone = true
                hiddenFor = g?.pkg ?: ""
                removeBall()
                toast("Bola Game Space disembunyikan sampai game berikutnya")
            }
        }
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y; moved = false; longDone = false
                    ui.removeCallbacks(dim); view.animate().cancel()
                    view.alpha = 1f; view.scaleX = 1f; view.scaleY = 1f
                    ui.postDelayed(longPress, 650)
                }
                MotionEvent.ACTION_MOVE -> {
                    val mx = e.rawX - dx; val my = e.rawY - dy
                    if (!moved && (abs(mx) > dp(6) || abs(my) > dp(6))) { moved = true; ui.removeCallbacks(longPress) }
                    if (moved) { lp.x = (sx + mx).toInt(); lp.y = (sy + my).toInt(); try { wm.updateViewLayout(view, lp) } catch (_: Throwable) {} }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ui.removeCallbacks(longPress)
                    if (!longDone) {
                        if (moved) snap(view, lp) else if (e.actionMasked == MotionEvent.ACTION_UP) openPanel()
                        scheduleDim()
                    }
                }
            }
            true
        }
    }

    private fun snap(v: View, lp: WindowManager.LayoutParams) {
        val (sw, sh) = screen()
        val size = lp.width
        val right = lp.x + size / 2 > sw / 2
        lp.x = if (right) sw - size else 0
        lp.y = lp.y.coerceIn(0, (sh - size).coerceAtLeast(0))
        try { wm.updateViewLayout(v, lp) } catch (_: Throwable) {}
        BoosterStore.putFlag(s, "ballRight", right)
        BoosterStore.putNum(s, "ballY", if (sh > size) lp.y * 100 / (sh - size) else 0)
    }

    private fun removeBall() {
        ui.removeCallbacks(dim)
        ball?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        ball = null; ballLp = null
    }

    fun hide() { closePanel(); removeBall() }

    fun destroy() { hide(); ui.removeCallbacksAndMessages(null); io.shutdownNow() }

    // ================================================================== panel samping

    private fun openPanel() {
        val game = g ?: return
        if (panel != null) return
        val (sw, sh) = screen()
        val land = sw > sh
        val left = BoosterStore.flag(s, "gsPanelLeft", false)
        val w = if (land) minOf((sw * 0.52f).toInt(), dp(470)) else (sw * 0.95f).toInt()
        val h = if (land) sh - dp(20) else minOf((sh * 0.62f).toInt(), dp(560))

        val root = FrameLayout(s).apply { setBackgroundColor(Color.parseColor("#33000000")); setOnClickListener { closePanel() } }
        val card = LinearLayout(s).apply {
            orientation = LinearLayout.HORIZONTAL
            isClickable = true
            background = GoldFrame(BG, GOLD, dpf(1.6f), dpf(26f), left)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        // ---- rel kiri: game lain + tab
        val r = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setBackgroundColor(RAIL); setPadding(0, dp(12), 0, dp(10)) }
        for (o in BoosterStore.games(s).filter { it.pkg != game.pkg }.take(3)) {
            val ic = BoosterEngine.icon(s, o.pkg) ?: continue
            r.addView(FrameLayout(s).apply {
                background = GradientDrawable().apply { cornerRadius = dpf(10f); setColor(CARD2); setStroke(dp(1), LINE) }
                addView(ImageView(s).apply { setImageDrawable(ic) }, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
                setOnClickListener { launch(o.pkg) }
            }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { bottomMargin = dp(10) })
        }
        r.addView(View(s).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(dp(40), dp(1)).apply { bottomMargin = dp(10) })
        rail.clear()
        for ((i, pair) in listOf("Home" to GsIcon.HOME, "Perform" to GsIcon.ROCKET, "Display" to GsIcon.DISPLAY).withIndex()) {
            val t = LinearLayout(s).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setOnClickListener { showTab(i) }
            }
            t.addView(ImageView(s), LinearLayout.LayoutParams(dp(24), dp(24)))
            t.addView(txt(pair.first, 11.5f, GRAY, false), vlp(4))
            rail.add(pair.second to t)
            r.addView(t, LinearLayout.LayoutParams(Ui.MATCH, dp(62)))
        }
        val railScroll = ScrollView(s).apply { isVerticalScrollBarEnabled = false; addView(r) }
        card.addView(railScroll, LinearLayout.LayoutParams(dp(68), Ui.MATCH))

        // ---- isi kanan
        val main = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(4)) }
        val head = row()
        head.addView(FrameLayout(s).apply {
            background = GradientDrawable().apply { cornerRadius = dpf(10f); setColor(CARD2) }
            addView(ImageView(s).apply { setImageDrawable(BoosterEngine.icon(s, game.pkg) ?: GsIcon(GsIcon.PAD, WHITE)) }, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
            addView(View(s).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(GOLD); setStroke(dp(2), CARD2) } },
                FrameLayout.LayoutParams(dp(11), dp(11), Gravity.BOTTOM or Gravity.END))
        }, LinearLayout.LayoutParams(dp(46), dp(46)))
        val nc = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(6), 0) }
        nc.addView(txt(game.name, 16.5f, WHITE, false).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        sub = txt("", 13.5f, GRAY, false, mono = true)
        nc.addView(sub, vlp(3))
        head.addView(nc, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(sqBtn(GsIcon.SWAP) { BoosterStore.putFlag(s, "gsPanelLeft", !BoosterStore.flag(s, "gsPanelLeft", false)); closePanel(); ui.postDelayed({ openPanel() }, 60) })
        head.addView(sqBtn(GsIcon.DOWN) { closePanel() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(8) })
        main.addView(head)
        val sc = row()
        for ((k, pair) in listOf("Layar utama" to GsIcon.HOME, "Catatan" to GsIcon.NOTEPAD, "Speed up" to GsIcon.ROCKET, "Panel" to GsIcon.GEAR2).withIndex()) {
            val c = LinearLayout(s).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(ImageView(s).apply { setImageDrawable(GsIcon(pair.second, WHITE)) }, LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(txt(pair.first, 11.5f, GRAY, false).apply { maxLines = 1 }, vlp(5))
                setOnClickListener { shortcut(k) }
            }
            sc.addView(c, LinearLayout.LayoutParams(0, dp(58), 1f))
        }
        main.addView(sc, vlp(6))
        main.addView(View(s).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(Ui.MATCH, dp(1)))
        val bodyBox = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(14)) }
        body = bodyBox
        main.addView(ScrollView(s).apply {
            isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(18)); isVerticalScrollBarEnabled = false; addView(bodyBox)
        }, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        card.addView(main, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))

        root.addView(card, FrameLayout.LayoutParams(w, h, (if (left) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL).apply {
            if (left) leftMargin = dp(8) else rightMargin = dp(8)
        })
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        try {
            wm.addView(root, lp)
            panel = root; panelLp = lp; panelOpen = true
            ball?.visibility = View.INVISIBLE
            card.translationX = dpf(if (left) -60f else 60f); card.alpha = 0f
            card.animate().translationX(0f).alpha(1f).setDuration(180).start()
            showTab(if (tab == 3) 0 else tab)
        } catch (_: Throwable) {}
    }

    fun closePanel() {
        if (panel == null) return
        panel?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        panel = null; panelLp = null; panelOpen = false
        body = null; sub = null; fpsG = null; pingG = null; battTv = null; clockTv = null; musicT = null; musicBtn = null
        usage.clear(); rail.clear()
        ball?.visibility = View.VISIBLE
        scheduleDim()
    }

    private fun setFocusable(on: Boolean) {
        val p = panel ?: return
        val lp = panelLp ?: return
        lp.flags = if (on) WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        try { wm.updateViewLayout(p, lp) } catch (_: Throwable) {}
    }

    private fun showTab(i: Int) {
        tab = i
        setFocusable(i == 3)
        rail.forEachIndexed { k, (kind, v) ->
            val on = k == i
            (v.getChildAt(0) as ImageView).setImageDrawable(GsIcon(kind, if (on) WHITE else GRAY))
            (v.getChildAt(1) as TextView).apply { setTextColor(if (on) WHITE else GRAY); typeface = Typeface.create(Typeface.SANS_SERIF, if (on) Typeface.BOLD else Typeface.NORMAL) }
        }
        val b = body ?: return
        b.removeAllViews()
        fpsG = null; pingG = null; battTv = null; clockTv = null; musicT = null; musicBtn = null; usage.clear()
        when (i) {
            0 -> tabHome(b)
            1 -> tabPerform(b)
            2 -> tabDisplay(b)
            else -> tabNotes(b)
        }
        update(lastFps, lastPing)
    }

    /** Dipanggil tiap ±2 detik oleh BoosterService. */
    fun update(fps: Int?, ping: Int?) {
        lastFps = fps; lastPing = ping
        if (panel == null) return
        val b = BoosterEngine.battery(s)
        val min = ((System.currentTimeMillis() - startedAt) / 60_000L).toInt()
        sub?.text = "%02d:%02d  •  %d%%  •  %.0f°".format(Locale.US, min / 60, min % 60, b.pct, b.tempC)
        fpsG?.set(fps)
        pingG?.set(ping)
        battTv?.text = "${b.pct}"
        clockTv?.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        if (usage.isNotEmpty()) {
            val m = BoosterEngine.mem(s)
            usage["CPU"]?.text = cpuPct()?.let { "$it%" } ?: "--"
            usage["GPU"]?.text = "--"
            usage["RAM"]?.text = "${m.usedPct}%"
        }
        musicT?.text = Player.queue.getOrNull(Player.index)?.title ?: "Tidak ada yang diputar"
        musicBtn?.setImageDrawable(GsIcon(if (Player.playing) GsIcon.PAUSE else GsIcon.PLAY, Color.BLACK))
    }

    // ------------------------------------------------------------------ tab

    private fun tabHome(b: LinearLayout) {
        val brand = row()
        brand.addView(txt("PALZzz", 15f, GOLD, true, mono = true).apply { letterSpacing = 0.25f }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        brand.addView(txt("GAME SPACE", 14f, WHITE, false).apply { letterSpacing = 0.12f })
        b.addView(brand, vlp(6))
        val gr = row().apply { gravity = Gravity.CENTER }
        val f = GsGauge(s, "Frame rate", "fps", 120, GOLD)
        val p = GsGauge(s, "Internet ping", "ms", 200, GOLD)
        fpsG = f; pingG = p
        gr.addView(f, LinearLayout.LayoutParams(0, dp(150), 1f))
        val mid = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        mid.addView(txt("Baterai", 13f, GRAY, false))
        val bt = txt("", 14f, WHITE, true, mono = true).apply {
            gravity = Gravity.CENTER; setPadding(dp(12), dp(3), dp(12), dp(3))
            background = GradientDrawable().apply { cornerRadius = dpf(6f); setStroke(dp(2), GOLD) }
        }
        battTv = bt
        mid.addView(bt, vlp(8))
        val ck = txt("", 15f, WHITE, false, mono = true)
        clockTv = ck
        mid.addView(ck, vlp(10))
        gr.addView(mid, LinearLayout.LayoutParams(dp(78), Ui.WRAP))
        gr.addView(p, LinearLayout.LayoutParams(0, dp(150), 1f))
        b.addView(gr, vlp(4))
        b.addView(View(s).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(Ui.MATCH, dp(1)).apply { topMargin = dp(6) })
        val ur = row()
        for (k in listOf("CPU", "GPU", "RAM")) {
            val c = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            c.addView(txt(k, 13.5f, WHITE, false))
            val v = txt("--", 14f, GOLD2, true, mono = true)
            usage[k] = v
            c.addView(v, vlp(3))
            ur.addView(c, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        }
        b.addView(ur, vlp(8))

        // musik
        val mc = goldCard(b)
        val mr = row()
        mr.addView(FrameLayout(s).apply {
            background = GradientDrawable().apply { cornerRadius = dpf(8f); setColor(CARD2) }
            addView(ImageView(s).apply { setImageDrawable(GsIcon(GsIcon.MUSIC, GOLD)) }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        val mcol = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(6), 0) }
        val mt = txt("", 15f, WHITE, false).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        musicT = mt
        mcol.addView(mt)
        mcol.addView(txt("Playlist AURALYX", 12.5f, GRAY, false), vlp(3))
        mr.addView(mcol, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        mr.addView(iconBtn(GsIcon.PREV, WHITE) { Player.prev(); ui.postDelayed({ update(lastFps, lastPing) }, 300) })
        val play = FrameLayout(s).apply {
            background = ChamferDrawable(GOLD2, 0, 0f, dpf(5f), false)
            val iv = ImageView(s); musicBtn = iv
            addView(iv, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { musicToggle() }
        }
        mr.addView(play, LinearLayout.LayoutParams(dp(42), dp(36)).apply { leftMargin = dp(6); rightMargin = dp(6) })
        mr.addView(iconBtn(GsIcon.NEXT, WHITE) { Player.next(); ui.postDelayed({ update(lastFps, lastPing) }, 300) })
        mc.addView(mr)
        mc.addView(txt("Buka playlist / impor musik", 15f, GOLD, false).apply {
            setPadding(0, dp(12), 0, dp(2))
            setOnClickListener { openApp(Intent(s, AuralyxActivity::class.java)) }
        })

        // kecerahan & volume
        val sc = goldCard(b)
        val brPct = brightnessPct()
        val brTv = txt("$brPct%", 15f, GOLD, true, mono = true)
        sc.addView(labelRow(GsIcon.SUN, "Kecerahan", brTv))
        sc.addView(GsSlider(s, brPct, GOLD) { v -> setBrightness(v); brTv.text = "$v%" }, LinearLayout.LayoutParams(Ui.MATCH, dp(40)).apply { topMargin = dp(4) })
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volPct = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        val vTv = txt("$volPct%", 15f, GOLD, true, mono = true)
        sc.addView(labelRow(GsIcon.VOL, "Volume", vTv), vlp(10))
        sc.addView(GsSlider(s, volPct, GOLD) { v ->
            try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max + 50) / 100, 0) } catch (_: Throwable) {}
            vTv.text = "$v%"
        }, LinearLayout.LayoutParams(Ui.MATCH, dp(40)).apply { topMargin = dp(4) })

        // akses cepat
        val qa = goldCard(b)
        qa.addView(txt("Akses cepat", 16f, WHITE, false))
        qa.addView(quickRow(GsIcon.SHOT, "Screenshot", null) { screenshot() }, vlp(10))
        qa.addView(quickRow(GsIcon.VIDEO, "Record", if (recording) "REC" else null) { toggleRecord() }, vlp(10))
        val dndOn = BoosterEngine.hasDnd(s) && BoosterEngine.dndFilter(s) > NotificationManager.INTERRUPTION_FILTER_ALL
        qa.addView(quickRow(GsIcon.DND, "Jangan Ganggu", if (dndOn) "ON" else null) { toggleDnd() }, vlp(10))
        qa.addView(quickRow(GsIcon.BELL_X, "Tanpa banner", if (BoosterStore.flag(s, "gsBannerOff", false)) "ON" else null) { toggleBanner() }, vlp(10))
    }

    private fun tabPerform(b: LinearLayout) {
        val game = g ?: return
        b.addView(txt("Mode performa", 15f, GRAY, false), vlp(6))
        val names = listOf("Hemat", "Seimbang", "Rise")
        val cols = intArrayOf(Color.parseColor("#FF2DD4BF"), GOLD, Color.parseColor("#FFFF4D6D"))
        val r = row()
        names.forEachIndexed { i, n ->
            val on = i == game.mode
            r.addView(txt(n, 15f, if (on) WHITE else GRAY, on).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { cornerRadius = dpf(6f); setColor(if (on) Ui.tint(cols[i], 0x55) else CARD); setStroke(dp(1), if (on) cols[i] else LINE) }
                setOnClickListener { applyMode(i) }
            }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { if (i > 0) leftMargin = dp(8) })
        }
        b.addView(r, vlp(8))
        b.addView(txt(when (game.mode) {
            0 -> "60 Hz dan beban dikurangi agar hemat baterai dan tetap dingin"
            2 -> "Bersihkan RAM dan minta refresh rate tertinggi"
            else -> "Seimbang antara performa dan suhu"
        }, 13f, GRAY, false), vlp(8))
        val m = BoosterEngine.mem(s); val bt = BoosterEngine.battery(s)
        val c = goldCard(b)
        val sr = row()
        for ((l, v) in listOf("RAM" to "%.1f GB".format(Locale.US, (m.totalMb - m.availMb) / 1024f), "SUHU" to "%.1f°C".format(Locale.US, bt.tempC), "CPU" to (cpuPct()?.let { "$it%" } ?: "--"))) {
            val cc = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            cc.addView(txt(l, 12f, GRAY, false))
            cc.addView(txt(v, 16f, WHITE, true, mono = true), vlp(4))
            sr.addView(cc, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        }
        c.addView(sr)
        val q = goldCard(b)
        q.addView(quickRow(GsIcon.ROCKET, "Speed up (bersihkan RAM)", null) { speedUp() })
        q.addView(quickRow(GsIcon.RESTORE, "Balik normal sekarang", null) { closePanel(); BoosterService.restoreNow(s) }, vlp(10))
        q.addView(quickRow(GsIcon.GRID, "Buka Game Space", null) { openApp(Intent(s, GameSpaceActivity::class.java)) }, vlp(10))
    }

    private fun tabDisplay(b: LinearLayout) {
        val c = goldCard(b)
        c.addView(toggle("FPS HUD", "hud", false))
        c.addView(toggle("Crosshair", "cross", false))
        c.addView(toggle("Lampu atmosfer", "gsLed", false))
        c.addView(toggle("Anti salah sentuh", "gsMistouch", false))
        c.addView(row().apply {
            setPadding(0, dp(10), 0, dp(4))
            addView(txt("Kunci kecerahan", 15f, WHITE, false), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            addView(GsSwitchGold(s, brightLocked()) { lockBright(it) }, LinearLayout.LayoutParams(dp(56), dp(28)))
        })
        b.addView(txt("Refresh rate", 15f, GRAY, false), vlp(14))
        val r = row()
        val cur = try { Settings.System.getFloat(s.contentResolver, "peak_refresh_rate", 0f).toInt() } catch (_: Throwable) { 0 }
        listOf(60, 90, 120, 144).forEachIndexed { i, hz ->
            val on = hz == cur
            r.addView(txt("$hz Hz", 14f, if (on) Color.BLACK else WHITE, true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { cornerRadius = dpf(6f); setColor(if (on) GOLD else CARD); setStroke(dp(1), if (on) GOLD else LINE) }
                setOnClickListener { setHz(hz) }
            }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { if (i > 0) leftMargin = dp(6) })
        }
        b.addView(r, vlp(8))
        b.addView(txt("Refresh rate dan kecerahan dikembalikan saat game ditutup. Butuh izin 'Ubah setelan sistem'.", 12.5f, GRAY, false), vlp(8))
    }

    private fun tabNotes(b: LinearLayout) {
        b.addView(txt("Catatan game", 15f, GRAY, false), vlp(6))
        val et = android.widget.EditText(s).apply {
            setText(BoosterStore.str(s, "gsNotes"))
            setTextColor(WHITE); setHintTextColor(GRAY); hint = "Tulis catatan (build, strategi, kode…)"
            textSize = 15f; gravity = Gravity.TOP or Gravity.START; minLines = 6
            background = GradientDrawable().apply { cornerRadius = dpf(10f); setColor(CARD); setStroke(dp(1), LINE) }
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        b.addView(et, vlp(8))
        b.addView(row().apply {
            addView(txt("Simpan", 15f, Color.BLACK, true).apply {
                gravity = Gravity.CENTER
                background = ChamferDrawable(GOLD, 0, 0f, dpf(6f), false)
                setOnClickListener { BoosterStore.putStr(s, "gsNotes", et.text.toString()); toast("Catatan disimpan"); showTab(0) }
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(txt("Tutup", 15f, WHITE, false).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { cornerRadius = dpf(6f); setColor(CARD); setStroke(dp(1), LINE) }
                setOnClickListener { showTab(0) }
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(8) })
        }, vlp(10))
    }

    // ------------------------------------------------------------------ aksi

    private fun shortcut(k: Int) {
        when (k) {
            0 -> { closePanel(); try { s.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {} }
            1 -> showTab(3)
            2 -> speedUp()
            else -> openApp(Intent(s, GameSpaceActivity::class.java))
        }
    }

    private fun speedUp() {
        val game = g ?: return
        toast("Membersihkan RAM…")
        io.execute {
            val freed = BoosterEngine.cleanRam(s, setOf(game.pkg))
            BoosterStore.addHistory(s, "Game Space: ${game.name}", freed, 0f)
            ui.post { toast("Speed up: RAM +$freed MB") }
        }
    }

    private fun applyMode(m: Int) {
        val game = g ?: return
        game.mode = m
        BoosterStore.upsert(s, game)
        showTab(1)
        io.execute {
            val notes = ArrayList<String>()
            if (BoosterEngine.canWriteSettings(s)) {
                val hz = when (m) { 0 -> 60; 2 -> 120; else -> maxOf(game.hz, 60) }
                try {
                    Settings.System.putFloat(s.contentResolver, "min_refresh_rate", hz.toFloat())
                    Settings.System.putFloat(s.contentResolver, "peak_refresh_rate", hz.toFloat())
                    notes.add("$hz Hz")
                } catch (_: Throwable) {}
            }
            if (m == 2) notes.add("RAM +${BoosterEngine.cleanRam(s, setOf(game.pkg))} MB")
            ui.post { toast("Mode ${listOf("Hemat", "Seimbang", "Rise")[m]}" + if (notes.isEmpty()) "" else ": " + notes.joinToString(" • ")) }
        }
    }

    private fun musicToggle() {
        if (Player.queue.isEmpty()) { toast("Putar lagu dulu di AURALYX"); openApp(Intent(s, AuralyxActivity::class.java)); return }
        Player.toggle(s)
        ui.postDelayed({ update(lastFps, lastPing) }, 300)
    }

    private fun toggleDnd() {
        if (!BoosterEngine.hasDnd(s)) { openSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, false, "Izinkan akses Jangan Ganggu dulu"); return }
        val on = BoosterEngine.dndFilter(s) > NotificationManager.INTERRUPTION_FILTER_ALL
        BoosterEngine.setDndFilter(s, if (on) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        toast(if (on) "Notifikasi normal lagi" else "Jangan Ganggu aktif")
        showTab(0)
    }

    /** Sembunyikan banner notifikasi (heads-up) lewat ADB; dikembalikan saat game ditutup. */
    private fun toggleBanner() {
        if (!AdbHelper.connected) { toast("Tanpa banner butuh ADB nirkabel tersambung"); return }
        val off = !BoosterStore.flag(s, "gsBannerOff", false)
        io.execute {
            val ok = try { AdbHelper.exec(s, "settings put global heads_up_notifications_enabled ${if (off) 0 else 1}"); true } catch (_: Throwable) { false }
            if (ok) BoosterStore.putFlag(s, "gsBannerOff", off)
            ui.post { toast(if (!ok) "Gagal mengubah banner" else if (off) "Banner notifikasi disembunyikan" else "Banner notifikasi normal"); if (tab == 0) showTab(0) }
        }
    }

    private fun brightLocked(): Boolean = try {
        Settings.System.getInt(s.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
    } catch (_: Throwable) { false }

    private fun lockBright(lock: Boolean) {
        if (!BoosterEngine.canWriteSettings(s)) { openSettings(Settings.ACTION_MANAGE_WRITE_SETTINGS, true, "Izinkan 'Ubah setelan sistem' dulu"); return }
        try {
            Settings.System.putInt(s.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                if (lock) Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL else Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
        } catch (_: Throwable) {}
    }

    private fun brightnessPct(): Int = try {
        Settings.System.getInt(s.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100 / 255
    } catch (_: Throwable) { 50 }

    private fun setBrightness(pct: Int) {
        if (!BoosterEngine.canWriteSettings(s)) { openSettings(Settings.ACTION_MANAGE_WRITE_SETTINGS, true, "Izinkan 'Ubah setelan sistem' untuk mengatur kecerahan"); return }
        try {
            Settings.System.putInt(s.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(s.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (pct * 255 / 100).coerceIn(1, 255))
        } catch (_: Throwable) {}
    }

    private fun setHz(hz: Int) {
        if (!BoosterEngine.canWriteSettings(s)) { openSettings(Settings.ACTION_MANAGE_WRITE_SETTINGS, true, "Izinkan 'Ubah setelan sistem' dulu"); return }
        try {
            Settings.System.putFloat(s.contentResolver, "min_refresh_rate", hz.toFloat())
            Settings.System.putFloat(s.contentResolver, "peak_refresh_rate", hz.toFloat())
            toast("Refresh rate $hz Hz diminta (tergantung HP)")
        } catch (_: Throwable) {}
        showTab(2)
    }

    private fun screenshot() {
        closePanel()
        ball?.visibility = View.INVISIBLE
        ui.postDelayed({
            val acc = ClickService.instance
            val done = Build.VERSION.SDK_INT >= 28 && acc != null && acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            if (!done) {
                if (AdbHelper.connected) io.execute {
                    val ok = try { AdbHelper.exec(s, "mkdir -p /sdcard/Pictures/Screenshots && screencap -p /sdcard/Pictures/Screenshots/GameSpace_${stamp()}.png"); true } catch (_: Throwable) { false }
                    ui.post { toast(if (ok) "Screenshot disimpan di Pictures/Screenshots" else "Screenshot gagal") }
                } else toast("Screenshot butuh layanan Aksesibilitas 'AI PALZzz Auto Klik' aktif atau ADB tersambung")
            }
            ui.postDelayed({ ball?.visibility = View.VISIBLE }, 1200)
        }, 450)
    }

    private fun toggleRecord() {
        if (!AdbHelper.connected) { toast("Record butuh ADB nirkabel tersambung (Game Space Center → Pengaturan Layar)"); return }
        val start = !recording
        if (start) closePanel()
        io.execute {
            val ok = try {
                if (start) AdbHelper.exec(s, "mkdir -p /sdcard/Movies && nohup screenrecord --time-limit 180 /sdcard/Movies/GameSpace_${stamp()}.mp4 >/dev/null 2>&1 &")
                else AdbHelper.exec(s, "pkill -INT screenrecord")
                true
            } catch (_: Throwable) { false }
            if (ok) recording = start
            ui.post {
                toast(when { !ok -> "Record gagal"; start -> "Merekam layar (maks 3 menit). Buka panel → Record untuk berhenti"; else -> "Rekaman disimpan di folder Movies" })
                if (start) ui.postDelayed({ recording = false }, 181_000L)
                if (!start && tab == 0) showTab(0)
            }
        }
    }

    private fun launch(pkg: String) {
        val i = s.packageManager.getLaunchIntentForPackage(pkg) ?: return
        closePanel()
        BoosterService.play(s, pkg)
        try { s.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
    }

    private fun openApp(i: Intent) {
        closePanel()
        try { s.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } catch (_: Throwable) {}
    }

    private fun openSettings(action: String, withPkg: Boolean, msg: String) {
        toast(msg)
        closePanel()
        try {
            val i = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (withPkg) i.data = Uri.parse("package:" + s.packageName)
            s.startActivity(i)
        } catch (_: Throwable) {}
    }

    private fun cpuPct(): Int? {
        var sum = 0f; var n = 0
        for (i in 0 until Runtime.getRuntime().availableProcessors()) {
            try {
                val cur = File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq").readText().trim().toFloat()
                val max = File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toFloat()
                if (max > 0f) { sum += cur / max; n++ }
            } catch (_: Throwable) {}
        }
        return if (n == 0) null else (sum / n * 100f).roundToInt().coerceIn(0, 100)
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    // ------------------------------------------------------------------ pembuat tampilan

    private fun row() = LinearLayout(s).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun vlp(top: Int) = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(top) }

    private fun txt(t: String, sp: Float, color: Int, bold: Boolean, mono: Boolean = false) = TextView(s).apply {
        text = t; textSize = sp; setTextColor(color); includeFontPadding = false
        typeface = if (mono) Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
        else Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun goldCard(b: LinearLayout): LinearLayout {
        val c = LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dpf(10f); setColor(CARD); setStroke(dp(1), GOLD2) }
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        b.addView(c, vlp(12))
        return c
    }

    private fun sqBtn(kind: Int, click: () -> Unit) = FrameLayout(s).apply {
        background = ChamferDrawable(CARD2, LINE, dpf(1.2f), dpf(6f), false)
        addView(ImageView(s).apply { setImageDrawable(GsIcon(kind, WHITE)) }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
    }

    private fun iconBtn(kind: Int, color: Int, click: () -> Unit) = ImageView(s).apply {
        setImageDrawable(GsIcon(kind, color))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
    }

    private fun labelRow(kind: Int, label: String, value: TextView) = row().apply {
        addView(ImageView(s).apply { setImageDrawable(GsIcon(kind, GOLD)) }, LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(txt(label, 16f, WHITE, false), LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(10) })
        addView(value)
    }

    private fun quickRow(kind: Int, label: String, state: String?, click: () -> Unit) = row().apply {
        val on = state != null
        background = ChamferDrawable(if (on) Ui.tint(GOLD, 0x22) else CARD2, if (on) GOLD else LINE, dpf(if (on) 1.6f else 1f), dpf(8f), false)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        addView(FrameLayout(s).apply {
            background = GradientDrawable().apply { cornerRadius = dpf(8f); setColor(Color.parseColor("#FF2E2B20")) }
            addView(ImageView(s).apply { setImageDrawable(GsIcon(kind, GOLD)) }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(38), dp(38)))
        addView(txt(label, 16f, WHITE, false), LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = dp(14) })
        if (state != null) addView(txt(state, 13.5f, GOLD, true, mono = true), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = dp(10) })
        addView(ImageView(s).apply { setImageDrawable(GsIcon(GsIcon.CHEVRON, GRAY)) }, LinearLayout.LayoutParams(dp(16), dp(16)))
        setOnClickListener { click() }
    }

    private fun toggle(label: String, key: String, def: Boolean) = row().apply {
        setPadding(0, dp(10), 0, dp(4))
        addView(txt(label, 15f, WHITE, false), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        addView(GsSwitchGold(s, BoosterStore.flag(s, key, def)) { v ->
            if (v && !BoosterEngine.canOverlay(s)) { openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true, "Izinkan tampil di atas aplikasi lain dulu"); return@GsSwitchGold }
            BoosterStore.putFlag(s, key, v)
        }, LinearLayout.LayoutParams(dp(56), dp(28)))
    }
}

/** Bingkai panel emas dengan sudut kanan-atas & kiri-bawah terpotong (dicerminkan bila panel di kiri). */
class GoldFrame(private val fill: Int, private val stroke: Int, private val sw: Float, private val cut: Float, private val mirror: Boolean) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val h = sw / 2
        val r = RectF(bounds.left + h, bounds.top + h, bounds.right - h, bounds.bottom - h)
        val k = minOf(cut, r.width() / 4, r.height() / 4)
        val path = Path()
        if (!mirror) {
            path.moveTo(r.left + 14f, r.top); path.lineTo(r.right - k, r.top); path.lineTo(r.right, r.top + k)
            path.lineTo(r.right, r.bottom); path.lineTo(r.left + k, r.bottom); path.lineTo(r.left, r.bottom - k)
            path.lineTo(r.left, r.top + 14f); path.quadTo(r.left, r.top, r.left + 14f, r.top)
        } else {
            path.moveTo(r.left + k, r.top); path.lineTo(r.right - 14f, r.top); path.quadTo(r.right, r.top, r.right, r.top + 14f)
            path.lineTo(r.right, r.bottom - k); path.lineTo(r.right - k, r.bottom); path.lineTo(r.left, r.bottom)
            path.lineTo(r.left, r.top + k)
        }
        path.close()
        p.style = Paint.Style.FILL; p.color = fill; c.drawPath(path, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = stroke; c.drawPath(path, p)
        // aksen emas tebal di sudut potong atas
        p.strokeWidth = sw * 2.6f; p.strokeCap = Paint.Cap.ROUND
        if (!mirror) c.drawLine(r.right - k - k * 1.6f, r.top, r.right - k, r.top, p) else c.drawLine(r.left + k, r.top, r.left + k + k * 1.6f, r.top, p)
        p.strokeCap = Paint.Cap.BUTT
    }
    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Gauge melingkar bergaya speedometer (Frame rate / Internet ping). */
class GsGauge(c: Context, private val title: String, private val unit: String, private val max: Int, private val color: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var value: Int? = null
    fun set(v: Int?) { if (v != value) { value = v; invalidate() } }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val d = minOf(w, h * 0.84f)
        val cx = w / 2; val cy = h * 0.15f + d / 2
        val rad = d * 0.42f
        p.textAlign = Paint.Align.CENTER; p.style = Paint.Style.FILL
        p.color = color; p.textSize = h * 0.1f; p.typeface = Typeface.DEFAULT
        cv.drawText(title, cx, h * 0.09f, p)
        val frac = ((value ?: 0).toFloat() / max).coerceIn(0f, 1f)
        val ticks = 40
        for (i in 0..ticks) {
            val a = Math.toRadians(135.0 + 270.0 * i / ticks)
            val lit = i <= ticks * frac && value != null
            p.strokeWidth = if (i % 5 == 0) 3f else 2f
            p.color = if (lit) color else Color.parseColor("#FF4A4636")
            val r1 = rad * (if (i % 5 == 0) 1.0f else 1.05f); val r2 = rad * 1.16f
            cv.drawLine(cx + (Math.cos(a) * r1).toFloat(), cy + (Math.sin(a) * r1).toFloat(), cx + (Math.cos(a) * r2).toFloat(), cy + (Math.sin(a) * r2).toFloat(), p)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = rad * 0.16f
        p.color = Color.parseColor("#FF2A281F")
        val o = RectF(cx - rad * 0.86f, cy - rad * 0.86f, cx + rad * 0.86f, cy + rad * 0.86f)
        cv.drawArc(o, 135f, 270f, false, p)
        if (value != null) { p.color = color; cv.drawArc(o, 135f, 270f * frac, false, p) }
        p.style = Paint.Style.FILL; p.color = Color.parseColor("#FF15140F")
        cv.drawCircle(cx, cy, rad * 0.7f, p)
        p.color = Color.WHITE; p.textSize = rad * 0.62f; p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
        cv.drawText(value?.toString() ?: "--", cx, cy + rad * 0.2f, p)
        p.textSize = rad * 0.24f; p.typeface = Typeface.DEFAULT; p.color = Color.parseColor("#FFD9D4C2")
        cv.drawText(unit, cx, cy + rad * 0.58f, p)
        p.color = color; p.strokeWidth = 3f
        val by = cy + rad * 1.22f
        cv.drawLine(cx - rad * 0.4f, by, cx - rad * 0.12f, by, p); cv.drawLine(cx + rad * 0.12f, by, cx + rad * 0.4f, by, p)
        cv.drawCircle(cx, by, 3.5f, p)
    }
}

/** Slider emas dengan jempol jajar genjang. */
class GsSlider(c: Context, start: Int, private val color: Int, private val onChange: (Int) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pct = start.coerceIn(0, 100)
    private var lastSent = -1L

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val pad = height * 0.4f
        val v = (((e.x - pad) / (width - pad * 2)) * 100).roundToInt().coerceIn(0, 100)
        if (v != pct) { pct = v; invalidate() }
        val now = System.currentTimeMillis()
        if (e.actionMasked == MotionEvent.ACTION_UP || now - lastSent > 80) { lastSent = now; onChange(pct) }
        return true
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val pad = h * 0.4f; val cy = h / 2
        val x = pad + (w - pad * 2) * pct / 100f
        p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = h * 0.16f
        p.color = Color.parseColor("#FF3A382E"); cv.drawLine(pad, cy, w - pad, cy, p)
        p.color = color; cv.drawLine(pad, cy, x, cy, p)
        p.strokeWidth = 2f; p.color = Color.parseColor("#FF6A6553")
        for (i in 0..4) { val tx = pad + (w - pad * 2) * i / 4f; cv.drawLine(tx, cy + h * 0.16f, tx, cy + h * 0.28f, p) }
        p.style = Paint.Style.FILL
        p.color = Color.argb(70, Color.red(color), Color.green(color), Color.blue(color)); cv.drawCircle(x, cy, h * 0.42f, p)
        val path = Path().apply { moveTo(x - h * 0.1f, cy - h * 0.34f); lineTo(x + h * 0.22f, cy - h * 0.34f); lineTo(x + h * 0.1f, cy + h * 0.34f); lineTo(x - h * 0.22f, cy + h * 0.34f); close() }
        p.color = Color.parseColor("#FFF7F1DC"); cv.drawPath(path, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = color; cv.drawPath(path, p)
        p.style = Paint.Style.FILL
    }
}

/** Saklar emas kecil untuk panel bola. */
class GsSwitchGold(c: Context, private var on: Boolean, private val onChange: (Boolean) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { isClickable = true; setOnClickListener { on = !on; invalidate(); onChange(on) } }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = if (on) Color.parseColor("#FF6B5520") else Color.parseColor("#FF3A382E")
        cv.drawRoundRect(RectF(0f, h * 0.15f, w, h * 0.85f), h * 0.35f, h * 0.35f, p)
        p.color = if (on) Color.parseColor("#FFF5C542") else Color.parseColor("#FF8A8572")
        cv.drawCircle(if (on) w - h * 0.5f else h * 0.5f, h / 2, h * 0.36f, p)
    }
}

/** Kotak bersudut potong (gaya HUD game). all=true memotong 4 sudut, false memotong kiri-atas & kanan-bawah. */
class ChamferDrawable(
    private val fill: Int, private val stroke: Int, private val strokePx: Float,
    private val cut: Float, private val all: Boolean
) : Drawable() {
    private val pf = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ps = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.MITER }

    override fun draw(c: Canvas) {
        val h = strokePx / 2f
        val r = RectF(bounds.left + h, bounds.top + h, bounds.right - h, bounds.bottom - h)
        val k = minOf(cut, r.width() / 3f, r.height() / 3f)
        val p = Path()
        p.moveTo(r.left + k, r.top)
        if (all) { p.lineTo(r.right - k, r.top); p.lineTo(r.right, r.top + k) } else p.lineTo(r.right, r.top)
        p.lineTo(r.right, r.bottom - k)
        p.lineTo(r.right - k, r.bottom)
        if (all) { p.lineTo(r.left + k, r.bottom); p.lineTo(r.left, r.bottom - k) } else p.lineTo(r.left, r.bottom)
        p.lineTo(r.left, r.top + k)
        p.close()
        pf.color = fill
        c.drawPath(p, pf)
        if (strokePx > 0f && stroke != 0) {
            ps.color = stroke
            ps.strokeWidth = strokePx
            c.drawPath(p, ps)
        }
    }

    override fun setAlpha(a: Int) { pf.alpha = a; ps.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { pf.colorFilter = f; ps.colorFilter = f }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Ikon garis untuk Game Space, digambar di kisi 24x24. */
class GsIcon(private val kind: Int, private val color: Int) : Drawable() {
    companion object {
        const val ROCKET = 0; const val SHIELD = 1; const val SUN = 2; const val DOC = 3; const val CROSS = 4
        const val SHOT = 5; const val VIDEO = 6; const val MUSIC = 7; const val RESTORE = 8; const val GRID = 9; const val CLOSE = 10
        const val HOME = 11; const val SWAP = 12; const val DOWN = 13; const val VOL = 14; const val NOTEPAD = 15; const val DISPLAY = 16
        const val PLAY = 17; const val PAUSE = 18; const val PREV = 19; const val NEXT = 20; const val DND = 21; const val BELL_X = 22
        const val CHEVRON = 23; const val GEAR2 = 24; const val PAD = 25
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    override fun draw(c: Canvas) {
        val b = bounds
        val sc = minOf(b.width(), b.height()) / 24f
        if (sc <= 0f) return
        c.save()
        c.translate(b.left + (b.width() - 24 * sc) / 2f, b.top + (b.height() - 24 * sc) / 2f)
        c.scale(sc, sc)
        p.color = color
        p.style = Paint.Style.STROKE
        when (kind) {
            ROCKET -> {
                c.drawPath(Path().apply { moveTo(12f, 3f); cubicTo(15.5f, 5.5f, 16.5f, 10f, 15f, 15f); lineTo(9f, 15f); cubicTo(7.5f, 10f, 8.5f, 5.5f, 12f, 3f); close() }, p)
                c.drawCircle(12f, 9f, 1.6f, p)
                c.drawPath(Path().apply { moveTo(9f, 12.5f); lineTo(6f, 16.5f); lineTo(9f, 15.5f) }, p)
                c.drawPath(Path().apply { moveTo(15f, 12.5f); lineTo(18f, 16.5f); lineTo(15f, 15.5f) }, p)
                c.drawPath(Path().apply { moveTo(10.5f, 17.5f); lineTo(12f, 21f); lineTo(13.5f, 17.5f) }, p)
            }
            SHIELD -> {
                c.drawPath(Path().apply { moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 11f); cubicTo(19f, 16f, 16f, 19f, 12f, 21f); cubicTo(8f, 19f, 5f, 16f, 5f, 11f); lineTo(5f, 6f); close() }, p)
                c.drawPath(Path().apply { moveTo(9f, 12f); lineTo(11f, 14f); lineTo(15f, 10f) }, p)
            }
            SUN -> {
                c.drawCircle(12f, 12f, 3.5f, p)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val ca = kotlin.math.cos(a).toFloat(); val sa = kotlin.math.sin(a).toFloat()
                    c.drawLine(12f + ca * 6.5f, 12f + sa * 6.5f, 12f + ca * 9f, 12f + sa * 9f, p)
                }
            }
            DOC -> {
                c.drawRoundRect(RectF(5f, 4f, 19f, 20f), 2.5f, 2.5f, p)
                c.drawLine(8.5f, 9f, 15.5f, 9f, p); c.drawLine(8.5f, 12.5f, 15.5f, 12.5f, p); c.drawLine(8.5f, 16f, 13f, 16f, p)
            }
            CROSS -> {
                c.drawCircle(12f, 12f, 6f, p)
                c.drawLine(12f, 2.5f, 12f, 7f, p); c.drawLine(12f, 17f, 12f, 21.5f, p)
                c.drawLine(2.5f, 12f, 7f, 12f, p); c.drawLine(17f, 12f, 21.5f, 12f, p)
                c.drawCircle(12f, 12f, 1f, p)
            }
            SHOT -> {
                c.drawPath(Path().apply { moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f) }, p)
                c.drawPath(Path().apply { moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f) }, p)
                c.drawPath(Path().apply { moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f) }, p)
                c.drawPath(Path().apply { moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f) }, p)
                c.drawCircle(12f, 12f, 2.5f, p)
            }
            VIDEO -> {
                c.drawRoundRect(RectF(3f, 7f, 15f, 17f), 2f, 2f, p)
                c.drawPath(Path().apply { moveTo(15f, 11f); lineTo(21f, 7.5f); lineTo(21f, 16.5f); lineTo(15f, 13f) }, p)
            }
            MUSIC -> {
                c.drawLine(9f, 17f, 9f, 5.5f, p); c.drawLine(9f, 5.5f, 19f, 3.5f, p); c.drawLine(19f, 3.5f, 19f, 15f, p)
                c.drawCircle(7f, 17f, 2f, p); c.drawCircle(17f, 15f, 2f, p)
            }
            RESTORE -> {
                c.drawArc(RectF(5f, 5f, 19f, 19f), -60f, 290f, false, p)
                c.drawPath(Path().apply { moveTo(15.5f, 3.5f); lineTo(15.8f, 6.8f); lineTo(19f, 6f) }, p)
            }
            GRID -> {
                c.drawRoundRect(RectF(4f, 4f, 10.5f, 10.5f), 1.5f, 1.5f, p)
                c.drawRoundRect(RectF(13.5f, 4f, 20f, 10.5f), 1.5f, 1.5f, p)
                c.drawRoundRect(RectF(4f, 13.5f, 10.5f, 20f), 1.5f, 1.5f, p)
                c.drawCircle(16.75f, 16.75f, 3.25f, p)
            }
            CLOSE -> { c.drawLine(6f, 6f, 18f, 18f, p); c.drawLine(18f, 6f, 6f, 18f, p) }
            HOME -> { p.style = Paint.Style.FILL; c.drawPath(Path().apply { moveTo(12f, 3.5f); lineTo(21f, 11.5f); lineTo(18.5f, 11.5f); lineTo(18.5f, 20f); lineTo(14f, 20f); lineTo(14f, 15f); lineTo(10f, 15f); lineTo(10f, 20f); lineTo(5.5f, 20f); lineTo(5.5f, 11.5f); lineTo(3f, 11.5f); close() }, p) }
            SWAP -> { c.drawLine(4f, 9f, 19f, 9f, p); c.drawPath(Path().apply { moveTo(15f, 5f); lineTo(19f, 9f); lineTo(15f, 13f) }, p)
                c.drawLine(20f, 15f, 5f, 15f, p); c.drawPath(Path().apply { moveTo(9f, 11f); lineTo(5f, 15f); lineTo(9f, 19f) }, p) }
            DOWN -> c.drawPath(Path().apply { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) }, p)
            VOL -> { p.style = Paint.Style.FILL; c.drawPath(Path().apply { moveTo(3f, 9f); lineTo(7f, 9f); lineTo(12f, 4.5f); lineTo(12f, 19.5f); lineTo(7f, 15f); lineTo(3f, 15f); close() }, p)
                p.style = Paint.Style.STROKE; c.drawArc(RectF(10f, 7f, 18f, 17f), -55f, 110f, false, p); c.drawArc(RectF(11f, 3.5f, 22f, 20.5f), -55f, 110f, false, p) }
            NOTEPAD -> { c.drawRoundRect(RectF(4f, 3f, 20f, 21f), 2.5f, 2.5f, p); c.drawLine(8f, 8f, 16f, 8f, p); c.drawLine(8f, 12f, 16f, 12f, p); c.drawLine(8f, 16f, 12.5f, 16f, p) }
            DISPLAY -> { c.drawRoundRect(RectF(4f, 5f, 20f, 16f), 2f, 2f, p); c.drawLine(9f, 20f, 15f, 20f, p); c.drawLine(12f, 16f, 12f, 20f, p); p.style = Paint.Style.FILL; c.drawCircle(12f, 10.5f, 2.5f, p) }
            PLAY -> { p.style = Paint.Style.FILL; c.drawPath(Path().apply { moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close() }, p) }
            PAUSE -> { p.style = Paint.Style.FILL; c.drawRect(7f, 5f, 10.5f, 19f, p); c.drawRect(13.5f, 5f, 17f, 19f, p) }
            PREV -> { p.style = Paint.Style.FILL; c.drawRect(5f, 6f, 7.5f, 18f, p); c.drawPath(Path().apply { moveTo(19f, 6f); lineTo(9f, 12f); lineTo(19f, 18f); close() }, p) }
            NEXT -> { p.style = Paint.Style.FILL; c.drawRect(16.5f, 6f, 19f, 18f, p); c.drawPath(Path().apply { moveTo(5f, 6f); lineTo(15f, 12f); lineTo(5f, 18f); close() }, p) }
            DND -> { p.style = Paint.Style.FILL; c.drawCircle(12f, 12f, 8.5f, p); p.color = Color.BLACK; p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f; c.drawLine(8f, 12f, 16f, 12f, p) }
            BELL_X -> { c.drawArc(RectF(6f, 4f, 18f, 16f), 180f, 180f, false, p); c.drawLine(6f, 10f, 6f, 16f, p); c.drawLine(18f, 10f, 18f, 16f, p); c.drawLine(4f, 16.5f, 20f, 16.5f, p)
                c.drawLine(10f, 20f, 14f, 20f, p); c.drawLine(4f, 3f, 20f, 21f, p) }
            CHEVRON -> c.drawPath(Path().apply { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }, p)
            GEAR2 -> { p.style = Paint.Style.FILL; c.drawCircle(12f, 12f, 6.5f, p)
                for (k in 0 until 8) { c.save(); c.rotate(k * 45f, 12f, 12f); c.drawRect(10.5f, 2.5f, 13.5f, 6f, p); c.restore() }
                p.color = Color.BLACK; c.drawCircle(12f, 12f, 2.6f, p) }
            PAD -> { c.drawRoundRect(RectF(2.5f, 7f, 21.5f, 17f), 4f, 4f, p); c.drawLine(6f, 12f, 10f, 12f, p); c.drawLine(8f, 10f, 8f, 14f, p) }
        }
        c.restore()
    }

    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
