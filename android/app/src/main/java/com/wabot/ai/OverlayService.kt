package com.wabot.ai

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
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
import java.util.concurrent.Executors
import kotlin.math.abs

class OverlayService : Service() {
    companion object {
        const val ACTION_SHOW = "com.wabot.ai.SHOW_ICON"
        const val ACTION_STOP = "com.wabot.ai.STOP_OVERLAY"
        private val MODES = arrayOf("GABUNGAN", "GROQ", "GEMINI", "OPENROUTER")
        private val NEON = Color.parseColor("#00B8FF")
    }

    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }

    // jendela scan (kotak hijau + tombol + jawaban)
    private var scanRoot: LinearLayout? = null
    private lateinit var scanLp: WindowManager.LayoutParams
    private lateinit var box: FrameLayout
    private lateinit var answerScroll: ScrollView
    private lateinit var answer: TextView
    private var scanAttached = false

    // ikon bulat
    private var bubble: FrameLayout? = null
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private var bubbleHidden = false

    // menu
    private var menu: LinearLayout? = null
    private lateinit var menuLp: WindowManager.LayoutParams
    private lateinit var tScan: ToggleSwitch
    private lateinit var tHide: ToggleSwitch
    private lateinit var modeText: TextView
    private var menuOpen = false
    private var pendingHide = false

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vd: VirtualDisplay? = null
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW -> {
                if (bubble != null) {
                    bubbleHidden = false
                    bubble?.visibility = View.VISIBLE
                } else stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
        }
        if (bubble != null) return START_NOT_STICKY

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("overlay", "Jendela mengambang", NotificationManager.IMPORTANCE_LOW))
        fun act(a: String, code: Int) = PendingIntent.getService(
            this, code, Intent(this, OverlayService::class.java).setAction(a),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = Notification.Builder(this, "overlay")
            .setContentTitle("AI PALZzz aktif")
            .setContentText("Ketuk ikon bulat untuk membuka menu")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_view), "Tampilkan ikon", act(ACTION_SHOW, 1)).build())
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Berhenti", act(ACTION_STOP, 2)).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(2, n)

        if (Auth.current(this) == null) { stopSelf(); return START_NOT_STICKY }
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        if (code != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }

        NetBinder.start(this, "overlay")
        Native.setConfig(Store.configJson(this))
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data).also {
            it.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { ui.post { stopSelf() } }
            }, ui)
        }
        setupCapture()
        buildScanWindow()
        buildMenu()
        buildBubble()
        Toast.makeText(this, "Ketuk ikon bulat untuk membuka menu", Toast.LENGTH_LONG).show()
        return START_NOT_STICKY
    }

    private fun screenSize(): Triple<Int, Int, Int> {
        val dm = resources.displayMetrics
        val b = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds else null
        return Triple(b?.width() ?: dm.widthPixels, b?.height() ?: dm.heightPixels, dm.densityDpi)
    }

    private fun setupCapture() {
        val (w, h, dpi) = screenSize()
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        vd = projection!!.createVirtualDisplay(
            "scan", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, null
        )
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
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
            layoutParams = FrameLayout.LayoutParams(inner, inner, Gravity.CENTER)
        }
        val b = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#05080F"))
                setStroke(dp(2), NEON)
            }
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
            background = Ui.round(this@OverlayService, Color.parseColor("#05080F"), 28, Color.parseColor("#1D4ED8"), 2)
            setPadding(dp(18), dp(16), dp(18), dp(20))
        }

        // judul + tombol X
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(View(this).apply {
            background = Ui.round(this@OverlayService, Color.parseColor("#00D4FF"), 6)
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { rightMargin = dp(10) }
        })
        head.addView(Ui.text(this, "AI CBT PALZzz V2.0", 16f, Color.WHITE, true).apply {
            letterSpacing = 0.06f
            maxLines = 1
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(Ui.text(this, "✕", 18f, Color.parseColor("#D1D5DB"), true).apply {
            gravity = Gravity.CENTER
            background = Ui.round(this@OverlayService, Color.parseColor("#111522"), 20, Color.parseColor("#262B3B"), 1)
            isClickable = true
            setOnClickListener { closeMenu() }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        panel.addView(head)

        panel.addView(Ui.text(this, "{ AI RUST 🤖 }", 14f, Color.parseColor("#93C5FD"), true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.15f
            setPadding(0, dp(10), 0, dp(10))
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        panel.addView(View(this).apply { setBackgroundColor(Color.parseColor("#1D4ED8")) },
            LinearLayout.LayoutParams(Ui.MATCH, dp(2)))

        fun row(label: String, right: View, labelSp: Float = 17f): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.round(this@OverlayService, Color.parseColor("#0F121C"), 22, Color.parseColor("#1C2130"), 1)
                setPadding(dp(18), 0, dp(18), 0)
                addView(Ui.text(this@OverlayService, label, labelSp, Color.WHITE, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
                addView(right)
                layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(60)).apply { topMargin = dp(12) }
            }

        tScan = ToggleSwitch(this) { on -> setScan(on) }
        panel.addView(row("Scan AI PALZzz", tScan.also { it.layoutParams = LinearLayout.LayoutParams(dp(54), dp(30)) }))

        tHide = ToggleSwitch(this) { on -> pendingHide = on }
        panel.addView(row("Hide Icon", tHide.also { it.layoutParams = LinearLayout.LayoutParams(dp(54), dp(30)) }))

        // pilihan AI untuk scan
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
        modeText = Ui.text(this, MODES[modeIdx()], 13f, Color.parseColor("#9CA3AF"), true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(96)
        }
        sel.addView(arrow("<", -1)); sel.addView(modeText); sel.addView(arrow(">", 1))
        panel.addView(row("MODE AI", sel, 15f))

        // tombol Enter
        panel.addView(Ui.text(this, "EnteR>_", 22f, NEON, true).apply {
            gravity = Gravity.CENTER
            setShadowLayer(14f, 0f, 0f, NEON)
            background = Ui.ripple(this@OverlayService, Ui.round(this@OverlayService, Color.parseColor("#050A14"), 29, NEON, 3), 29)
            isClickable = true
            setOnClickListener { applyEnter() }
            Ui.pressable(this)
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(58)).apply { topMargin = dp(18) }
        })

        menu = panel
        val menuW = minOf(dp(320), resources.displayMetrics.widthPixels - dp(32))
        menuLp = overlayParams(menuW, Ui.WRAP).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(80) }
    }

    private fun modeIdx(): Int = (Store.get(this, "ov_mode").toIntOrNull() ?: 0).coerceIn(0, MODES.size - 1)

    private fun openMenu() {
        val m = menu ?: return
        if (menuOpen) return
        tScan.setOn(scanAttached, false)
        pendingHide = false
        tHide.setOn(false, false)
        modeText.text = MODES[modeIdx()]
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
            Toast.makeText(this, "Ikon disembunyikan. Tampilkan lagi lewat tombol di notifikasi.", Toast.LENGTH_LONG).show()
        }
        pendingHide = false
    }

    // ----------------------------------------------------------- jendela scan

    private fun setScan(on: Boolean) {
        val r = scanRoot ?: return
        if (on && !scanAttached) {
            wm.addView(r, scanLp); scanAttached = true
        } else if (!on && scanAttached) {
            try { wm.removeView(r) } catch (_: Exception) {}
            scanAttached = false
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
            setBackgroundColor(Color.parseColor("#CC101418"))
        }
        val scanBtn = Button(this).apply { text = "Scan"; setOnClickListener { scan() } }
        val closeBtn = Button(this).apply { text = "Tutup"; setOnClickListener { setScan(false) } }
        bar.addView(scanBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(closeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(bar)

        answer = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; setPadding(dp(10), dp(8), dp(10), dp(8))
            setTextIsSelectable(true)
        }
        answerScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#E6101418"))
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

    /** Mode AI untuk scan: GABUNGAN = semua key; selain itu hanya satu penyedia. */
    private fun <T> withMode(f: () -> T): T {
        val idx = modeIdx()
        if (idx == 0) return f()
        val (slot, name) = when (idx) {
            1 -> "k1" to "groq"
            2 -> "k2" to "gemini"
            else -> "k4" to "openrouter"
        }
        val j = JSONObject().put("groq", "").put("gemini", "").put("cohere", "").put("openrouter", "")
            .put(name, Store.get(this, slot))
        Native.setConfig(j.toString())
        try { return f() } finally { Native.setConfig(Store.configJson(this)) }
    }

    private fun scan() {
        val r = scanRoot ?: return
        val loc = IntArray(2)
        box.getLocationOnScreen(loc)
        val x = loc[0]; val y = loc[1]; val w = box.width; val h = box.height

        // sembunyikan semua elemen kita supaya tidak ikut terfoto
        r.visibility = View.INVISIBLE
        val bubbleWasVisible = bubble?.visibility == View.VISIBLE
        if (bubbleWasVisible) bubble?.visibility = View.INVISIBLE
        if (menuOpen) menu?.visibility = View.INVISIBLE

        ui.postDelayed({
            val img = reader?.acquireLatestImage()
            r.visibility = View.VISIBLE
            if (bubbleWasVisible) bubble?.visibility = View.VISIBLE
            menu?.visibility = View.VISIBLE
            if (img == null) { showAnswer("Gagal mengambil layar, coba lagi."); return@postDelayed }
            val jpeg: ByteArray
            try {
                val plane = img.planes[0]
                val bmp = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, img.height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val cx = x.coerceIn(0, img.width - 1); val cy = y.coerceIn(0, img.height - 1)
                val cw = w.coerceAtMost(img.width - cx).coerceAtLeast(1)
                val ch = h.coerceAtMost(img.height - cy).coerceAtLeast(1)
                val crop = Bitmap.createBitmap(bmp, cx, cy, cw, ch)
                val bos = ByteArrayOutputStream()
                crop.compress(Bitmap.CompressFormat.JPEG, 90, bos)
                jpeg = bos.toByteArray()
            } finally { img.close() }

            showAnswer("Memindai dan berpikir...")
            io.execute {
                val res = try { withMode { Native.askImage(jpeg) } } catch (t: Throwable) { "Error: ${t.message}" }
                ui.post { showAnswer(res) }
            }
        }, 300)
    }

    override fun onDestroy() {
        if (scanAttached) try { wm.removeView(scanRoot) } catch (_: Exception) {}
        if (menuOpen) try { wm.removeView(menu) } catch (_: Exception) {}
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubble = null
        scanAttached = false; menuOpen = false
        vd?.release(); reader?.close(); projection?.stop()
        io.shutdownNow()
        NetBinder.stop(this, "overlay")
        super.onDestroy()
    }
}
