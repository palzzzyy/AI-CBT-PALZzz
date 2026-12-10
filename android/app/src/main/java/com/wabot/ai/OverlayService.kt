package com.wabot.ai

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.View.MeasureSpec
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.abs

class OverlayService : Service() {
    companion object {
        const val ACTION_SHOW = "com.wabot.ai.SHOW_ICON"
        const val ACTION_THEME = "com.wabot.ai.RETHEME"
        var running = false
        const val ACTION_PROJECTION = "com.wabot.ai.PROJECTION_RESULT"
        const val ACTION_STOP = "com.wabot.ai.STOP_OVERLAY"
        /** Lepaskan transmisi layar yang aktif (dipakai saat pengguna pindah ke mode ADB dari aplikasi). */
        const val ACTION_RELEASE = "com.wabot.ai.RELEASE_CAPTURE"
        private val MODES = arrayOf("GABUNGAN", "GROQ", "GEMINI", "OPENROUTER", "V5 KUSTOM")
        private val NEON get() = Ui.SECONDARY
        const val CAP_PROJECTION = "proj"
        const val CAP_ADB = "adb"
        /** Alasan gagal terakhir saat memotret layar (kosong bila tidak ada), untuk ditampilkan ke pengguna. */
        @Volatile var lastCapError: String = ""
        fun capFailText(): String =
            if (lastCapError.isBlank()) "Gagal mengambil layar, coba lagi." else "Gagal mengambil layar. $lastCapError"
        /** Metode tangkap layar yang dipilih pengguna (Store "cap_mode"). Bawaan: transmisi layar. */
        fun capMode(c: Context): String = if (Store.get(c, "cap_mode") == CAP_ADB) CAP_ADB else CAP_PROJECTION
    }

    /** ScrollView yang tingginya dibatasi, supaya menu panjang tetap muat di layar kecil. */
    private class MaxHeightScroll(c: Context, var maxH: Int) : ScrollView(c) {
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
        }
    }

    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }

    // jendela scan / inject (kotak hijau + tombol + jawaban)
    private var scanRoot: LinearLayout? = null
    private lateinit var scanLp: WindowManager.LayoutParams
    private lateinit var box: FrameLayout
    private lateinit var answerScroll: ScrollView
    private lateinit var answer: TextView
    private lateinit var scanBtn: TextView
    private lateinit var injectBtn: TextView
    private var scanAttached = false
    private var windowMode = 0 // 0 = mati, 1 = Scan, 2 = Auto Jawab (INJECT)

    // ikon bulat
    private var bubble: FrameLayout? = null
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private var bubbleHidden = false

    // menu
    private var menu: View? = null
    private var menuHeader: View? = null
    private var menuScroll: MaxHeightScroll? = null
    private lateinit var menuLp: WindowManager.LayoutParams
    private lateinit var tScan: ToggleSwitch
    private lateinit var tInject: ToggleSwitch
    private lateinit var tHide: ToggleSwitch
    private lateinit var modeText: TextView
    private lateinit var capText: TextView
    private lateinit var gsText: TextView
    private var menuOpen = false
    private var pendingHide = false

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vd: VirtualDisplay? = null
    private var projectionCallback: MediaProjection.Callback? = null
    // aksi scan yang menunggu izin tangkap layar: (lanjutkan, gagal)
    private var pending: Pair<() -> Unit, () -> Unit>? = null
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var auto: Automation
    private lateinit var gscan: GoogleScan

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Theme.load(this)
        when (intent?.action) {
            ACTION_THEME -> { if (bubble != null) retheme() else stopSelf(); return START_NOT_STICKY }
            ACTION_SHOW -> {
                if (bubble != null) {
                    bubbleHidden = false
                    bubble?.visibility = View.VISIBLE
                } else stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_RELEASE -> { if (bubble != null) stopProjection() else stopSelf(); return START_NOT_STICKY }
            ACTION_PROJECTION -> {
                if (bubble != null) onProjectionResult(intent) else stopSelf()
                return START_NOT_STICKY
            }
        }
        if (bubble != null) return START_NOT_STICKY

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("overlay", "Jendela mengambang", NotificationManager.IMPORTANCE_LOW))
        val n = Themed.notification(this, 2)
        // ikon mengambang TIDAK memakai transmisi layar
        goForeground(false)

        if (Auth.current(this) == null) { stopSelf(); return START_NOT_STICKY }
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }

        NetBinder.start(this, "overlay")
        Native.setConfig(Store.configJson(this))
        buildScanWindow()
        auto = Automation(this, wm, ui) { val (w, h, _) = screenSize(); Pair(w, h) }
        gscan = GoogleScan(this, wm, ui, ::grabBitmap)
        buildMenu()
        buildBubble()
        running = true
        Themed.toast(this, "Ketuk ikon bulat untuk membuka menu")
        return START_NOT_STICKY
    }

    private fun screenSize(): Triple<Int, Int, Int> {
        val dm = resources.displayMetrics
        val b = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds else null
        return Triple(b?.width() ?: dm.widthPixels, b?.height() ?: dm.heightPixels, dm.densityDpi)
    }

    // ------------------------------------------------- transmisi layar (hanya saat scan)

    private fun goForeground(capturing: Boolean) {
        val n = Themed.notification(this, 2)
        when {
            Build.VERSION.SDK_INT >= 34 -> startForeground(
                2, n,
                if (capturing) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
            Build.VERSION.SDK_INT >= 29 -> startForeground(
                2, n,
                if (capturing) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE
            )
            else -> startForeground(2, n)
        }
    }

    /** Jalankan aksi bila tangkap layar sudah aktif; kalau belum, minta izin dulu. */
    private fun withProjection(onFail: () -> Unit, action: () -> Unit) {
        if (reader != null) { action(); return }
        if (pending != null) return
        pending = Pair(action, onFail)
        try {
            startActivity(Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            pending = null
            onFail()
        }
    }

    private fun onProjectionResult(intent: Intent) {
        val p = pending
        pending = null
        val code = intent.getIntExtra("code", Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>("data")
        if (code != Activity.RESULT_OK || data == null) { p?.second?.invoke(); return }
        try {
            goForeground(true) // wajib sebelum getMediaProjection di Android 14+
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mpm.getMediaProjection(code, data)!!
            val cb = object : MediaProjection.Callback() {
                // diputus sistem (mis. perekam layar dimulai): ikon tetap ada
                override fun onStop() { stopProjection() }
            }
            mp.registerCallback(cb, ui)
            projection = mp
            projectionCallback = cb
            setupCapture()
            // tunggu dialog izin hilang dari layar sebelum memotret
            ui.postDelayed({ p?.first?.invoke() }, 700)
        } catch (_: Exception) {
            stopProjection()
            p?.second?.invoke()
        }
    }

    private fun releaseCapture() {
        val mp = projection
        projection = null
        projectionCallback?.let { mp?.unregisterCallback(it) }
        projectionCallback = null
        vd?.release(); vd = null
        reader?.close(); reader = null
        mp?.stop()
    }

    private fun stopProjection() {
        releaseCapture()
        if (running) goForeground(false)
    }

    private fun setupCapture() {
        val (w, h, dpi) = screenSize()
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        vd = projection!!.createVirtualDisplay(
            "scan", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, null
        )
    }

    // ------------------------------------------------- pilihan metode tangkap layar

    private fun useAdb() = capMode(this) == CAP_ADB

    private fun capLabel() = if (useAdb()) "ADB NIRKABEL" else "TRANSMISI"

    private fun setCapMode(m: String) {
        Store.put(this, "cap_mode" to m)
        capText.text = capLabel()
        if (m == CAP_ADB) {
            stopProjection() // lepaskan transmisi layar supaya perekam layar lain tidak terputus
            Themed.toast(this, "Mode ADB Nirkabel: tanpa transmisi layar. Memeriksa koneksi...")
            io.execute {
                val ok = AdbHelper.connect(this)
                ui.post {
                    if (ok) Themed.toast(this, "ADB terhubung. Scan tidak akan mengganggu rekam layar.")
                    else if (adbNeedsPairing()) {
                        Themed.toast(this, "ADB belum dipasangkan. " + pairHint())
                        openPairPanel()
                    } else {
                        // sudah pernah dipasangkan: jangan minta pairing lagi, cukup beri tahu penyebabnya
                        Themed.toast(this, "ADB sudah dipasangkan tapi belum tersambung: ${AdbHelper.lastError}")
                    }
                }
            }
        } else {
            Themed.toast(this, "Mode Transmisi Layar: izin diminta saat Scan pertama.")
        }
    }

    /** Panel pairing mengambang (PairService) + halaman Opsi Developer, langsung dari ikon bulat. */
    /** Pairing hanya diminta bila HP belum pernah dipasangkan atau izinnya dicabut. */
    private fun adbNeedsPairing() = !AdbHelper.isPaired(this) || AdbHelper.needsPairing

    private fun pairHint() =
        if (PairService.mode(this) == "notif") "Ketik kode pairing di notifikasi."
        else "Isi kode pairing di panel (bisa digeser)."

    private fun openPairPanel() {
        if (PairService.mode(this) == "overlay" && !Settings.canDrawOverlays(this)) return
        try {
            startForegroundService(Intent(this, PairService::class.java))
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        } catch (_: Exception) {}
    }

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    )

    // ------------------------------------------------------------ ikon bulat

    private fun buildBubble() {
        val size = dp(58)
        val inner = size - dp(8)
        val iv = ImageView(this).apply {
            setImageResource(R.drawable.bubble_icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, view.width / 2f * minOf(1f, Theme.cur.rf))
                }
            }
            clipToOutline = true
            layoutParams = FrameLayout.LayoutParams(inner - dp(6), inner - dp(6), Gravity.CENTER)
        }
        val b = FrameLayout(this).apply {
            background = Ui.round(this@OverlayService, Ui.CARD, 29, NEON, 2)
            elevation = Ui.dpf(this@OverlayService, 6f)
            addView(iv)
        }
        bubbleLp = overlayParams(size, size).apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(240) }

        b.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = bubbleLp.x; oy = bubbleLp.y; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - sx; val dy = e.rawY - sy
                        if (abs(dx) > dp(8) || abs(dy) > dp(8)) moved = true
                        if (moved) {
                            bubbleLp.x = ox + dx.toInt(); bubbleLp.y = oy + dy.toInt()
                            wm.updateViewLayout(b, bubbleLp)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) { if (menuOpen) closeMenu() else openMenu() }
                }
                return true
            }
        })
        bubble = b
        wm.addView(b, bubbleLp)
    }

    // ------------------------------------------------------------------ menu

    private fun buildMenu() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(this@OverlayService, Ui.BG, 28, Ui.PRIMARY, 2)
            setPadding(dp(18), dp(16), dp(18), dp(20))
        }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(View(this).apply {
            background = Ui.round(this@OverlayService, Ui.SECONDARY, 6)
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { rightMargin = dp(10) }
        })
        head.addView(Ui.text(this, "Dark Angel PALZzz AI", 16f, Ui.TEXT, true).apply {
            letterSpacing = 0.06f
            maxLines = 1
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(Ui.text(this, "✕", 18f, Ui.TEXT, true).apply {
            gravity = Gravity.CENTER
            background = Ui.round(this@OverlayService, Ui.CARD, 20, Ui.BORDER, 1)
            isClickable = true
            setOnClickListener { closeMenu() }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        panel.addView(head)

        panel.addView(Ui.text(this, "{ AI RUST }", 14f, Ui.SECONDARY, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.15f
            setPadding(0, dp(10), 0, dp(10))
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        panel.addView(View(this).apply { setBackgroundColor(Ui.PRIMARY) },
            LinearLayout.LayoutParams(Ui.MATCH, dp(2)))

        fun row(label: String, right: View, labelSp: Float = 17f): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.round(this@OverlayService, Ui.CARD, 22, Ui.BORDER, 1)
                setPadding(dp(18), 0, dp(18), 0)
                addView(Ui.text(this@OverlayService, label, labelSp, Ui.TEXT, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
                addView(right)
                layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(60)).apply { topMargin = dp(12) }
            }

        tScan = ToggleSwitch(this) { on -> setWindowMode(if (on) 1 else if (windowMode == 1) 0 else windowMode) }
        panel.addView(row("Scan AI PALZzz", tScan.also { it.layoutParams = LinearLayout.LayoutParams(dp(54), dp(30)) }))

        tInject = ToggleSwitch(this) { on -> setWindowMode(if (on) 2 else if (windowMode == 2) 0 else windowMode) }
        panel.addView(row("Auto Jawab (INJECT)", tInject.also { it.layoutParams = LinearLayout.LayoutParams(dp(54), dp(30)) }, 15f))

        val gsSel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun gsArrow(a: String, d: Int) = Ui.text(this, a, 22f, NEON, true).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener {
                val n = GoogleScan.VERSIONS.size
                val i = (GoogleScan.versionIdx(this@OverlayService) + d + n) % n
                Store.put(this@OverlayService, "gs_ver" to i.toString())
                gsText.text = GoogleScan.VERSIONS[i].first
            }
        }
        gsText = Ui.text(this, GoogleScan.VERSIONS[GoogleScan.versionIdx(this)].first, 12f, Ui.TEXT2, true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(96)
        }
        gsSel.addView(gsArrow("<", -1)); gsSel.addView(gsText); gsSel.addView(gsArrow(">", 1))
        panel.addView(row("Versi Scanning", gsSel, 15f))

        panel.addView(row("Scanning AI", Ui.text(this, "AKTIFKAN ▸", 13f, NEON, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            setOnClickListener {
                closeMenu()
                setWindowMode(0)
                gscan.startSelect()
            }
        }, 15f))

        val capSel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun capArrow(a: String) = Ui.text(this, a, 22f, NEON, true).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { setCapMode(if (capMode(this@OverlayService) == CAP_ADB) CAP_PROJECTION else CAP_ADB) }
        }
        capText = Ui.text(this, capLabel(), 12f, Ui.TEXT2, true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(96)
        }
        capSel.addView(capArrow("<")); capSel.addView(capText); capSel.addView(capArrow(">"))
        panel.addView(row("Tangkap Layar", capSel, 15f))

        panel.addView(row("Transmisi Layar", Ui.text(this, "MATIKAN ■", 13f, NEON, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            setOnClickListener {
                stopProjection()
                Themed.toast(this@OverlayService, "Transmisi layar mati. Rekam layar bisa dipakai.")
            }
        }, 15f))

        tHide = ToggleSwitch(this) { on -> pendingHide = on }
        panel.addView(row("Hide Icon", tHide.also { it.layoutParams = LinearLayout.LayoutParams(dp(54), dp(30)) }))

        panel.addView(row("Auto Klik & Shift", Ui.text(this, "BUKA ▸", 14f, NEON, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            setOnClickListener { closeMenu(); auto.open() }
        }, 15f))

        val sel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun arrow(s: String, d: Int) = Ui.text(this, s, 22f, NEON, true).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener {
                val i = (modeIdx() + d + MODES.size) % MODES.size
                Store.put(this@OverlayService, "ov_mode" to i.toString())
                modeText.text = MODES[i]
            }
        }
        modeText = Ui.text(this, MODES[modeIdx()], 13f, Ui.TEXT2, true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(96)
        }
        sel.addView(arrow("<", -1)); sel.addView(modeText); sel.addView(arrow(">", 1))
        panel.addView(row("MODE AI", sel, 15f))

        panel.addView(Ui.text(this, "EnteR>_", 22f, NEON, true).apply {
            gravity = Gravity.CENTER
            setShadowLayer(14f, 0f, 0f, NEON)
            background = Ui.ripple(this@OverlayService, Ui.round(this@OverlayService, Ui.BG, 29, NEON, 3), 29)
            isClickable = true
            setOnClickListener { applyEnter() }
            Ui.pressable(this)
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(58)).apply { topMargin = dp(18) }
        })

        // Judul (nama, ✕, { AI RUST }, garis) tetap di atas; isi menu di bawahnya bisa di-scroll.
        val header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        repeat(3) {
            val v = panel.getChildAt(0)
            panel.removeViewAt(0)
            header.addView(v)
        }
        val frame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = panel.background
            setPadding(dp(18), dp(16), dp(14), dp(10))
        }
        panel.background = null
        panel.setPadding(0, 0, dp(6), dp(12))
        val scroll = MaxHeightScroll(this, resources.displayMetrics.heightPixels).apply {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
            if (Build.VERSION.SDK_INT >= 29) {
                verticalScrollbarThumbDrawable = Ui.round(this@OverlayService, NEON, 3)
                verticalScrollbarTrackDrawable = Ui.round(this@OverlayService, Ui.tint(NEON, 0x22), 3)
            }
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(28))
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(panel)
        }
        frame.addView(header, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { rightMargin = dp(4) })
        frame.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        menuHeader = header
        menuScroll = scroll
        menu = frame
        menuLp = overlayParams(dp(320), Ui.WRAP).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(60) }
        Themed.blur(this, menuLp)
        fitMenu()
    }

    /** Ukuran layar sesuai orientasi saat ini (potret / lanskap). */
    private fun currentScreen(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            return Pair(b.width(), b.height())
        }
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
        return Pair(dm.widthPixels, dm.heightPixels)
    }

    /** Sesuaikan lebar, posisi, dan tinggi area scroll menu dengan layar sekarang, supaya menu tidak terpotong. */
    private fun fitMenu() {
        val header = menuHeader ?: return
        val scroll = menuScroll ?: return
        val (w, h) = currentScreen()
        val landscape = w > h
        menuLp.width = minOf(dp(if (landscape) 360 else 320), w - dp(32))
        menuLp.y = if (landscape) dp(10) else dp(60)
        header.measure(
            MeasureSpec.makeMeasureSpec((menuLp.width - dp(36)).coerceAtLeast(1), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        val bottomGap = if (landscape) dp(10) else dp(24)
        scroll.maxH = (h - menuLp.y - bottomGap - header.measuredHeight - dp(26)).coerceAtLeast(dp(120))
        scroll.requestLayout()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val m = menu ?: return
        fitMenu()
        if (menuOpen) try { wm.updateViewLayout(m, menuLp) } catch (_: Exception) {}
    }

    private fun modeIdx(): Int = (Store.get(this, "ov_mode").toIntOrNull() ?: 0).coerceIn(0, MODES.size - 1)

    private fun openMenu() {
        val m = menu ?: return
        if (menuOpen) return
        tScan.setOn(windowMode == 1, false)
        tInject.setOn(windowMode == 2, false)
        pendingHide = false
        tHide.setOn(false, false)
        modeText.text = MODES[modeIdx()]
        capText.text = capLabel()
        gsText.text = GoogleScan.VERSIONS[GoogleScan.versionIdx(this)].first
        fitMenu()
        wm.addView(m, menuLp)
        menuOpen = true
    }

    private fun closeMenu() {
        val m = menu ?: return
        if (!menuOpen) return
        try { wm.removeView(m) } catch (_: Exception) {}
        menuOpen = false
    }

    private fun applyEnter() {
        val hide = pendingHide
        closeMenu()
        if (hide) {
            bubbleHidden = true
            bubble?.visibility = View.GONE
            Themed.toast(this, "Ikon disembunyikan. Tampilkan lagi lewat tombol di notifikasi.")
        }
        pendingHide = false
    }

    // ------------------------------------------------- jendela scan / inject

    private fun setWindowMode(m: Int) {
        val r = scanRoot ?: return
        windowMode = m
        scanBtn.visibility = if (m == 2) View.GONE else View.VISIBLE
        injectBtn.visibility = if (m == 2) View.VISIBLE else View.GONE
        if (m == 0) {
            if (scanAttached) { try { wm.removeView(r) } catch (_: Exception) {}; scanAttached = false }
        } else if (!scanAttached) {
            wm.addView(r, scanLp); scanAttached = true
        } else {
            wm.updateViewLayout(r, scanLp)
        }
        if (menuOpen) {
            tScan.setOn(m == 1, false)
            tInject.setOn(m == 2, false)
        }
        if (m == 2) {
            showAnswer(
                if (AdbHelper.connected) "Auto Jawab siap. Sesuaikan kotak hijau dengan lebar soal, lalu tekan INJECT."
                else "Auto Jawab butuh ADB Nirkabel. Buka aplikasi > Auto Jawab > Pairing ADB, lalu Hubungkan."
            )
        }
    }

    private fun buildScanWindow() {
        val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scanRoot = r

        box = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(3), Color.parseColor("#22C55E"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(260), dp(150))
        }
        val handle = View(this).apply {
            setBackgroundColor(Color.parseColor("#22C55E"))
            layoutParams = FrameLayout.LayoutParams(dp(34), dp(34), Gravity.BOTTOM or Gravity.END)
        }
        box.addView(handle)
        r.addView(box)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.BG)
        }
        scanBtn = themedBtn("Scan") { scan() }
        injectBtn = themedBtn("INJECT") { doInject() }.apply { visibility = View.GONE }
        val closeBtn = themedBtn("Tutup") { setWindowMode(0) }
        bar.addView(scanBtn, LinearLayout.LayoutParams(0, dp(46), 1f))
        bar.addView(injectBtn, LinearLayout.LayoutParams(0, dp(46), 1f))
        bar.addView(closeBtn, LinearLayout.LayoutParams(0, dp(46), 1f))
        r.addView(bar)

        answer = TextView(this).apply {
            setTextColor(Ui.TEXT); typeface = Theme.cur.face(0); textSize = 14f; setPadding(dp(10), dp(8), dp(10), dp(8))
            setTextIsSelectable(true)
        }
        answerScroll = ScrollView(this).apply {
            background = Ui.round(this@OverlayService, Ui.CARD, 12, Ui.BORDER, 2)
            visibility = View.GONE
            addView(answer)
        }
        r.addView(answerScroll, LinearLayout.LayoutParams(dp(260), dp(220)))

        scanLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(24); y = dp(200) }

        // geser jendela
        box.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = scanLp.x; oy = scanLp.y }
                    MotionEvent.ACTION_MOVE -> {
                        scanLp.x = ox + (e.rawX - sx).toInt(); scanLp.y = oy + (e.rawY - sy).toInt()
                        wm.updateViewLayout(r, scanLp)
                    }
                }
                return true
            }
        })
        // perbesar/perkecil area scan
        handle.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var sw = 0; var sh = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; sw = box.width; sh = box.height }
                    MotionEvent.ACTION_MOVE -> {
                        val nw = maxOf(dp(120), sw + (e.rawX - sx).toInt())
                        val nh = maxOf(dp(80), sh + (e.rawY - sy).toInt())
                        box.layoutParams = LinearLayout.LayoutParams(nw, nh)
                        answerScroll.layoutParams = LinearLayout.LayoutParams(maxOf(nw, dp(240)), dp(220))
                        wm.updateViewLayout(r, scanLp)
                    }
                }
                return true
            }
        })
    }

    private fun showAnswer(t: String) {
        answer.text = t
        answerScroll.visibility = View.VISIBLE
        scanRoot?.let { if (scanAttached) wm.updateViewLayout(it, scanLp) }
    }

    private fun showAnswerSafe(t: String) { ui.post { showAnswer(t) } }

    /** Mode AI: GABUNGAN = semua key; selain itu hanya satu penyedia (V5 = AI kustom). */
    private fun <T> withMode(f: () -> T): T {
        val only = when (modeIdx()) {
            1 -> "groq"
            2 -> "gemini"
            3 -> "openrouter"
            4 -> "custom"
            else -> return f()
        }
        Native.setConfig(Store.configJson(this, only))
        try { return f() } finally { Native.setConfig(Store.configJson(this)) }
    }

    // ------------------------------------------------------- ambil gambar

    /** Sembunyikan jendela kita sesaat supaya tidak ikut terfoto; hasilnya fungsi untuk menampilkannya lagi. */
    private fun hideForShot(extra: List<View>): () -> Unit {
        val base: List<View> = listOfNotNull<View>(bubble, scanRoot.takeIf { scanAttached }, menu.takeIf { menuOpen })
        val hide = (base + extra).filter { it.visibility == View.VISIBLE }
        hide.forEach { it.visibility = View.INVISIBLE }
        return { hide.forEach { it.visibility = View.VISIBLE } }
    }

    /**
     * Ambil satu frame layar penuh sebagai Bitmap sesuai metode pilihan:
     * ADB nirkabel (tanpa transmisi layar) atau MediaProjection. [onFrame]/[onFail] selalu di thread UI.
     */
    private fun grabFrame(extraHide: List<View>, onFail: () -> Unit, onFrame: (Bitmap) -> Unit) {
        lastCapError = ""
        if (useAdb()) grabViaAdb(extraHide, onFail, onFrame)
        else withProjection(onFail) { grabViaProjection(extraHide, onFail, onFrame) }
    }

    private fun grabViaProjection(extraHide: List<View>, onFail: () -> Unit, onFrame: (Bitmap) -> Unit) {
        val restore = hideForShot(extraHide)
        fun attempt(n: Int) {
            val img = reader?.acquireLatestImage()
            if (img == null) {
                if (n < 4) { ui.postDelayed({ attempt(n + 1) }, 200); return }
                restore(); onFail(); return
            }
            val bmp: Bitmap? = try {
                val plane = img.planes[0]
                val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, img.height, Bitmap.Config.ARGB_8888)
                padded.copyPixelsFromBuffer(plane.buffer)
                Bitmap.createBitmap(padded, 0, 0, img.width, img.height)
            } catch (_: Throwable) { null } finally { img.close() }
            restore()
            if (bmp == null) onFail() else onFrame(bmp)
        }
        ui.postDelayed({ attempt(0) }, 350)
    }

    private fun grabViaAdb(extraHide: List<View>, onFail: () -> Unit, onFrame: (Bitmap) -> Unit) {
        fun fail(msg: String, needPair: Boolean) {
            // pesan ini ditampilkan oleh onFail (lewat capFailText); tidak ada toast terpisah supaya tidak tertimpa
            lastCapError = "ADB: $msg"
            if (needPair) openPairPanel()
            onFail()
        }
        io.execute {
            // sambungkan dulu selagi jendela masih terlihat (bisa makan beberapa detik)
            val ready = AdbHelper.ensure(this)
            if (!ready) {
                val needPair = adbNeedsPairing()
                ui.post {
                    fail(
                        if (needPair) "belum dipasangkan. " + pairHint()
                        else AdbHelper.lastError.ifBlank { "belum tersambung. Pastikan WiFi dan Debugging nirkabel menyala." },
                        needPair
                    )
                }
                return@execute
            }
            ui.post {
                val restore = hideForShot(extraHide)
                ui.postDelayed({
                    io.execute {
                        var bmp: Bitmap? = null
                        var err = ""
                        try { bmp = AdbHelper.screenshot(this) } catch (t: Throwable) { err = t.message ?: t.toString() }
                        ui.post {
                            restore()
                            val b = bmp
                            if (b != null) onFrame(b)
                            else fail(err.ifBlank { "gagal mengambil layar" }, false)
                        }
                    }
                }, 250)
            }
        }
    }

    /** Potong area layar [r] (koordinat layar) dari frame; aman bila resolusi frame beda dengan ukuran jendela. */
    private fun cropFrame(f: Bitmap, r: Rect): Bitmap {
        val (sw, sh, _) = screenSize()
        val kx = f.width.toFloat() / sw
        val ky = f.height.toFloat() / sh
        val l = (r.left * kx).toInt().coerceIn(0, f.width - 1)
        val t = (r.top * ky).toInt().coerceIn(0, f.height - 1)
        val cw = (r.width() * kx).toInt().coerceIn(1, f.width - l)
        val ch = (r.height() * ky).toInt().coerceIn(1, f.height - t)
        return Bitmap.createBitmap(f, l, t, cw, ch)
    }

    /** Foto area kotak hijau (JPEG + posisinya di layar). */
    private fun capture(onFail: () -> Unit, onDone: (ByteArray, Rect) -> Unit) {
        grabFrame(emptyList(), onFail) { frame ->
            val loc = IntArray(2)
            box.getLocationOnScreen(loc)
            val (sw, sh, _) = screenSize()
            val x = loc[0].coerceIn(0, sw - 1); val y = loc[1].coerceIn(0, sh - 1)
            val rect = Rect(x, y, (x + box.width).coerceIn(x + 1, sw), (y + box.height).coerceIn(y + 1, sh))
            val result: ByteArray = try {
                val raw = cropFrame(frame, rect)
                // kecilkan bila terlalu besar supaya semua AI penglihat mau menerimanya
                val maxSide = maxOf(raw.width, raw.height)
                val crop = if (maxSide > 1280) {
                    val sc = 1280f / maxSide
                    Bitmap.createScaledBitmap(raw, (raw.width * sc).toInt().coerceAtLeast(1), (raw.height * sc).toInt().coerceAtLeast(1), true)
                } else raw
                val bos = ByteArrayOutputStream()
                crop.compress(Bitmap.CompressFormat.JPEG, 90, bos)
                bos.toByteArray()
            } catch (_: Throwable) { onFail(); return@grabFrame }
            onDone(result, rect)
        }
    }

    /** Foto area layar sebagai Bitmap penuh-resolusi (untuk OCR). */
    private fun grabBitmap(rect: Rect, extraHide: List<View>, onFail: () -> Unit, onDone: (Bitmap) -> Unit) {
        grabFrame(extraHide, onFail) { frame ->
            val bmp = try { cropFrame(frame, rect) } catch (_: Throwable) { null }
            if (bmp == null) onFail() else onDone(bmp)
        }
    }

    private fun scan() {
        capture({ showAnswer(capFailText()) }) { jpeg, _ ->
            showAnswer("Memindai dan berpikir...")
            io.execute {
                val res = try { withMode { Native.askImage(jpeg) } } catch (t: Throwable) { "Error: ${t.message}" }
                showAnswerSafe(res)
            }
        }
    }

    // ------------------------------------------------- Auto Jawab (INJECT)

    private fun setTouchable(t: Boolean) {
        fun upd(v: View?, p: WindowManager.LayoutParams, attached: Boolean) {
            if (v == null || !attached) return
            p.flags = if (t) p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            try { wm.updateViewLayout(v, p) } catch (_: Exception) {}
        }
        upd(scanRoot, scanLp, scanAttached)
        upd(bubble, bubbleLp, bubble != null)
        upd(menu, menuLp, menuOpen)
    }

    private fun ensureAdb(): Boolean {
        return AdbHelper.connect(this)
    }

    private fun setClipboard(text: String) {
        val latch = CountDownLatch(1)
        ui.post {
            try {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("jawaban", text))
            } finally { latch.countDown() }
        }
        latch.await()
    }

    private fun mapX(rect: Rect, n: Double): Int = rect.left + (n / 1000.0 * rect.width()).toInt()
    private fun mapY(rect: Rect, n: Double): Int = rect.top + (n / 1000.0 * rect.height()).toInt()

    private fun doInject() {
        capture({ showAnswer(capFailText()) }) { jpeg, rect ->
            showAnswer("Menganalisis soal...")
            io.execute {
                val raw = try { withMode { Native.askInject(jpeg) } } catch (t: Throwable) {
                    "{\"type\":\"error\",\"msg\":\"${t.message}\"}"
                }
                val j = try { JSONObject(raw) } catch (_: Exception) { null }
                if (j == null) { showAnswerSafe("Respons tidak dikenali:\n$raw"); return@execute }
                when (j.optString("type")) {
                    "pg" -> {
                        val letter = j.optString("letter")
                        val x = mapX(rect, j.optDouble("x")); val y = mapY(rect, j.optDouble("y"))
                        showAnswerSafe("Jawaban: $letter\nMengetuk opsi...")
                        if (!ensureAdb()) { showAnswerSafe("Jawaban: $letter\n\nADB belum terhubung. Buka aplikasi > Auto Jawab > Pairing ADB / Hubungkan ADB."); return@execute }
                        runInjected {
                            AdbHelper.exec(this, "input tap $x $y")
                        }
                        showAnswerSafe("Jawaban: $letter (sudah diketuk)")
                    }
                    "essay" -> {
                        val text = j.optString("text")
                        showAnswerSafe("Mengisi esai...\n\n$text")
                        if (!ensureAdb()) { showAnswerSafe("ADB belum terhubung. Buka aplikasi > Auto Jawab > Pairing ADB / Hubungkan ADB.\n\nJawaban:\n$text"); return@execute }
                        setClipboard(text)
                        runInjected {
                            if (j.has("fx") && j.has("fy")) {
                                AdbHelper.exec(this, "input tap ${mapX(rect, j.optDouble("fx"))} ${mapY(rect, j.optDouble("fy"))}")
                                Thread.sleep(600)
                            }
                            AdbHelper.exec(this, "input keyevent 279") // KEYCODE_PASTE
                        }
                        showAnswerSafe("Esai sudah ditempel\n\n$text")
                    }
                    else -> showAnswerSafe(j.optString("msg").takeIf { it.isNotEmpty() } ?: "Respons tidak dikenali:\n$raw")
                }
            }
        }
    }

    /** Jalankan aksi ADB saat semua jendela kita tidak bisa disentuh, supaya ketukan tembus ke aplikasi di bawahnya. */
    private fun runInjected(block: () -> Unit) {
        ui.post { setTouchable(false) }
        Thread.sleep(250)
        try { block() } finally { ui.post { setTouchable(true) } }
    }

    private fun themedBtn(label: String, onClick: () -> Unit): TextView =
        Ui.button(this, label, Ui.round(this, Ui.CARD, 12, Ui.BORDER, 1), Ui.TEXT, heightDp = 46, onClick = onClick)

    /** Bangun ulang semua jendela mengambang dengan tema baru; tangkap layar yang aktif tetap dipakai. */
    private fun retheme() {
        val x = bubbleLp.x; val y = bubbleLp.y
        gscan.closeAll()
        closeMenu()
        setWindowMode(0)
        auto.destroy()
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        buildScanWindow()
        auto = Automation(this, wm, ui) { val (w, h, _) = screenSize(); Pair(w, h) }
        buildMenu()
        buildBubble()
        bubbleLp.x = x; bubbleLp.y = y
        bubble?.let { wm.updateViewLayout(it, bubbleLp); if (bubbleHidden) it.visibility = View.GONE }
    }

    /** Aplikasi digeser dari daftar "baru dibuka": ikon ikut hilang. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (rootIntent?.component?.className != ProjectionActivity::class.java.name) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        if (::auto.isInitialized) auto.destroy()
        if (::gscan.isInitialized) gscan.destroy()
        if (scanAttached) try { wm.removeView(scanRoot) } catch (_: Exception) {}
        if (menuOpen) try { wm.removeView(menu) } catch (_: Exception) {}
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubble = null
        scanAttached = false; menuOpen = false
        pending = null
        ui.removeCallbacksAndMessages(null)
        releaseCapture()
        io.shutdownNow()
        NetBinder.stop(this, "overlay")
        super.onDestroy()
    }
}
