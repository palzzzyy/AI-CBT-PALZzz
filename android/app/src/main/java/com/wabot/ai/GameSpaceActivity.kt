package com.wabot.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.InputDevice
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Game Space (layar penuh, lanskap): animasi pembuka, lobi game, karier, dan Game Space Center.
 * Video pembuka: taruh file di app/src/main/res/raw/game_space_intro.mp4 (bila tidak ada, dipakai animasi kode).
 */
class GameSpaceActivity : Activity() {
    companion object {
        private const val REQ_WALL = 77
        private const val REQ_COVER = 78
        private val SECTIONS = listOf(
            "Pencapaian Game" to CIcon.TROPHY, "Pengaturan Jaringan" to CIcon.GLOBE, "Pengaturan Layar" to CIcon.SCREEN,
            "Anti Gangguan" to CIcon.BELL_OFF, "Anti Salah Sentuh" to CIcon.BLOCK, "Koneksi Periferal" to CIcon.PAD,
            "Atmosfer Kompetitif" to CIcon.BULB, "Wallpaper Game Space" to CIcon.IMAGE, "AI Control Game" to CIcon.HEX,
            "Umum" to CIcon.GEAR
        )
        private val DOTS = intArrayOf(Color.parseColor("#FFE5173F"), Color.parseColor("#FF3D7BFF"), Color.parseColor("#FFFFC23D"), Color.parseColor("#FFC9C3FF"))
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2) { r -> Thread(r).apply { isDaemon = true } }

    private lateinit var root: FrameLayout
    private lateinit var wallHolder: FrameLayout
    private lateinit var listBox: LinearLayout
    private lateinit var detail: FrameLayout
    private var battTv: TextView? = null
    private var clockTv: TextView? = null
    private val tabViews = ArrayList<TextView>()
    private val quick = HashMap<String, ImageView>()

    private var games: List<GameProfile> = emptyList()
    private var sel = 0
    private var tab = 0
    private var overlay: View? = null      // picker / profil
    private var center: View? = null       // Game Space Center
    private var intro: View? = null
    private var section = 0
    private var centerBody: LinearLayout? = null
    private val navItems = ArrayList<LinearLayout>()
    private val colorCache = HashMap<String, Int>()

    private val ticker = object : Runnable {
        override fun run() { refreshTop(); ui.postDelayed(this, 15_000) }
    }

    // ================================================================== siklus hidup

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        if (Auth.current(this) == null) { finish(); return }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        immersive()
        root = FrameLayout(this).apply { setBackgroundColor(GsColor.BG) }
        setContentView(root)
        buildLobby()
        if (b == null && BoosterStore.flag(this, "gsIntro", true)) showIntro()
        BoosterService.ensureIfNeeded(this)
    }

    override fun onResume() {
        super.onResume()
        if (!::root.isInitialized) return
        immersive()
        reloadGames()
        refreshQuick()
        ui.removeCallbacks(ticker); ui.post(ticker)
        if (center != null) showSection(section)
    }

    override fun onPause() { ui.removeCallbacks(ticker); super.onPause() }

    override fun onDestroy() { ui.removeCallbacksAndMessages(null); io.shutdownNow(); super.onDestroy() }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) immersive() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            intro != null -> endIntro()
            overlay != null -> closeOverlay()
            center != null -> closeCenter()
            else -> super.onBackPressed()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == REQ_COVER && res == RESULT_OK) {
            val u = data?.data ?: return
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
            if (coverPkg.isNotEmpty()) BoosterStore.putStr(this, "cover_$coverPkg", u.toString())
            renderDetail()
            if (overlay != null && cpGame != null) cpShow(0)
            return
        }
        if (req == REQ_WALL && res == RESULT_OK) {
            val u = data?.data ?: return
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
            BoosterStore.putStr(this, "gsWallUri", u.toString())
            BoosterStore.putNum(this, "gsWall", -1)
            applyWallpaper()
            if (center != null) showSection(section)
        }
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    // ================================================================== pembantu

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun dpf(v: Float) = Ui.dpf(this, v)
    private fun toast(s: String) = Themed.toast(this, s)
    private fun hbox() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun w1() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    private fun vlp(top: Int = 0) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun txt(s: String, sp: Float, color: Int = GsColor.TEXT, bold: Boolean = false, italic: Boolean = false) = TextView(this).apply {
        text = s
        textSize = sp
        setTextColor(color)
        val style = when { bold && italic -> Typeface.BOLD_ITALIC; bold -> Typeface.BOLD; italic -> Typeface.ITALIC; else -> Typeface.NORMAL }
        typeface = Typeface.create(Typeface.SANS_SERIF, style)
        includeFontPadding = false
    }

    private fun icon(kind: Int, color: Int, size: Int) = ImageView(this).apply {
        setImageDrawable(CIcon(kind, color))
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    private fun chip(label: String, on: Boolean, click: () -> Unit) = txt(label, 13.5f, if (on) GsColor.TEXT else GsColor.TEXT2, true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(9), dp(16), dp(9))
        background = ChamferDrawable(if (on) Ui.tint(GsColor.RED, 0x40) else GsColor.PANEL2, if (on) GsColor.RED else GsColor.LINE, dpf(1.4f), dpf(8f), false)
        setOnClickListener { click() }
    }

    private fun bannerColor(pkg: String): Int = colorCache.getOrPut(pkg) {
        val d = BoosterEngine.icon(this, pkg) ?: return@getOrPut GsColor.RED
        try {
            val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 16, 16); d.draw(Canvas(bmp))
            var r = 0L; var g = 0L; var bl = 0L; var n = 0L
            for (x in 0 until 16) for (y in 0 until 16) {
                val c = bmp.getPixel(x, y)
                if (Color.alpha(c) > 128) { r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++ }
            }
            bmp.recycle()
            if (n == 0L) GsColor.RED else Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
        } catch (_: Throwable) { GsColor.RED }
    }

    private fun minutesFor(pkg: String?, since: Long = 0L): Int =
        BoosterStore.plays(this).filter { (pkg == null || it.pkg == pkg) && it.ts >= since }.sumOf { it.min }

    private fun fmtMin(m: Int): String = when {
        m <= 0 -> "belum pernah dimainkan"
        m < 60 -> "$m menit"
        else -> "${m / 60} jam ${m % 60} menit"
    }

    // ================================================================== animasi pembuka

    private fun showIntro() {
        val box = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); isClickable = true; setOnClickListener { endIntro() } }
        val id = resources.getIdentifier("game_space_intro", "raw", packageName)
        if (id != 0) {
            val vv = VideoView(this)
            box.addView(vv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            vv.setVideoURI(Uri.parse("android.resource://$packageName/$id"))
            vv.setOnPreparedListener { it.setVolume(0.6f, 0.6f) }
            vv.setOnCompletionListener { endIntro() }
            vv.setOnErrorListener { _, _, _ -> endIntro(); true }
            vv.start()
        } else {
            box.addView(IntroView(this) { endIntro() }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        box.addView(txt("LEWATI ›", 12f, GsColor.TEXT2, true).apply { setPadding(dp(14), dp(10), dp(14), dp(10)) },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(18), dp(14)) })
        intro = box
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun endIntro() {
        val v = intro ?: return
        intro = null
        v.animate().alpha(0f).setDuration(260).withEndAction { root.removeView(v) }.start()
    }

    // ================================================================== lobi

    private fun buildLobby() {
        wallHolder = FrameLayout(this)
        root.addView(wallHolder, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        applyWallpaper()

        val col = vbox()
        // ---- bar atas
        val top = hbox().apply { setPadding(dp(10), 0, dp(14), 0) }
        top.addView(icon(CIcon.BACK, GsColor.TEXT, 22).apply { setOnClickListener { finish() } })
        top.addView(txt("GAME SPACE", 20f, GsColor.TEXT, bold = true, italic = true).apply { letterSpacing = 0.22f },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
        battTv = txt("", 12f, Color.parseColor("#FF3DFF7A"), true).apply {
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = GradientDrawable().apply { cornerRadius = dpf(4f); setStroke(dp(2), Color.parseColor("#FF3DFF7A")) }
        }
        top.addView(battTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(24) })
        clockTv = txt("", 18f, GsColor.TEXT, bold = true, italic = true)
        top.addView(clockTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(14) })
        top.addView(View(this), w1())
        for ((k, a) in listOf<Pair<Int, () -> Unit>>(
            CIcon.PLUS to { openPicker() },
            CIcon.LAYERS to { startActivity(Intent(this, BoosterActivity::class.java)) },
            CIcon.GEAR to { openCenter(0) }
        )) {
            top.addView(icon(k, GsColor.TEXT, 26).apply { setOnClickListener { a() } },
                LinearLayout.LayoutParams(dp(26), dp(26)).apply { leftMargin = dp(22) })
        }
        col.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))

        // ---- tengah: daftar game + detail
        val mid = hbox().apply { gravity = Gravity.TOP }
        val sv = ScrollView(this).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        listBox = vbox()
        sv.addView(listBox)
        mid.addView(sv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.36f))
        detail = FrameLayout(this)
        mid.addView(detail, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.64f))
        col.addView(mid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ---- bar bawah
        val bottom = hbox()
        val boost = hbox().apply {
            background = ChamferDrawable(Color.argb(200, 38, 40, 51), GsColor.LINE, dpf(1f), dpf(18f), false)
            setPadding(dp(18), 0, dp(22), 0)
            addView(txt("BOOSTER", 18f, GsColor.TEXT, bold = true, italic = true), w1())
            addView(icon(CIcon.CHEV, GsColor.TEXT, 16))
            setOnClickListener { startActivity(Intent(this@GameSpaceActivity, BoosterActivity::class.java)) }
        }
        bottom.addView(boost, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.24f))
        val tabs = hbox().apply { gravity = Gravity.CENTER }
        tabViews.clear()
        listOf("Lobi Game", "Karierku").forEachIndexed { i, l ->
            val t = txt(l, 17f, GsColor.TEXT2).apply {
                gravity = Gravity.CENTER
                setPadding(dp(24), 0, dp(24), 0)
                setOnClickListener { tab = i; styleTabs(); renderDetail() }
            }
            tabViews.add(t)
            tabs.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { leftMargin = dp(4) })
        }
        bottom.addView(tabs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.46f))
        val qs = hbox().apply {
            gravity = Gravity.CENTER
            background = ChamferDrawable(Color.argb(200, 38, 40, 51), GsColor.LINE, dpf(1f), dpf(18f), false)
        }
        quick.clear()
        for ((key, kind) in listOf("music" to CIcon.NOTE, "dnd" to CIcon.BELL_OFF, "hud" to CIcon.HUD, "ball" to CIcon.BALL)) {
            val iv = icon(kind, GsColor.TEXT, 24).apply { setOnClickListener { quickTap(key) } }
            quick[key] = iv
            qs.addView(iv, LinearLayout.LayoutParams(dp(24), dp(24)).apply { leftMargin = dp(14); rightMargin = dp(14) })
        }
        bottom.addView(qs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.30f))
        col.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply { bottomMargin = dp(4) })

        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        styleTabs()
    }

    private fun applyWallpaper() {
        wallHolder.removeAllViews()
        val k = BoosterStore.num(this, "gsWall", 0)
        val uri = BoosterStore.str(this, "gsWallUri")
        if (k == -1 && uri.isNotEmpty()) {
            try {
                wallHolder.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageURI(Uri.parse(uri)) },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                wallHolder.addView(View(this).apply { setBackgroundColor(Color.argb(120, 0, 0, 0)) },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addFloatLayer()
                return
            } catch (_: Throwable) {}
        }
        wallHolder.addView(WallpaperView(this, k.coerceIn(0, WallpaperView.NAMES.size - 1), BoosterStore.flag(this, "gsAmoled", false)),
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addFloatLayer()
    }

    private fun addFloatLayer() {
        val fk = if (BoosterStore.flag(this, "gsFloat", true)) BoosterStore.num(this, "gsFloatKind", 1) else -1
        wallHolder.addView(FloatLayerView(this, BoosterStore.flag(this, "gsParticles", true), BoosterStore.flag(this, "gsVignette", true), fk),
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun refreshTop() {
        val b = BoosterEngine.battery(this)
        battTv?.text = (if (b.charging) "⚡" else "") + b.pct
        clockTv?.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    }

    private fun styleTabs() {
        tabViews.forEachIndexed { i, t ->
            val on = i == tab
            t.setTextColor(if (on) GsColor.TEXT else GsColor.TEXT2)
            t.background = ChamferDrawable(
                if (on) Color.argb(220, 52, 54, 66) else Color.argb(160, 30, 32, 41), if (on) GsColor.RED else GsColor.LINE,
                dpf(if (on) 1.6f else 1f), dpf(10f), false
            )
        }
    }

    private fun reloadGames() {
        games = BoosterStore.games(this)
        if (sel >= games.size) sel = 0
        renderList()
        renderDetail()
    }

    private fun renderList() {
        listBox.removeAllViews()
        games.forEachIndexed { i, g ->
            val on = i == sel
            val row = hbox().apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(if (on) Color.argb(110, 255, 255, 255) else Color.argb(40, 255, 255, 255), Color.TRANSPARENT))
                setOnClickListener { sel = i; renderList(); renderDetail() }
                setOnLongClickListener { openProfile(g); true }
            }
            val banner = FrameLayout(this).apply {
                val c = bannerColor(g.pkg)
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c, Color.argb(0, Color.red(c), Color.green(c), Color.blue(c))))
                addView(ImageView(this@GameSpaceActivity).apply { setImageDrawable(BoosterEngine.icon(this@GameSpaceActivity, g.pkg)) },
                    FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
            }
            row.addView(banner, LinearLayout.LayoutParams(dp(96), ViewGroup.LayoutParams.MATCH_PARENT))
            row.addView(txt(g.name, if (on) 19f else 16f, GsColor.TEXT, bold = on).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(if (on) 22 else 10), 0, dp(10), 0)
            }, w1())
            listBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (on) 96 else 80)))
            listBox.addView(View(this).apply { setBackgroundColor(Color.argb(50, 255, 255, 255)) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        }
        val add = hbox().apply {
            setPadding(dp(18), 0, 0, 0)
            addView(icon(CIcon.PLUS, GsColor.TEXT2, 22))
            addView(txt("Tambah game", 15f, GsColor.TEXT2), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(12) })
            setOnClickListener { openPicker() }
        }
        listBox.addView(add, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))
    }

    private fun renderDetail() {
        detail.removeAllViews()
        if (tab == 1) { renderCareer(); return }
        val g = games.getOrNull(sel)
        val box = vbox().apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(26), 0) }
        if (g == null) {
            box.addView(txt("Belum ada game", 30f, GsColor.TEXT, bold = true, italic = true).apply { gravity = Gravity.END })
            box.addView(txt("Tambahkan game agar Game Space menyiapkan profil saat kamu bermain.", 14f, GsColor.TEXT2).apply { gravity = Gravity.END }, vlp(8))
            box.addView(chip("+ Tambah game", true) { openPicker() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
            detail.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            return
        }
        val cover = BoosterStore.str(this, "cover_${g.pkg}")
        if (cover.isNotEmpty()) {
            try {
                detail.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageURI(Uri.parse(cover)); alpha = 0.85f },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                detail.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.argb(230, 10, 12, 20), Color.argb(60, 0, 0, 0))) },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            } catch (_: Throwable) {}
        }
        box.addView(txt(g.name, 40f, GsColor.TEXT, bold = true, italic = true).apply {
            gravity = Gravity.END; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(dpf(6f), 0f, dpf(2f), Color.BLACK)
        })
        box.addView(txt("Waktu main: " + fmtMin(minutesFor(g.pkg)), 15f, GsColor.TEXT2).apply { gravity = Gravity.END }, vlp(8))
        box.addView(txt("[ ${g.modeLabel()} • ${g.hz} Hz ]", 12.5f, GsColor.RED2, true).apply { gravity = Gravity.END; letterSpacing = 0.1f }, vlp(6))

        val act = hbox().apply { gravity = Gravity.END }
        val hexBtn = FrameLayout(this).apply {
            background = ChamferDrawable(Color.parseColor("#FFB9BCC6"), 0, 0f, dpf(16f), false)
            addView(ImageView(this@GameSpaceActivity).apply { setImageDrawable(CIcon(CIcon.HEX, Color.WHITE)) }, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            setOnClickListener { openProfile(g) }
        }
        act.addView(hexBtn, LinearLayout.LayoutParams(dp(84), dp(76)))
        val start = vbox().apply {
            gravity = Gravity.CENTER
            background = ChamferDrawable(GsColor.RED, Color.parseColor("#FFFF5470"), dpf(1.2f), dpf(20f), false)
            addView(txt("MULAI", 30f, Color.WHITE, bold = true, italic = true).apply { gravity = Gravity.CENTER })
            addView(txt("W I N   M O R E   G A M E S", 9.5f, Color.argb(220, 255, 255, 255), true).apply { gravity = Gravity.CENTER }, vlp(6))
            setOnClickListener { play(g) }
        }
        act.addView(start, LinearLayout.LayoutParams(dp(250), dp(76)).apply { leftMargin = dp(4) })
        box.addView(act, vlp(30))
        detail.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun renderCareer() {
        val sv = ScrollView(this)
        val box = vbox().apply { setPadding(dp(20), dp(10), dp(26), dp(16)) }
        val plays = BoosterStore.plays(this)
        val total = plays.sumOf { it.min }
        box.addView(txt("KARIERKU", 26f, GsColor.TEXT, bold = true, italic = true))
        val stats = hbox()
        for ((l, v) in listOf("Total main" to fmtMin(total), "Sesi" to "${plays.size}", "Game" to "${games.size}")) {
            val c = vbox().apply {
                background = ChamferDrawable(Color.argb(200, 29, 31, 40), GsColor.LINE, dpf(1f), dpf(8f), false)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                addView(txt(l, 12f, GsColor.TEXT2))
                addView(txt(v, 17f, GsColor.TEXT, true), vlp(4))
            }
            stats.addView(c, w1().apply { rightMargin = dp(8) })
        }
        box.addView(stats, vlp(12))
        box.addView(txt("Game paling sering dimainkan", 14f, GsColor.TEXT2), vlp(16))
        val byGame = plays.groupBy { it.pkg }.map { (k, v) -> Triple(k, v.first().name, v.sumOf { it.min }) }.sortedByDescending { it.third }
        if (byGame.isEmpty()) box.addView(txt("Belum ada catatan. Main lewat tombol MULAI atau Auto-Boost agar waktu bermain tercatat.", 13.5f, GsColor.TEXT2), vlp(8))
        for ((pkg, name, m) in byGame.take(6)) {
            val r = hbox()
            r.addView(ImageView(this).apply { setImageDrawable(BoosterEngine.icon(this@GameSpaceActivity, pkg)) }, LinearLayout.LayoutParams(dp(34), dp(34)))
            val c = vbox()
            c.addView(txt("$name • ${fmtMin(m)}", 14f, GsColor.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            val bar = hbox()
            bar.addView(View(this).apply { setBackgroundColor(GsColor.RED) }, LinearLayout.LayoutParams(0, dp(5), m.toFloat()))
            bar.addView(View(this).apply { setBackgroundColor(GsColor.LINE) }, LinearLayout.LayoutParams(0, dp(5), (byGame[0].third - m).toFloat() + 0.01f))
            c.addView(bar, vlp(6))
            r.addView(c, w1().apply { leftMargin = dp(12) })
            box.addView(r, vlp(12))
        }
        sv.addView(box)
        detail.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun play(g: GameProfile) {
        val li = packageManager.getLaunchIntentForPackage(g.pkg)
        if (li == null) { toast("${g.name} tidak ditemukan atau belum terpasang"); return }
        BoosterService.play(this, g.pkg)
        startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ------------------------------------------------------------------ tombol cepat bawah

    private fun refreshQuick() {
        fun set(k: String, on: Boolean) { quick[k]?.setImageDrawable(CIcon(kindOf(k), if (on) GsColor.RED2 else GsColor.TEXT)) }
        set("music", Player.playing)
        set("dnd", BoosterEngine.hasDnd(this) && BoosterEngine.dndFilter(this) > android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
        set("hud", BoosterStore.flag(this, "hud", false))
        set("ball", BoosterStore.flag(this, "ball", true))
    }

    private fun kindOf(k: String) = when (k) { "music" -> CIcon.NOTE; "dnd" -> CIcon.BELL_OFF; "hud" -> CIcon.HUD; else -> CIcon.BALL }

    private fun quickTap(k: String) {
        when (k) {
            "music" -> if (Player.queue.isEmpty()) startActivity(Intent(this, AuralyxActivity::class.java)) else Player.toggle(this)
            "dnd" -> {
                if (!BoosterEngine.hasDnd(this)) { openSys(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, false); return }
                val on = BoosterEngine.dndFilter(this) > android.app.NotificationManager.INTERRUPTION_FILTER_ALL
                BoosterEngine.setDndFilter(this, if (on) android.app.NotificationManager.INTERRUPTION_FILTER_ALL else android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                toast(if (on) "Jangan Ganggu mati" else "Jangan Ganggu aktif")
            }
            "hud" -> { val v = !BoosterStore.flag(this, "hud", false); BoosterStore.putFlag(this, "hud", v); toast(if (v) "Mini HUD aktif saat main" else "Mini HUD mati") }
            else -> { val v = !BoosterStore.flag(this, "ball", true); BoosterStore.putFlag(this, "ball", v); toast(if (v) "Bola Game Space aktif saat main" else "Bola Game Space mati") }
        }
        ui.postDelayed({ refreshQuick() }, 300)
    }

    private fun openSys(action: String, withPkg: Boolean) {
        try {
            val i = Intent(action)
            if (withPkg) i.data = Uri.parse("package:$packageName")
            startActivity(i)
        } catch (_: Throwable) { try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Throwable) {} }
    }

    // ================================================================== lembar: pilih game & profil

    private fun closeOverlay() { overlay?.let { root.removeView(it) }; overlay = null; cpBody = null; immersive() }

    private fun sheet(title: String, body: View, wFrac: Float = 0.62f) {
        closeOverlay()
        val dim = FrameLayout(this).apply { setBackgroundColor(Color.argb(170, 0, 0, 0)); isClickable = true; setOnClickListener { closeOverlay() } }
        val card = vbox().apply {
            isClickable = true
            background = ChamferDrawable(GsColor.PANEL, GsColor.RED, dpf(1.6f), dpf(14f), true)
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        val head = hbox()
        head.addView(txt(title, 18f, GsColor.TEXT, true), w1())
        head.addView(icon(CIcon.X, GsColor.TEXT, 22).apply { setOnClickListener { closeOverlay() } })
        card.addView(head)
        card.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(10) })
        val w = (resources.displayMetrics.widthPixels * wFrac).toInt()
        val h = (resources.displayMetrics.heightPixels * 0.88f).toInt()
        dim.addView(card, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
        overlay = dim
        root.addView(dim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun openPicker() {
        val body = vbox()
        val et = EditText(this).apply {
            hint = "Cari aplikasi / game…"
            setHintTextColor(GsColor.TEXT2); setTextColor(GsColor.TEXT); textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT; setSingleLine(true)
            background = ChamferDrawable(GsColor.PANEL2, GsColor.LINE, dpf(1f), dpf(8f), false)
            setPadding(dp(14), 0, dp(14), 0)
        }
        body.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        val sv = ScrollView(this)
        val list = vbox()
        sv.addView(list)
        body.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
        list.addView(txt("Memuat daftar aplikasi…", 13f, GsColor.TEXT2))
        sheet("Tambah game", body)
        io.execute {
            val have = BoosterStore.games(this).map { it.pkg }.toSet()
            val apps = BoosterEngine.launchableApps(this).filter { !it.system && it.pkg !in have && it.pkg != packageName }
            ui.post {
                fun render(q: String) {
                    list.removeAllViews()
                    val f = if (q.isBlank()) apps else apps.filter { it.label.contains(q, true) }
                    if (f.isEmpty()) list.addView(txt("Tidak ada aplikasi yang cocok.", 13f, GsColor.TEXT2))
                    for (a in f.take(150)) {
                        val r = hbox().apply {
                            setPadding(dp(6), dp(8), dp(6), dp(8))
                            setOnClickListener {
                                BoosterStore.upsert(this@GameSpaceActivity, GameProfile(a.pkg, a.label))
                                closeOverlay()
                                reloadGames()
                                sel = games.indexOfFirst { it.pkg == a.pkg }.coerceAtLeast(0)
                                renderList(); renderDetail()
                                toast("${a.label} ditambahkan ke Game Space")
                            }
                        }
                        r.addView(ImageView(this).apply { setImageDrawable(BoosterEngine.icon(this@GameSpaceActivity, a.pkg)) }, LinearLayout.LayoutParams(dp(36), dp(36)))
                        r.addView(txt(a.label, 15f, GsColor.TEXT), w1().apply { leftMargin = dp(12) })
                        r.addView(icon(CIcon.PLUS, GsColor.RED2, 20))
                        list.addView(r)
                    }
                }
                render("")
                et.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) { render(s?.toString() ?: "") }
                })
            }
        }
    }

    // ------------------------------------------------------------------ Control Panel per game

    private var cpGame: GameProfile? = null
    private var cpSec = 2
    private var cpBody: LinearLayout? = null
    private val cpNav = ArrayList<LinearLayout>()
    private val CP = listOf("Atmosfer" to CIcon.IMAGE, "Atur operasi" to CIcon.BLOCK, "Mode Game" to CIcon.GAUGE, "GPU" to CIcon.CHIP, "Layar" to CIcon.SCREEN)

    private fun openProfile(g: GameProfile) {
        closeOverlay()
        cpGame = g
        val dim = FrameLayout(this).apply { setBackgroundColor(Color.argb(190, 0, 0, 0)); isClickable = true; setOnClickListener { closeOverlay() } }
        val card = vbox().apply {
            isClickable = true
            background = GradientDrawable().apply { cornerRadius = dpf(18f); setColor(Color.parseColor("#FF262838")); setStroke(dp(1), Color.parseColor("#FF3A3D52")) }
            clipToOutline = true
        }
        val head = hbox().apply { setPadding(dp(18), dp(10), dp(14), dp(10)) }
        head.addView(ImageView(this).apply { setImageDrawable(BoosterEngine.icon(this@GameSpaceActivity, g.pkg)) }, LinearLayout.LayoutParams(dp(40), dp(40)))
        head.addView(txt("${g.name} · CONTROL PANEL", 19f, GsColor.TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, w1().apply { leftMargin = dp(14) })
        head.addView(icon(CIcon.X, GsColor.TEXT, 24).apply { setOnClickListener { closeOverlay() } })
        card.addView(head)
        val mid = hbox().apply { gravity = Gravity.TOP }
        val side = vbox().apply { setBackgroundColor(Color.parseColor("#FF2B2D3F")) }
        val navList = vbox()
        cpNav.clear()
        CP.forEachIndexed { i, (label, kind) ->
            val it = hbox().apply {
                setPadding(dp(20), 0, dp(8), 0)
                addView(icon(kind, GsColor.TEXT, 22))
                addView(txt(label, 16.5f, GsColor.TEXT), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(16) })
                setOnClickListener { cpShow(i) }
            }
            cpNav.add(it)
            navList.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58)))
        }
        side.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(navList) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        side.addView(View(this).apply { setBackgroundColor(GsColor.LINE) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        side.addView(hbox().apply {
            setPadding(dp(20), 0, dp(8), 0)
            addView(icon(CIcon.RESET, GsColor.TEXT, 20))
            addView(txt("Pulihkan default", 15f, GsColor.TEXT), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(14) })
            setOnClickListener { cpReset() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        mid.addView(side, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.3f))
        val sv = ScrollView(this).apply { isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(20)) }
        val body = vbox().apply { setPadding(dp(18), dp(14), dp(18), dp(18)) }
        sv.addView(body)
        cpBody = body
        mid.addView(sv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.7f))
        card.addView(mid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val w = (resources.displayMetrics.widthPixels * 0.9f).toInt()
        val h = (resources.displayMetrics.heightPixels * 0.9f).toInt()
        dim.addView(card, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
        overlay = dim
        root.addView(dim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        card.alpha = 0f; card.translationY = dpf(24f)
        card.animate().alpha(1f).translationY(0f).setDuration(200).start()
        cpShow(cpSec)
    }

    private fun cpShow(i: Int) {
        cpSec = i
        cpNav.forEachIndexed { k, v ->
            v.background = if (k == i) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#FF4A4C70"), Color.parseColor("#FF4A4C70"), Color.parseColor("#FF22D3EE"))) else null
        }
        val b = cpBody ?: return
        val g = cpGame ?: return
        b.removeAllViews()
        when (i) {
            0 -> cpAtmos(b, g)
            1 -> cpOperate(b)
            2 -> cpMode(b, g)
            3 -> cpGpu(b, g)
            else -> cpDisplay(b, g)
        }
        (b.parent as? ScrollView)?.scrollTo(0, 0)
    }

    private fun card(b: LinearLayout, title: String?): LinearLayout {
        val c = vbox().apply {
            background = GradientDrawable().apply { cornerRadius = dpf(14f); setColor(Color.parseColor("#FF30324A")) }
            setPadding(dp(18), dp(14), dp(18), dp(16))
        }
        if (title != null) c.addView(txt(title, 18f, GsColor.TEXT))
        b.addView(c, vlp(if (b.childCount == 0) 0 else 14))
        return c
    }

    private fun pills(c: LinearLayout, label: String, opts: List<String>, cur: Int, pick: (Int) -> Unit) {
        val r = hbox().apply { gravity = Gravity.TOP }
        r.addView(txt(label, 15f, GsColor.TEXT2), LinearLayout.LayoutParams(dp(130), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = hbox()
        opts.forEachIndexed { i, o ->
            val on = i == cur
            row.addView(txt(o, 15f, if (on) GsColor.TEXT else GsColor.TEXT2).apply {
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dpf(10f); setColor(if (on) Color.parseColor("#FF4A4C70") else Color.parseColor("#FF383A52"))
                    if (on) setStroke(dp(2), Color.parseColor("#FF22D3EE"))
                }
                setOnClickListener { pick(i) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
        }
        hs.addView(row)
        r.addView(hs, w1())
        c.addView(r, vlp(12))
    }

    private fun locked(b: LinearLayout, title: String) {
        val c = card(b, null)
        val r = hbox()
        r.addView(txt("🔒", 18f), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(14) })
        val col = vbox()
        col.addView(txt(title, 17f, GsColor.TEXT))
        col.addView(txt("Butuh root", 14f, GsColor.RED2), vlp(4))
        r.addView(col, w1())
        c.addView(r)
    }

    private fun saveG(g: GameProfile) { BoosterStore.upsert(this, g); renderDetail() }

    private fun cpAtmos(b: LinearLayout, g: GameProfile) {
        val c = card(b, "Sampul game")
        c.addView(txt("Foto latar khusus untuk ${g.name} di lobi Game Space.", 13.5f, GsColor.TEXT2), vlp(6))
        val cover = BoosterStore.str(this, "cover_${g.pkg}")
        if (cover.isNotEmpty()) {
            c.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; try { setImageURI(Uri.parse(cover)) } catch (_: Throwable) {} },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(130)).apply { topMargin = dp(10) })
        }
        val r = hbox()
        r.addView(chip(if (cover.isEmpty()) "Pilih foto" else "Ganti foto", true) { pickCover(g.pkg) })
        if (cover.isNotEmpty()) r.addView(chip("Hapus", false) { BoosterStore.putStr(this, "cover_${g.pkg}", ""); renderDetail(); cpShow(0) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(10) })
        c.addView(r, vlp(12))
        val l = card(b, null)
        l.addView(switchRow("Lampu Atmosfer Kompetitif", "Cahaya tepi layar saat main (semua game). Atur efek di Game Space Center", BoosterStore.flag(this, "gsLed", false)) {
            BoosterStore.putFlag(this, "gsLed", it)
            if (it && !BoosterEngine.canOverlay(this)) openSys(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
        })
    }

    private fun cpOperate(b: LinearLayout) {
        val c = card(b, "Penyesuaian sentuhan layar")
        c.addView(switchRow("Perlindungan sentuhan tepi", "Kurangi sentuhan telapak tangan di sudut bawah. Matikan bila sulit menekan area tepi", BoosterStore.flag(this, "gsMistouch", false)) {
            BoosterStore.putFlag(this, "gsMistouch", it)
            if (it && !BoosterEngine.canOverlay(this)) openSys(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
            cpShow(1)
        })
        val range = BoosterStore.num(this, "gsMistouchRange", 1)
        val r = hbox().apply { gravity = Gravity.CENTER_VERTICAL }
        r.addView(MistouchPreview(this, range, BoosterStore.flag(this, "gsMistouch", false)), LinearLayout.LayoutParams(0, dp(170), 1.2f))
        val col = vbox().apply { setPadding(dp(14), 0, 0, 0) }
        listOf("Kecil", "Sedang", "Luas").forEachIndexed { i, l ->
            col.addView(txt(l, 16f, if (i == range) GsColor.TEXT else GsColor.TEXT2).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = dpf(10f); setColor(if (i == range) Color.parseColor("#FF4A4C70") else Color.parseColor("#FF383A52"))
                    if (i == range) setStroke(dp(2), Color.parseColor("#FF22D3EE"))
                }
                setOnClickListener { BoosterStore.putNum(this@GameSpaceActivity, "gsMistouchRange", i); cpShow(1) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { if (i > 0) topMargin = dp(8) })
        }
        r.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        c.addView(r, vlp(12))
    }

    private fun cpMode(b: LinearLayout, g: GameProfile) {
        val names = listOf("Hemat", "Seimbang", "Rise")
        val cols = intArrayOf(Color.parseColor("#FF2DD4BF"), Color.parseColor("#FFFACC15"), GsColor.RED)
        val st = vbox().apply {
            background = GradientDrawable().apply { cornerRadius = dpf(14f); setColor(Ui.tint(cols[g.mode], 0x26)); setStroke(dp(2), Ui.tint(cols[g.mode], 0xCC)) }
            setPadding(dp(18), dp(12), dp(18), dp(12))
            addView(txt("Aktif: ${names[g.mode]} · Profil game", 18f, cols[g.mode]))
            addView(txt("Dikendalikan oleh: Kamu", 14f, GsColor.TEXT2), vlp(4))
        }
        b.addView(st)
        val c = card(b, "Pengaturan performa")
        val r = hbox()
        names.forEachIndexed { i, n ->
            val on = i == g.mode
            r.addView(txt(n, 16f, if (on) GsColor.TEXT else GsColor.TEXT2).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { cornerRadius = dpf(6f); setColor(if (on) Ui.tint(cols[i], 0x55) else Color.parseColor("#FF262838")); setStroke(dp(1), if (on) cols[i] else GsColor.LINE) }
                setOnClickListener { g.mode = i; saveG(g); cpShow(2) }
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (i > 0) leftMargin = dp(10) })
        }
        c.addView(r, vlp(14))
        val ghz = BoosterEngine.cpu().first / 1000f
        val dials = hbox().apply { gravity = Gravity.CENTER }
        dials.addView(ModeDialView(this, if (ghz > 0f) "%.2f".format(Locale.US, ghz) else "—", "GHz", "CPU", cols[g.mode]), LinearLayout.LayoutParams(0, dp(180), 1f))
        dials.addView(txt("PALZzz", 18f, GsColor.TEXT, bold = true, italic = true).apply { letterSpacing = 0.4f; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dials.addView(ModeDialView(this, "—", "MHz", "GPU", cols[g.mode]), LinearLayout.LayoutParams(0, dp(180), 1f))
        c.addView(dials, vlp(14))
        c.addView(txt(when (g.mode) {
            0 -> "Refresh rate 60 Hz dan beban latar dikurangi agar hemat baterai dan tetap dingin"
            2 -> "Bersihkan RAM & refresh rate tertinggi saat game dimulai"
            else -> "Seimbangkan performa dan suhu sesuai profil game"
        }, 14.5f, GsColor.TEXT2).apply { gravity = Gravity.CENTER }, vlp(10))

        val m = BoosterEngine.mem(this); val bt = BoosterEngine.battery(this)
        val rom = try { val sf = android.os.StatFs(android.os.Environment.getDataDirectory().path); ((sf.totalBytes - sf.availableBytes) * 100 / sf.totalBytes).toInt() } catch (_: Throwable) { 0 }
        val sc = card(b, null)
        val sr = hbox()
        for ((l, v, pc, col) in listOf(
            Quad("RAM", "${m.usedPct}%", m.usedPct, Color.parseColor("#FF3DFF7A")),
            Quad("SUHU", "%.0f°C".format(Locale.US, bt.tempC), (bt.tempC * 2).toInt(), Color.parseColor("#FF3DD5FF")),
            Quad("BAT", "${bt.pct}%", bt.pct, Color.parseColor("#FF3DFF7A")),
            Quad("ROM", "$rom%", rom, Color.parseColor("#FFB04DFF"))
        )) {
            val cc = vbox().apply { gravity = Gravity.CENTER_HORIZONTAL }
            cc.addView(txt(l, 12f, GsColor.TEXT2))
            cc.addView(txt(v, 18f, GsColor.TEXT, true), vlp(4))
            val bar = hbox()
            bar.addView(View(this).apply { setBackgroundColor(col) }, LinearLayout.LayoutParams(0, dp(4), pc.coerceIn(1, 100).toFloat()))
            bar.addView(View(this).apply { setBackgroundColor(GsColor.LINE) }, LinearLayout.LayoutParams(0, dp(4), (100 - pc.coerceIn(1, 100)).toFloat() + 0.01f))
            cc.addView(bar, LinearLayout.LayoutParams(dp(70), dp(4)).apply { topMargin = dp(8) })
            sr.addView(cc, w1())
        }
        sc.addView(sr)
        val o = card(b, "Saat game dimulai")
        o.addView(switchRow("Jangan Ganggu", "Bisukan notifikasi selama main", g.dnd) { g.dnd = it; saveG(g) })
        o.addView(switchRow("Bersihkan RAM", "Hentikan proses latar aplikasi lain", g.cleanRam) { g.cleanRam = it; saveG(g) })
        o.addView(switchRow("Ping di HUD", "Ukur latensi jaringan", g.ping) { g.ping = it; saveG(g) })
        o.addView(switchRow("Jeda sinkronisasi", "Hentikan sinkron akun otomatis", g.pauseSync) { g.pauseSync = it; saveG(g) })
        o.addView(switchRow("Balik normal setelah main", "Kembalikan semua pengaturan", g.restore) { g.restore = it; saveG(g) })
        locked(b, "Kontrol penuh mode CPU")
    }

    private class Quad(val a: String, val b: String, val c: Int, val d: Int) {
        operator fun component1() = a; operator fun component2() = b; operator fun component3() = c; operator fun component4() = d
    }

    private fun cpGpu(b: LinearLayout, g: GameProfile) {
        val scales = listOf(0, 90, 80, 70, 60, 50)
        val fpss = listOf(0, 30, 45, 60, 90, 120)
        var sc = BoosterStore.num(this, "gm_scale_${g.pkg}", 0)
        var fp = BoosterStore.num(this, "gm_fps_${g.pkg}", 0)
        val c = card(b, "Pengaturan GPU (Android Game Mode)")
        val preset = when { sc == 0 && fp == 0 -> 0; sc == 70 && fp == 60 -> 1; sc == 0 && fp == 120 -> 2; else -> 3 }
        pills(c, "Preset", listOf("Standar", "Hemat daya", "Kualitas tinggi", "Kustom"), preset) {
            when (it) { 0 -> { sc = 0; fp = 0 }; 1 -> { sc = 70; fp = 60 }; 2 -> { sc = 0; fp = 120 } }
            BoosterStore.putNum(this, "gm_scale_${g.pkg}", sc); BoosterStore.putNum(this, "gm_fps_${g.pkg}", fp); cpShow(3)
        }
        c.addView(txt("Resolusi ${if (sc == 0) "default" else "$sc%"} · FPS ${if (fp == 0) "default" else "$fp"} · Frekuensi GPU tidak tersedia (butuh root)", 13.5f, GsColor.TEXT2), vlp(12))
        pills(c, "Skala resolusi", scales.map { if (it == 0) "Default" else "$it%" }, scales.indexOf(sc).coerceAtLeast(0)) {
            BoosterStore.putNum(this, "gm_scale_${g.pkg}", scales[it]); cpShow(3)
        }
        c.addView(txt("Game dirender lebih kecil lalu diperbesar: lebih ringan dan dingin, sedikit lebih buram.", 12.5f, GsColor.TEXT2), vlp(4))
        pills(c, "Target FPS", fpss.map { if (it == 0) "Default" else "$it" }, fpss.indexOf(fp).coerceAtLeast(0)) {
            BoosterStore.putNum(this, "gm_fps_${g.pkg}", fpss[it]); cpShow(3)
        }
        c.addView(txt("Batas frame rate game. Lebih rendah = lebih dingin dan hemat baterai.", 12.5f, GsColor.TEXT2), vlp(4))
        val a = card(b, null)
        a.addView(actionRow(CIcon.CHECK, "Terapkan") { applyGameMode(g, false) })
        a.addView(actionRow(CIcon.RESET, "Terapkan & mulai ulang game") { applyGameMode(g, true) })
        a.addView(txt("Butuh ADB nirkabel tersambung dan Android 13+ dengan dukungan Android Game Mode. Mulai ulang menutup game tanpa menyimpan. Cek hasilnya dengan Mini HUD FPS.", 12.5f, GsColor.TEXT2), vlp(8))
        locked(b, "Kontrol frekuensi GPU")
    }

    private fun actionRow(kind: Int, label: String, click: () -> Unit) = hbox().apply {
        setPadding(0, dp(12), 0, dp(12))
        addView(icon(kind, Color.parseColor("#FF22D3EE"), 22))
        addView(txt(label, 17f, GsColor.TEXT), w1().apply { leftMargin = dp(16) })
        addView(icon(CIcon.CHEV, GsColor.TEXT2, 18))
        setOnClickListener { click() }
    }

    private fun applyGameMode(g: GameProfile, restart: Boolean) {
        if (!AdbHelper.connected) { toast("Hubungkan ADB nirkabel dulu (Game Space Center → Pengaturan Layar)"); return }
        val sc = BoosterStore.num(this, "gm_scale_${g.pkg}", 0)
        val fp = BoosterStore.num(this, "gm_fps_${g.pkg}", 0)
        toast("Menerapkan…")
        io.execute {
            val out = try {
                if (sc == 0 && fp == 0) AdbHelper.exec(this, "cmd game reset ${g.pkg}")
                else {
                    val args = StringBuilder("cmd game set --mode 2")
                    if (sc > 0) args.append(" --downscale ").append(sc / 100f)
                    if (fp > 0) args.append(" --fps ").append(fp)
                    AdbHelper.exec(this, "$args ${g.pkg}")
                }
            } catch (e: Throwable) { "ERR " + (e.message ?: "") }
            if (restart && !out.startsWith("ERR")) try { AdbHelper.exec(this, "am force-stop ${g.pkg}") } catch (_: Throwable) {}
            ui.post {
                val bad = out.startsWith("ERR") || out.contains("Unknown", true) || out.contains("not", true) && out.contains("support", true)
                toast(if (bad) "Gagal: ROM ini mungkin belum mendukung Android Game Mode. ${out.take(80)}" else "Diterapkan untuk ${g.name}")
                if (restart && !bad) ui.postDelayed({ play(g) }, 700)
            }
        }
    }

    private fun cpDisplay(b: LinearLayout, g: GameProfile) {
        val hzs = listOf(60, 90, 120, 144)
        val c = card(b, "Refresh rate layar")
        pills(c, "Refresh rate", listOf("Auto", "90 Hz", "120 Hz", "144 Hz"), hzs.indexOf(g.hz).coerceAtLeast(0)) { g.hz = hzs[it]; saveG(g); cpShow(4) }
        c.addView(txt("Diminta saat game dimulai jika HP mendukung (butuh izin 'Ubah setelan sistem'). Auto = ikuti setelan HP.", 12.5f, GsColor.TEXT2), vlp(8))
        if (!BoosterEngine.canWriteSettings(this)) c.addView(chip("Izinkan Ubah setelan sistem", false) { openSys(Settings.ACTION_MANAGE_WRITE_SETTINGS, true) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        val k = card(b, "Kecerahan")
        k.addView(switchRow("Kunci kecerahan ${if (g.brightness > 0) "${g.brightness}%" else ""}", "Kecerahan tetap selama main", g.brightness > 0) {
            g.brightness = if (it) 70 else 0; saveG(g); cpShow(4)
        })
        locked(b, "Renderer (Vulkan / OpenGL) & sampling sentuh tinggi")
    }

    private fun cpReset() {
        val g = cpGame ?: return
        val d = GameProfile(g.pkg, g.name)
        g.mode = d.mode; g.hz = d.hz; g.dnd = d.dnd; g.brightness = d.brightness; g.ping = d.ping
        g.pauseSync = d.pauseSync; g.cleanRam = d.cleanRam; g.restore = d.restore
        saveG(g)
        BoosterStore.putNum(this, "gm_scale_${g.pkg}", 0); BoosterStore.putNum(this, "gm_fps_${g.pkg}", 0)
        BoosterStore.putStr(this, "cover_${g.pkg}", "")
        if (AdbHelper.connected) io.execute { try { AdbHelper.exec(this, "cmd game reset ${g.pkg}") } catch (_: Throwable) {} }
        toast("Profil ${g.name} dipulihkan ke default")
        renderDetail(); cpShow(cpSec)
    }

    private var coverPkg = ""
    private fun pickCover(pkg: String) {
        coverPkg = pkg
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_COVER)
        } catch (_: Throwable) { toast("Galeri tidak bisa dibuka") }
    }

    // ================================================================== Game Space Center

    private fun openCenter(sec: Int) {
        if (center != null) return
        val box = vbox().apply { setBackgroundColor(GsColor.BG); isClickable = true }
        val top = hbox().apply { setBackgroundColor(GsColor.PANEL2) }
        val back = FrameLayout(this).apply {
            background = ChamferDrawable(Color.parseColor("#FF34374A"), 0, 0f, dpf(22f), false)
            addView(ImageView(this@GameSpaceActivity).apply { setImageDrawable(CIcon(CIcon.BACK2, GsColor.TEXT)) }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
            setOnClickListener { closeCenter() }
        }
        top.addView(back, LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.MATCH_PARENT))
        top.addView(txt("Game Space Center", 20f, GsColor.TEXT), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(24) })
        box.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))

        val mid = hbox().apply { gravity = Gravity.TOP }
        val nav = vbox().apply { setBackgroundColor(Color.parseColor("#FF1A1B23")) }
        navItems.clear()
        SECTIONS.forEachIndexed { i, (label, kind) ->
            val it = hbox().apply {
                setPadding(dp(18), 0, dp(10), 0)
                addView(icon(kind, GsColor.TEXT, 20))
                addView(txt(label, 15.5f, GsColor.TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(14) })
                setOnClickListener { showSection(i) }
            }
            navItems.add(it)
            nav.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)))
        }
        val navScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(nav) }
        mid.addView(navScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.3f))
        val bodyScroll = ScrollView(this).apply { isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(24)) }
        val body = vbox().apply { setPadding(dp(26), dp(8), dp(26), dp(24)) }
        bodyScroll.addView(body)
        centerBody = body
        mid.addView(bodyScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.7f))
        box.addView(mid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        center = box
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        box.alpha = 0f; box.translationX = dpf(40f)
        box.animate().alpha(1f).translationX(0f).setDuration(220).start()
        showSection(sec)
    }

    private fun closeCenter() {
        val c = center ?: return
        center = null; centerBody = null
        c.animate().alpha(0f).translationX(dpf(40f)).setDuration(180).withEndAction { root.removeView(c) }.start()
        applyWallpaper(); refreshQuick()
    }

    private fun showSection(i: Int) {
        section = i
        navItems.forEachIndexed { k, v ->
            v.background = if (k == i) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#FF3A3D4E"), GsColor.RED)) else null
        }
        val b = centerBody ?: return
        b.removeAllViews()
        when (i) {
            0 -> secAchieve(b, BoosterStore.num(this, "gsRange", 0))
            1 -> secNetwork(b)
            2 -> secScreen(b)
            3 -> secDisturb(b)
            4 -> secMistouch(b)
            5 -> secPeriph(b)
            6 -> secLed(b)
            7 -> secWall(b)
            8 -> secAiControl(b)
            else -> secGeneral(b)
        }
        (b.parent as? ScrollView)?.scrollTo(0, 0)
    }

    // ---- komponen isi

    private fun header(b: LinearLayout, s: String) { b.addView(txt(s, 13.5f, GsColor.TEXT2), vlp(18)) }
    private fun note(b: LinearLayout, s: String) { b.addView(txt(s, 13f, GsColor.TEXT2).apply { setLineSpacing(0f, 1.25f) }, vlp(12)) }
    private fun line(b: LinearLayout) { b.addView(View(this).apply { setBackgroundColor(GsColor.LINE) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { topMargin = dp(12) }) }

    private fun switchRow(title: String, sub: String, on: Boolean, change: (Boolean) -> Unit): View {
        val r = hbox().apply { setPadding(0, dp(12), 0, dp(4)) }
        val c = vbox()
        c.addView(txt(title, 17f, GsColor.TEXT))
        if (sub.isNotEmpty()) c.addView(txt(sub, 13f, GsColor.TEXT2), vlp(4))
        r.addView(c, w1())
        r.addView(GsSwitch(this, on, change), LinearLayout.LayoutParams(dp(66), dp(32)).apply { leftMargin = dp(12) })
        return r
    }

    private fun flagRow(b: LinearLayout, title: String, sub: String, key: String, def: Boolean, after: ((Boolean) -> Unit)? = null) {
        b.addView(switchRow(title, sub, BoosterStore.flag(this, key, def)) { BoosterStore.putFlag(this, key, it); after?.invoke(it) })
        line(b)
    }

    private fun radioRow(b: LinearLayout, title: String, sub: String, on: Boolean, click: () -> Unit) {
        val r = hbox().apply { setPadding(0, dp(12), 0, dp(4)); setOnClickListener { click() } }
        val c = vbox()
        c.addView(txt(title, 17f, GsColor.TEXT))
        if (sub.isNotEmpty()) c.addView(txt(sub, 13f, GsColor.TEXT2), vlp(4))
        r.addView(c, w1())
        r.addView(ImageView(this).apply { setImageDrawable(CIcon(if (on) CIcon.RADIO_ON else CIcon.RADIO, if (on) GsColor.TEXT else GsColor.TEXT2)) },
            LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(12) })
        b.addView(r)
        line(b)
    }

    private fun btn(b: LinearLayout, label: String, click: () -> Unit) {
        b.addView(chip(label, false, click), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    }

    private fun startOfDay(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    // ---- bagian-bagian

    private fun secAchieve(b: LinearLayout, range: Int) {
        val head = hbox()
        head.addView(txt("Persentase (" + SimpleDateFormat("d MMM", Locale.forLanguageTag("id")).format(Date()) + ")", 17f, GsColor.TEXT), w1())
        val tg = hbox().apply { background = ChamferDrawable(GsColor.PANEL2, GsColor.LINE, dpf(1f), 0f, false); setPadding(dp(3), dp(3), dp(3), dp(3)) }
        listOf("Hari ini", "Minggu ini").forEachIndexed { i, l ->
            tg.addView(txt(l, 14f, if (i == range) GsColor.TEXT else GsColor.TEXT2).apply {
                setPadding(dp(14), dp(6), dp(14), dp(6))
                if (i == range) setBackgroundColor(Color.parseColor("#FF3A3D4E"))
                setOnClickListener { BoosterStore.putNum(this@GameSpaceActivity, "gsRange", i); showSection(0) }
            })
        }
        head.addView(tg)
        b.addView(head, vlp(10))
        val since = if (range == 0) startOfDay() else System.currentTimeMillis() - 7L * 24 * 3600_000L
        val plays = BoosterStore.plays(this).filter { it.ts >= since }
        val total = plays.sumOf { it.min }
        val row = hbox()
        val ring = RingView(this).apply { hours = total / 60; minutes = total % 60; frac = total / (if (range == 0) 240f else 1680f) }
        row.addView(ring, LinearLayout.LayoutParams(dp(230), dp(230)))
        val col = vbox().apply { setPadding(dp(24), 0, 0, 0) }
        col.addView(txt("Game teratas", 15f, GsColor.TEXT).apply { gravity = Gravity.CENTER })
        val by = plays.groupBy { it.pkg }.map { (_, v) -> v.first().name to v.sumOf { it.min } }.sortedByDescending { it.second }
        for (k in 0 until 4) {
            val e = by.getOrNull(k)
            val r = hbox()
            r.addView(View(this).apply { background = GradientDrawable().apply { cornerRadius = dpf(3f); setColor(DOTS[k]) } }, LinearLayout.LayoutParams(dp(16), dp(16)))
            val pct = if (e == null || total == 0) 0 else e.second * 100 / total
            r.addView(txt("$pct%", 16f, GsColor.TEXT), LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(14) })
            r.addView(txt(e?.first ?: "- -", 15f, GsColor.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, w1())
            col.addView(r, vlp(16))
        }
        row.addView(col, w1())
        b.addView(row, vlp(14))
        note(b, "Waktu tercatat saat sesi game berakhir (lewat tombol MULAI, Auto-Boost, atau bola Game Space).")
    }

    private fun secNetwork(b: LinearLayout) {
        flagRow(b, "Kunci Wi-Fi latensi rendah", "Mencegah Wi-Fi masuk mode hemat daya selama main (tergantung HP)", "gsWifiLock", false)
        header(b, "Jaringan saat ini")
        val st = txt("Jenis: ${BoosterEngine.netType(this)} • Ping: —", 16f, GsColor.TEXT)
        b.addView(st, vlp(8))
        btn(b, "Tes ping") {
            st.text = "Jenis: ${BoosterEngine.netType(this)} • Ping: mengukur…"
            io.execute {
                val p = BoosterEngine.ping()
                ui.post { st.text = "Jenis: ${BoosterEngine.netType(this)} • Ping: " + (p?.let { "$it ms" } ?: "gagal") }
            }
        }
        btn(b, "Pengaturan Wi-Fi") { openSys(Settings.ACTION_WIFI_SETTINGS, false) }
        note(b, "Proteksi perpindahan jaringan, data seluler siaga, dan prioritas lalu lintas per game butuh root, jadi tidak tersedia di aplikasi biasa.")
    }

    private fun secScreen(b: LinearLayout) {
        header(b, "Kecerahan & refresh rate")
        flagRow(b, "Kunci kecerahan", "Matikan kecerahan otomatis selama main (setelan semua game)", "gsLockBright", false) { if (it) needWrite() }
        flagRow(b, "Mode hemat layar", "Pakai 60 Hz untuk game yang profilnya 60 Hz; refresh rate profil game tetap diutamakan", "gsSaver60", false) { if (it) needWrite() }
        note(b, "Berlaku di sesi game berikutnya dan dikembalikan saat game ditutup. Butuh izin 'Ubah setelan sistem'; dukungan refresh rate tergantung HP.")
        header(b, "Mode pembaca FPS")
        radioRow(b, "Android (SurfaceFlinger)", "Membaca waktu frame dari SurfaceFlinger lewat ADB nirkabel", true) {}
        val adb = if (AdbHelper.connected) "ADB: terhubung ✓" else "ADB: belum terhubung (FPS tampil --)"
        b.addView(txt(adb, 14f, if (AdbHelper.connected) Color.parseColor("#FF3DFF7A") else GsColor.RED2, true), vlp(10))
        btn(b, "Hubungkan ADB") {
            toast("Menghubungkan ADB…")
            io.execute {
                val ok = AdbHelper.connect(this)
                ui.post { toast(if (ok) "ADB terhubung" else "ADB gagal: ${AdbHelper.lastError.take(100)}"); if (section == 2) showSection(2) }
            }
        }
        note(b, "Ini hanya cara mengukur FPS, bukan batas FPS game.")
    }

    private fun needWrite() {
        if (!BoosterEngine.canWriteSettings(this)) { toast("Izinkan 'Ubah setelan sistem' dulu"); openSys(Settings.ACTION_MANAGE_WRITE_SETTINGS, true) }
    }

    private fun secDisturb(b: LinearLayout) {
        val dnd = BoosterEngine.hasDnd(this); val ov = BoosterEngine.canOverlay(this)
        note(b, "Akses Jangan Ganggu: " + (if (dnd) "diberikan" else "belum") + ". Izin overlay: " + (if (ov) "diberikan" else "belum") + ".")
        val r = hbox()
        r.addView(chip("Akses Jangan Ganggu", false) { openSys(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, false) })
        r.addView(chip("Akses Overlay", false) { openSys(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(10) })
        b.addView(r, vlp(10))
        flagRow(b, "Jangan Ganggu", "Aktif di semua game selama main (memakai izin Jangan Ganggu Android)", "gsDnd", false) { if (it && !dnd) openSys(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, false) }
        flagRow(b, "Bola Game Space", "Bola mengambang di atas game: ketuk untuk panel cepat", "ball", true)
        note(b, "Blokir notifikasi heads-up sistem dan gestur tiga jari adalah fitur bawaan HP (butuh root/OEM). Atur di setelan HP bila tersedia.")
        btn(b, "Setelan gestur HP") { openSys(Settings.ACTION_SETTINGS, false) }
    }

    private fun secMistouch(b: LinearLayout) {
        flagRow(b, "Cegah sentuhan tak sengaja", "Perlindungan tepi: kurangi sentuhan telapak di sudut bawah layar", "gsMistouch", false) {
            if (it && !BoosterEngine.canOverlay(this)) openSys(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
            showSection(4)
        }
        val range = BoosterStore.num(this, "gsMistouchRange", 1)
        b.addView(MistouchPreview(this, range, BoosterStore.flag(this, "gsMistouch", false)), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190)).apply { topMargin = dp(14) })
        header(b, "Area yang dilindungi")
        listOf("Kecil" to "Sudut terlindungi paling kecil", "Sedang" to "Sudut terlindungi sedang", "Luas" to "Sudut terlindungi terbesar. Pastikan kontrol game tetap terjangkau").forEachIndexed { i, (t, s) ->
            radioRow(b, t, s, i == range) { BoosterStore.putNum(this, "gsMistouchRange", i); showSection(4) }
        }
        note(b, "Warna hanya tampil di pratinjau. Saat main, sudut yang dilindungi tidak terlihat dan menahan sentuhan; area lain tetap bisa disentuh.")
    }

    private fun secPeriph(b: LinearLayout) {
        flagRow(b, "Popup koneksi", "Tampilkan pesan kecil saat gamepad, joystick, mouse, atau keyboard tersambung ketika main", "gsPeriph", true)
        header(b, "Perangkat tersambung")
        var n = 0
        for (id in InputDevice.getDeviceIds()) {
            val d = InputDevice.getDevice(id) ?: continue
            if (d.isVirtual) continue
            if (Build.VERSION.SDK_INT >= 29 && !d.isExternal) continue
            val r = hbox().apply { setPadding(0, dp(12), 0, dp(4)) }
            r.addView(txt(d.name, 17f, GsColor.TEXT), w1())
            r.addView(txt("Tersambung", 14f, GsColor.TEXT2))
            b.addView(r); line(b); n++
        }
        if (n == 0) b.addView(txt("Belum ada perangkat eksternal.", 15f, GsColor.TEXT2), vlp(10))
        btn(b, "Pengaturan Bluetooth") { openSys(Settings.ACTION_BLUETOOTH_SETTINGS, false) }
        note(b, "Input ditangani Android dan game. Mode periferal khusus vendor dan key mapping tidak tersedia di sini.")
    }

    private fun secLed(b: LinearLayout) {
        flagRow(b, "Lampu Atmosfer Kompetitif", "Cahaya di tepi layar selama main", "gsLed", false) {
            if (it && !BoosterEngine.canOverlay(this)) openSys(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
        }
        val fx = BoosterStore.num(this, "gsLedFx", 0)
        val color = BoosterStore.num(this, "gsLedColor", 0)
        header(b, "Pilih efek lampu")
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val fr = hbox()
        EdgeLightView.EFFECTS.forEachIndexed { i, name ->
            val c = vbox().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener { BoosterStore.putNum(this@GameSpaceActivity, "gsLedFx", i); showSection(6) }
            }
            val tile = FrameLayout(this).apply {
                background = ChamferDrawable(Color.parseColor("#FF3A3D4E"), if (i == fx) GsColor.RED else 0, dpf(1.4f), dpf(10f), true)
                addView(View(this@GameSpaceActivity).apply { setBackgroundColor(if (i == fx) GsColor.RED else Color.parseColor("#FFB9BCC6")) },
                    FrameLayout.LayoutParams(dp(60), dp(4), Gravity.CENTER))
            }
            c.addView(tile, LinearLayout.LayoutParams(dp(96), dp(46)))
            c.addView(txt(name, 13.5f, if (i == fx) GsColor.TEXT else GsColor.TEXT2).apply { gravity = Gravity.CENTER }, vlp(8))
            c.addView(ImageView(this).apply { setImageDrawable(CIcon(if (i == fx) CIcon.RADIO_ON else CIcon.RADIO, GsColor.TEXT2)) }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { topMargin = dp(6) })
            fr.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(14) })
        }
        hs.addView(fr)
        b.addView(hs, vlp(10))
        header(b, "Pilih warna lampu")
        val cr = hbox()
        GsColor.LED.forEachIndexed { i, col ->
            val sw = FrameLayout(this).apply {
                background = GradientDrawable().apply { cornerRadius = dpf(8f); setColor(Color.parseColor("#FF2A2C38")); setStroke(dp(if (i == color) 3 else 1), if (i == color) Color.WHITE else GsColor.LINE) }
                val inner = View(this@GameSpaceActivity).apply {
                    background = if (i == 0) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.CYAN, Color.MAGENTA, Color.parseColor("#FFFF8A3D")))
                        .apply { cornerRadius = dpf(4f) } else GradientDrawable().apply { cornerRadius = dpf(4f); setColor(col) }
                }
                addView(inner, FrameLayout.LayoutParams(dp(30), dp(14), Gravity.CENTER))
                setOnClickListener { BoosterStore.putNum(this@GameSpaceActivity, "gsLedColor", i); showSection(6) }
            }
            cr.addView(sw, LinearLayout.LayoutParams(dp(48), dp(34)).apply { rightMargin = dp(8) })
        }
        b.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(cr) }, vlp(10))
        header(b, "Pratinjau")
        val pv = FrameLayout(this).apply { background = GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = dpf(14f) } }
        pv.addView(EdgeLightView(this, fx, color), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        b.addView(pv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(140)).apply { topMargin = dp(10) })
        note(b, "Lampu konsol di layar: tampilan saja, tidak menyentuh LED HP. Lampu LED fisik HP butuh root.")
    }

    private fun secWall(b: LinearLayout) {
        val cur = BoosterStore.num(this, "gsWall", 0)
        val grid = vbox()
        val tiles = ArrayList<View>()
        val gal = FrameLayout(this).apply {
            background = ChamferDrawable(Color.parseColor("#FF2A2C38"), if (cur == -1) GsColor.RED else GsColor.LINE, dpf(if (cur == -1) 2.4f else 1f), dpf(8f), true)
            val c = vbox().apply { gravity = Gravity.CENTER }
            c.addView(ImageView(this@GameSpaceActivity).apply { setImageDrawable(CIcon(CIcon.IMAGE, GsColor.TEXT)) }, LinearLayout.LayoutParams(dp(30), dp(30)))
            c.addView(txt("Galeri", 17f, GsColor.TEXT), vlp(8))
            addView(c, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnClickListener {
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_WALL)
                } catch (_: Throwable) { toast("Galeri tidak bisa dibuka") }
            }
        }
        tiles.add(gal)
        WallpaperView.NAMES.forEachIndexed { i, name ->
            val f = FrameLayout(this).apply {
                addView(WallpaperView(this@GameSpaceActivity, i), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(View(this@GameSpaceActivity).apply { background = ChamferDrawable(0, if (i == cur) GsColor.RED else GsColor.LINE, dpf(if (i == cur) 3f else 1f), dpf(8f), true) },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(txt(name, 15f, GsColor.TEXT), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(14), 0, 0, dp(10)) })
                setOnClickListener { BoosterStore.putNum(this@GameSpaceActivity, "gsWall", i); applyWallpaper(); showSection(7) }
            }
            tiles.add(f)
        }
        var row: LinearLayout? = null
        tiles.forEachIndexed { i, t ->
            if (i % 2 == 0) { val nr = hbox(); row = nr; grid.addView(nr, vlp(10)) }
            row?.addView(t, LinearLayout.LayoutParams(0, dp(120), 1f).apply { if (i % 2 == 0) rightMargin = dp(10) })
        }
        if (tiles.size % 2 == 1) row?.addView(View(this), LinearLayout.LayoutParams(0, dp(120), 1f))
        b.addView(grid)
        note(b, "Foto dari galeri dipakai sebagai latar lobi Game Space.")
        header(b, "Tampilan")
        flagRow(b, "Dasar hitam pekat (AMOLED)", "Latar hitam tanpa cahaya; pola wallpaper tetap tampil di atasnya", "gsAmoled", false) { applyWallpaper() }
        flagRow(b, "Partikel atmosfer", "Bara dan debu siber yang melayang", "gsParticles", true) { applyWallpaper() }
        flagRow(b, "Vignette pekat", "Menggelapkan tepi layar", "gsVignette", true) { applyWallpaper() }
        header(b, "Wallpaper mengambang")
        flagRow(b, "Wallpaper mengambang", "Objek dekorasi bergerak di layar lobi Game Space", "gsFloat", true) { applyWallpaper(); showSection(7) }
        val fk = BoosterStore.num(this, "gsFloatKind", 1)
        var frow: LinearLayout? = null
        FloatLayerView.KINDS.forEachIndexed { i, name ->
            if (i % 2 == 0) { val nr = hbox(); frow = nr; b.addView(nr, vlp(10)) }
            val on = i == fk
            val f = FrameLayout(this).apply {
                background = GradientDrawable().apply { cornerRadius = dpf(12f); setColor(Color.parseColor("#FF0E0F15")) }
                clipToOutline = true
                addView(FloatLayerView(this@GameSpaceActivity, false, false, i), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(View(this@GameSpaceActivity).apply { background = GradientDrawable().apply { cornerRadius = dpf(12f); setStroke(dp(if (on) 3 else 1), if (on) GsColor.RED else GsColor.LINE) } },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(txt(name, 16f, if (on) GsColor.RED2 else GsColor.TEXT, true), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(16), 0, 0, dp(12)) })
                setOnClickListener { BoosterStore.putNum(this@GameSpaceActivity, "gsFloatKind", i); BoosterStore.putFlag(this@GameSpaceActivity, "gsFloat", true); applyWallpaper(); showSection(7) }
            }
            frow?.addView(f, LinearLayout.LayoutParams(0, dp(130), 1f).apply { if (i % 2 == 0) rightMargin = dp(10) })
        }
        header(b, "Per aplikasi")
        val pr = hbox().apply { setPadding(0, dp(12), 0, dp(6)); setOnClickListener { games.getOrNull(sel)?.let { closeCenter(); cpSec = 0; openProfile(it) } ?: toast("Tambahkan game dulu") } }
        val pc = vbox()
        pc.addView(txt("Sampul latar khusus per game", 17f, GsColor.TEXT))
        pc.addView(txt("Beri setiap game foto sendiri (lewat Control Panel game → Atmosfer).", 13f, GsColor.TEXT2), vlp(4))
        pr.addView(pc, w1()); pr.addView(icon(CIcon.CHEV, GsColor.TEXT2, 18))
        b.addView(pr)
    }

    private fun secAiControl(b: LinearLayout) {
        note(b, "Pendamping AI saat main Free Fire / Mobile Legends: memantau interaksi layar dan mengingatkanmu bila tidak aktif. AI tidak mengirim input otomatis dan tidak mengubah game.")
        val on = AiControlService.running
        header(b, "Status AI: " + (if (on) "Active • ${AiControlService.stateLabel(AiControlService.state)}" else "Inactive") +
            " • interval ${AiControlStore.interval(this)} detik")
        b.addView(switchRow("AI Control Game", "Saklar utama fitur", AiControlStore.enabled(this)) {
            AiControlStore.setEnabled(this, it)
            if (!it) AiControlService.stop(this)
            ui.postDelayed({ if (section == 8) showSection(8) }, 400)
        })
        line(b)
        btn(b, "Buka panel AI Control Game") { startActivity(Intent(this, AiControlActivity::class.java)) }
    }

    private fun secGeneral(b: LinearLayout) {
        flagRow(b, "Animasi pembuka", "Putar animasi saat Game Space dibuka", "gsIntro", true)
        val hasVideo = resources.getIdentifier("game_space_intro", "raw", packageName) != 0
        note(b, if (hasVideo) "Video pembuka: game_space_intro.mp4 ✓" else
            "Video pembuka belum ada, jadi dipakai animasi bawaan. Untuk memakai video sendiri, taruh file di android/app/src/main/res/raw/game_space_intro.mp4 lalu build ulang.")
        btn(b, "Putar animasi sekarang") { closeCenter(); showIntro() }
        flagRow(b, "Mini HUD", "FPS, ping, suhu, RAM di layar saat main (bisa digeser)", "hud", false)
        flagRow(b, "Crosshair", "Titik bidik di tengah layar saat main", "cross", false)
        flagRow(b, "Auto-Boost & deteksi game", "Terapkan profil otomatis saat game dibuka (butuh izin Akses Penggunaan)", "auto", false) {
            if (it && !BoosterEngine.hasUsage(this)) openSys(Settings.ACTION_USAGE_ACCESS_SETTINGS, false)
            BoosterService.start(this)
        }
        btn(b, "Buka Game Booster lengkap") { startActivity(Intent(this, BoosterActivity::class.java)) }
    }
}

/** Pratinjau HP dengan sudut terlindungi (Anti Salah Sentuh). */
private class MistouchPreview(c: Context, private val range: Int, private val on: Boolean) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val r = RectF(4f, 4f, w - 4f, h - 4f)
        p.style = Paint.Style.FILL; p.color = Color.parseColor("#FF1F2A45")
        cv.drawRoundRect(r, 30f, 30f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = Color.parseColor("#FF8A90A6")
        cv.drawRoundRect(r, 30f, 30f, p)
        p.style = Paint.Style.FILL
        val s = h * floatArrayOf(0.22f, 0.32f, 0.44f)[range.coerceIn(0, 2)]
        p.color = if (on) Color.parseColor("#FFE0479A") else Color.parseColor("#66E0479A")
        val b = h - 8f
        cv.drawRect(8f, b - s * 1.4f, 8f + s * 0.35f, b, p); cv.drawRect(8f, b - s * 0.35f, 8f + s * 1.4f, b, p)
        cv.drawRect(w - 8f - s * 0.35f, b - s * 1.4f, w - 8f, b, p); cv.drawRect(w - 8f - s * 1.4f, b - s * 0.35f, w - 8f, b, p)
        p.color = Color.argb(40, 229, 23, 63)
        for (i in 0 until 7) { val x = w * 0.32f + i * w * 0.055f; cv.drawRect(x, h * (0.35f + (i % 3) * 0.06f), x + w * 0.025f, h * 0.65f, p) }
        p.color = GsColor.TEXT; p.textAlign = Paint.Align.CENTER; p.textSize = h * 0.09f
        cv.drawText(if (on) "Area sentuh terlindungi" else "Pratinjau • perlindungan mati", w / 2, h * 0.5f, p)
    }
}

/** Ikon garis untuk layar Game Space (kisi 24x24). */
class CIcon(private val kind: Int, private val color: Int) : Drawable() {
    companion object {
        const val TROPHY = 0; const val GLOBE = 1; const val SCREEN = 2; const val BELL_OFF = 3; const val BLOCK = 4; const val PAD = 5
        const val BULB = 6; const val IMAGE = 7; const val GEAR = 8; const val BACK = 9; const val PLUS = 10; const val LAYERS = 11
        const val CHEV = 12; const val NOTE = 13; const val HUD = 14; const val BALL = 15; const val HEX = 16; const val X = 17
        const val BACK2 = 18; const val RADIO = 19; const val RADIO_ON = 20; const val GAUGE = 21; const val CHIP = 22
        const val RESET = 23; const val CHECK = 24
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    override fun draw(c: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        if (s <= 0f) return
        c.save()
        c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f)
        c.scale(s, s)
        p.color = color; p.style = Paint.Style.STROKE
        fun path(vararg pts: Float, close: Boolean = false) {
            val pa = Path(); pa.moveTo(pts[0], pts[1])
            var i = 2
            while (i + 1 < pts.size) { pa.lineTo(pts[i], pts[i + 1]); i += 2 }
            if (close) pa.close()
            c.drawPath(pa, p)
        }
        when (kind) {
            TROPHY -> { path(7f, 4f, 17f, 4f, 17f, 10f); c.drawArc(RectF(7f, 4f, 17f, 14f), 0f, 180f, false, p); c.drawLine(7f, 4f, 7f, 9f, p)
                c.drawArc(RectF(3f, 5f, 8f, 10f), 90f, 180f, false, p); c.drawArc(RectF(16f, 5f, 21f, 10f), -90f, 180f, false, p)
                c.drawLine(12f, 14f, 12f, 18f, p); c.drawLine(8f, 20f, 16f, 20f, p) }
            GLOBE -> { c.drawCircle(12f, 12f, 9f, p); c.drawOval(RectF(8f, 3f, 16f, 21f), p); c.drawLine(3f, 12f, 21f, 12f, p) }
            SCREEN -> { c.drawRoundRect(RectF(3f, 5f, 21f, 16f), 1.5f, 1.5f, p); c.drawLine(9f, 20f, 15f, 20f, p); c.drawLine(12f, 16f, 12f, 20f, p) }
            BELL_OFF -> { path(6f, 17f, 6f, 11f); c.drawArc(RectF(6f, 5f, 18f, 17f), 180f, 180f, false, p); path(18f, 11f, 18f, 17f); c.drawLine(4f, 17f, 20f, 17f, p)
                c.drawLine(10f, 20f, 14f, 20f, p); c.drawLine(4f, 4f, 20f, 20f, p) }
            BLOCK -> { c.drawCircle(12f, 12f, 8.5f, p); c.drawLine(6f, 18f, 18f, 6f, p) }
            PAD -> { c.drawRoundRect(RectF(2.5f, 7f, 21.5f, 17f), 4f, 4f, p); c.drawLine(6f, 12f, 10f, 12f, p); c.drawLine(8f, 10f, 8f, 14f, p)
                c.drawCircle(15.5f, 11f, 0.8f, p); c.drawCircle(17.5f, 13f, 0.8f, p) }
            BULB -> { c.drawCircle(12f, 9.5f, 5.5f, p); path(10f, 15f, 10f, 18f, 14f, 18f, 14f, 15f); c.drawLine(10.5f, 21f, 13.5f, 21f, p) }
            IMAGE -> { c.drawRoundRect(RectF(3f, 4f, 21f, 20f), 2f, 2f, p); path(3f, 17f, 9f, 11f, 14f, 16f, 17f, 13f, 21f, 17f); c.drawCircle(16f, 8.5f, 1.5f, p) }
            GEAR -> { c.drawCircle(12f, 12f, 3f, p); c.drawCircle(12f, 12f, 7f, p)
                for (i in 0 until 8) { val a = Math.toRadians(i * 45.0); val ca = Math.cos(a).toFloat(); val sa = Math.sin(a).toFloat()
                    c.drawLine(12f + ca * 7f, 12f + sa * 7f, 12f + ca * 10f, 12f + sa * 10f, p) } }
            BACK -> path(15f, 4f, 7f, 12f, 15f, 20f)
            BACK2 -> { c.drawArc(RectF(6f, 5f, 20f, 19f), -90f, 180f, false, p); path(13f, 19f, 4f, 19f); path(13f, 5f, 5f, 5f); path(8f, 2f, 5f, 5f, 8f, 8f) }
            PLUS -> { c.drawRoundRect(RectF(5f, 3f, 17f, 21f), 2f, 2f, p); c.drawLine(15f, 15f, 21f, 15f, p); c.drawLine(18f, 12f, 18f, 18f, p) }
            LAYERS -> { path(12f, 3f, 21f, 8f, 12f, 13f, 3f, 8f, close = true); path(3f, 12f, 12f, 17f, 21f, 12f); path(3f, 16f, 12f, 21f, 21f, 16f) }
            CHEV -> path(9f, 5f, 16f, 12f, 9f, 19f)
            NOTE -> { c.drawLine(9f, 17f, 9f, 5.5f, p); c.drawLine(9f, 5.5f, 19f, 3.5f, p); c.drawLine(19f, 3.5f, 19f, 15f, p); c.drawCircle(7f, 17f, 2f, p); c.drawCircle(17f, 15f, 2f, p) }
            HUD -> { c.drawRoundRect(RectF(4f, 3f, 18f, 21f), 2f, 2f, p); c.drawLine(7.5f, 8f, 14.5f, 8f, p); c.drawLine(7.5f, 12f, 14.5f, 12f, p); c.drawLine(7.5f, 16f, 11f, 16f, p); path(17f, 16f, 21f, 12f) }
            BALL -> { c.drawRoundRect(RectF(3f, 5f, 21f, 19f), 2f, 2f, p); c.drawCircle(15.5f, 12f, 3f, p); p.style = Paint.Style.FILL; c.drawCircle(15.5f, 12f, 1f, p) }
            HEX -> { path(12f, 2.5f, 20.5f, 7.25f, 20.5f, 16.75f, 12f, 21.5f, 3.5f, 16.75f, 3.5f, 7.25f, close = true); c.drawCircle(12f, 12f, 3.2f, p) }
            X -> { c.drawLine(6f, 6f, 18f, 18f, p); c.drawLine(18f, 6f, 6f, 18f, p) }
            RADIO -> c.drawCircle(12f, 12f, 9f, p)
            RADIO_ON -> { c.drawCircle(12f, 12f, 9f, p); path(7.5f, 12f, 10.8f, 15.3f, 16.5f, 9f) }
            GAUGE -> { c.drawArc(RectF(3f, 4f, 21f, 22f), 150f, 240f, false, p); c.drawLine(12f, 13f, 16.5f, 8.5f, p); c.drawCircle(12f, 13f, 1.2f, p) }
            CHIP -> { c.drawRoundRect(RectF(6f, 6f, 18f, 18f), 2f, 2f, p); c.drawRect(RectF(9.5f, 9.5f, 14.5f, 14.5f), p)
                for (k in 0 until 3) { val o = 8.5f + k * 3.5f; c.drawLine(o, 2.5f, o, 6f, p); c.drawLine(o, 18f, o, 21.5f, p); c.drawLine(2.5f, o, 6f, o, p); c.drawLine(18f, o, 21.5f, o, p) } }
            RESET -> { c.drawArc(RectF(4f, 4f, 20f, 20f), -200f, 290f, false, p); path(3.5f, 5f, 4.2f, 9.5f, 8.6f, 8.6f) }
            CHECK -> path(5f, 12.5f, 10f, 17.5f, 19f, 7f)
        }
        c.restore()
    }

    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
