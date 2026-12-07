package com.wabot.ai

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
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
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private var root: LinearLayout? = null
    private lateinit var box: FrameLayout
    private lateinit var bar: LinearLayout
    private lateinit var answerScroll: ScrollView
    private lateinit var answer: TextView

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vd: VirtualDisplay? = null
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (root != null) return START_NOT_STICKY
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("overlay", "Jendela mengambang", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, "overlay")
            .setContentTitle("Jendela scan aktif")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(2, n)

        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        if (code != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }

        Native.setConfig(Store.configJson(this))
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data).also {
            it.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { ui.post { stopSelf() } }
            }, ui)
        }
        setupCapture()
        buildOverlay()
        return START_NOT_STICKY
    }

    private fun screenSize(): Triple<Int, Int, Int> {
        val dm = resources.displayMetrics
        val b = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds else null
        return Triple(b?.width() ?: dm.widthPixels, b?.height() ?: dm.heightPixels, dm.densityDpi)
    }

    private fun setupCapture() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (w, h, dpi) = screenSize()
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        vd = projection!!.createVirtualDisplay(
            "scan", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, null
        )
    }

    private fun buildOverlay() {
        val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root = r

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

        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#CC101418"))
        }
        val scanBtn = Button(this).apply { text = "Scan"; setOnClickListener { scan() } }
        val closeBtn = Button(this).apply { text = "Tutup"; setOnClickListener { stopSelf() } }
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

        lp = WindowManager.LayoutParams(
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
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt()
                        wm.updateViewLayout(r, lp)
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
                        wm.updateViewLayout(r, lp)
                    }
                }
                return true
            }
        })

        wm.addView(r, lp)
    }

    private fun showAnswer(t: String) {
        answer.text = t
        answerScroll.visibility = View.VISIBLE
        root?.let { wm.updateViewLayout(it, lp) }
    }

    private fun scan() {
        val r = root ?: return
        val loc = IntArray(2)
        box.getLocationOnScreen(loc)
        val x = loc[0]; val y = loc[1]; val w = box.width; val h = box.height

        r.visibility = View.INVISIBLE // supaya bingkai & jawaban tidak ikut terfoto
        ui.postDelayed({
            val img = reader?.acquireLatestImage()
            r.visibility = View.VISIBLE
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
                val res = try { Native.askImage(jpeg) } catch (t: Throwable) { "Error: ${t.message}" }
                ui.post { showAnswer(res) }
            }
        }, 300)
    }

    override fun onDestroy() {
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
        vd?.release(); reader?.close(); projection?.stop()
        io.shutdownNow()
        super.onDestroy()
    }
}
