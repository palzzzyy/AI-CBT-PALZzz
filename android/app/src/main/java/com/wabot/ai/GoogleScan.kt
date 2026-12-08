package com.wabot.ai

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.net.URLEncoder

/**
 * Fitur "Scanning Google AI".
 *
 * 1. startSelect()  -> kotak area (4 titik biru) muncul di atas aplikasi lain, bisa digeser & diubah ukurannya.
 * 2. Tombol ✓       -> area difoto (lewat [grab]), teks dibaca on-device (ML Kit OCR).
 * 3. Jendela mengambang "Google AI Mode" terbuka dan langsung menanyakan teks tersebut.
 */
class GoogleScan(
    private val ctx: Context,
    private val wm: WindowManager,
    private val ui: Handler,
    /** (area layar, view yang harus disembunyikan sesaat, gagal, selesai) */
    private val grab: (Rect, List<View>, () -> Unit, (Bitmap) -> Unit) -> Unit
) {
    companion object {
        /** (label di menu, judul jendela) — urutan = V1..V4. Simpan pilihan di Store "gs_ver". */
        val VERSIONS = listOf(
            "V1 GOOGLE" to "Google AI Mode",
            "V2 CHATGPT" to "ChatGPT",
            "V3 GEMINI" to "Gemini",
            "V4 CLAUDE" to "Claude"
        )
        fun versionIdx(c: Context): Int =
            (Store.get(c, "gs_ver").toIntOrNull() ?: 0).coerceIn(0, VERSIONS.size - 1)

        /** Isi kotak chat lalu tekan kirim. Mencoba berulang sampai halaman SPA siap (maks ±20 dtk). */
        private fun fillScript(text: String): String = """
(function(text){
  var tries=0, filled=false, sent=false;
  function editor(){
    return document.querySelector('rich-textarea .ql-editor, div.ql-editor[contenteditable="true"], #prompt-textarea, div[contenteditable="true"], textarea');
  }
  function getText(el){ return (el.value!==undefined && el.tagName==='TEXTAREA') ? el.value : (el.innerText||''); }
  function fill(el){
    el.focus();
    if(el.tagName==='TEXTAREA'){
      var set=Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set;
      set.call(el,text); el.dispatchEvent(new Event('input',{bubbles:true}));
    } else {
      document.execCommand('selectAll',false,null);
      document.execCommand('insertText',false,text);
      if(!getText(el).trim()){
        el.textContent=text;
        el.dispatchEvent(new InputEvent('input',{bubbles:true,data:text,inputType:'insertText'}));
      }
    }
  }
  function sendBtn(){
    return document.querySelector('button[data-testid="send-button"], button[aria-label*="Send" i], button[aria-label*="Kirim" i], button[aria-label*="Submit" i], button.send-button');
  }
  var t=setInterval(function(){
    tries++;
    if(tries>40||sent){clearInterval(t);return;}
    var el=editor(); if(!el) return;
    if(!filled){
      if(getText(el).trim().length===0) fill(el);
      filled=true; return;
    }
    var b=sendBtn();
    if(b && !b.disabled){ b.click(); sent=true; clearInterval(t); return; }
    if(tries>12){
      ['keydown','keypress','keyup'].forEach(function(n){
        el.dispatchEvent(new KeyboardEvent(n,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));
      });
    }
  },500);
})(""" + org.json.JSONObject.quote(text) + """);
"""
    }

    private fun dp(v: Int) = Ui.dp(ctx, v)

    private var titleView: TextView? = null
    private var pendingText: String? = null
    private var pendingHost: String? = null
    private var statusView: TextView? = null
    private var lastUrl: String? = null
    private var lastConsoleErr = ""

    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    // ---------------------------------------------------------- pemilih area
    private var selRoot: FrameLayout? = null
    private var selView: SelectView? = null
    private var savedRect: RectF? = null
    private var busy = false

    // ------------------------------------------------- jendela Google AI Mode
    private var win: Panel? = null
    private var winLp: WindowManager.LayoutParams? = null
    private var web: WebView? = null
    private var webHolder: FrameLayout? = null

    val isSelecting get() = selRoot != null

    fun startSelect() {
        if (selRoot != null) return
        busy = false
        val sv = SelectView(ctx)
        val root = FrameLayout(ctx)
        root.addView(sv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        // petunjuk singkat di atas
        root.addView(
            TextView(ctx).apply {
                text = "Geser kotak, tarik titik biru, lalu tekan ✓"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CC1C2030")); cornerRadius = dp(16).toFloat()
                }
            },
            FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(56) }
        )

        // tombol ✕ (batal) dan ✓ (scan)
        fun roundBtn(label: String, color: String, onClick: () -> Unit) = TextView(ctx).apply {
            text = label
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = dp(12).toFloat() }
            isClickable = true
            setOnClickListener { onClick() }
            Ui.pressable(this)
        }
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GradientDrawable().apply { setColor(Color.parseColor("#1C2030")); cornerRadius = dp(18).toFloat() }
        }
        bar.addView(roundBtn("✕", "#E63946") { closeSelect() },
            LinearLayout.LayoutParams(dp(58), dp(54)).apply { rightMargin = dp(4) })
        bar.addView(roundBtn("✓", "#1FAF72") { confirm() }, LinearLayout.LayoutParams(dp(58), dp(54)))
        root.addView(bar, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(96)
        })

        val lp = WindowManager.LayoutParams(
            Ui.MATCH, Ui.MATCH, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        selView = sv
        selRoot = root
        try { wm.addView(root, lp) } catch (_: Exception) { selRoot = null; selView = null }
    }

    fun closeSelect() {
        selView?.let { savedRect = RectF(it.r) }
        selRoot?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        selRoot = null
        selView = null
    }

    private fun confirm() {
        val sv = selView ?: return
        val root = selRoot ?: return
        if (busy) return
        busy = true
        val loc = IntArray(2)
        sv.getLocationOnScreen(loc)
        val rect = Rect(
            (loc[0] + sv.r.left).toInt(), (loc[1] + sv.r.top).toInt(),
            (loc[0] + sv.r.right).toInt(), (loc[1] + sv.r.bottom).toInt()
        )
        grab(rect, listOfNotNull<View>(root, win),
            {
                busy = false
                Themed.toast(ctx, "Gagal mengambil layar, coba lagi.")
            },
            { bmp ->
                closeSelect()
                Themed.toast(ctx, "Membaca soal...")
                recognize(bmp)
            })
    }

    private fun recognize(bmp: Bitmap) {
        try {
            recognizer.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { res ->
                    bmp.recycle()
                    val text = res.text.replace(Regex("\\s*\\n\\s*"), " ").trim().take(1200)
                    if (text.isEmpty()) {
                        Themed.toast(ctx, "Tidak ada teks terbaca. Atur kotak lagi lalu tekan ✓.")
                        startSelect()
                    } else {
                        openWindow(text)
                    }
                }
                .addOnFailureListener { e ->
                    bmp.recycle()
                    Themed.toast(ctx, "Gagal membaca teks: ${e.message}")
                    startSelect()
                }
        } catch (t: Throwable) {
            Themed.toast(ctx, "Gagal membaca teks: ${t.message}")
            startSelect()
        }
    }

    // ------------------------------------------------------------ Google AI Mode

    /** Alamat halaman + domain yang menandai halaman chat siap diisi (null = tidak perlu isi lewat skrip). */
    private fun target(ver: Int, q: String): Pair<String, String?> {
        val e = URLEncoder.encode(q, "UTF-8")
        return when (ver) {
            1 -> Pair("https://chatgpt.com/?q=$e", "chatgpt.com")
            2 -> Pair("https://gemini.google.com/app", "gemini.google.com")
            3 -> Pair("https://claude.ai/new", "claude.ai")
            else -> Pair("https://www.google.com/search?udm=50&hl=id&q=$e", null)
        }
    }

    fun openWindow(query: String) {
        if (win == null) buildWindow()
        val w = win ?: return
        val lp = winLp ?: return
        if (!w.isAttachedToWindow) {
            try { wm.addView(w, lp) } catch (_: Exception) { return }
        }
        val ver = versionIdx(ctx)
        titleView?.text = VERSIONS[ver].second
        val (url, host) = target(ver, query)
        pendingText = if (host != null) query else null
        pendingHost = host
        lastUrl = url
        lastConsoleErr = ""
        showStatus(null)
        web?.loadUrl(url)
    }

    private fun winFocusable(on: Boolean) {
        val lp = winLp ?: return
        val v = win ?: return
        if (!v.isAttachedToWindow) return
        val isFocusable = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0
        if (isFocusable == on) return
        lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
    }

    /** Panel: bila disentuh di luar, kembali tidak mengambil fokus supaya aplikasi di bawah tetap aktif. */
    private inner class Panel(c: Context) : FrameLayout(c) {
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { winFocusable(false); return true }
            return super.dispatchTouchEvent(e)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun buildWindow() {
        val dm = ctx.resources.displayMetrics
        val panel = Panel(ctx).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B1B3A"))
                setStroke(dp(2), Color.parseColor("#1F3B73"))
                cornerRadius = dp(18).toFloat()
            }
        }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // judul + tombol tutup (judul bisa dipakai menggeser jendela)
        val title = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(10), 0)
        }
        val tv = TextView(ctx).apply {
            text = VERSIONS[versionIdx(ctx)].second
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT
            maxLines = 1
        }
        titleView = tv
        title.addView(tv, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        title.addView(TextView(ctx).apply {
            text = "✕"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5132D")); cornerRadius = dp(8).toFloat() }
            isClickable = true
            setOnClickListener { closeWindow() }
        }, LinearLayout.LayoutParams(dp(46), dp(40)))
        col.addView(title, LinearLayout.LayoutParams(Ui.MATCH, dp(56)))

        val holder = FrameLayout(ctx).apply { setBackgroundColor(Color.WHITE) }
        webHolder = holder
        col.addView(holder, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply {
            leftMargin = dp(12); rightMargin = dp(12); bottomMargin = dp(12)
        })
        panel.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        // pegangan ubah ukuran (pojok kanan-bawah)
        val grip = TextView(ctx).apply {
            text = "◢"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#7A93C8"))
        }
        panel.addView(grip, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.BOTTOM or Gravity.END))

        val w0 = minOf((dm.widthPixels * 0.92f).toInt(), dp(420))
        val h0 = (dm.heightPixels * 0.62f).toInt()
        val lp = WindowManager.LayoutParams(
            w0, h0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (dm.widthPixels - w0) / 2
            y = dp(70)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        winLp = lp

        // geser lewat judul
        title.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt()
                        try { wm.updateViewLayout(panel, lp) } catch (_: Exception) {}
                    }
                }
                return true
            }
        })
        // ubah ukuran lewat pegangan
        grip.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var sw = 0; var sh = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; sw = lp.width; sh = lp.height }
                    MotionEvent.ACTION_MOVE -> {
                        lp.width = (sw + (e.rawX - sx).toInt()).coerceIn(dp(240), dm.widthPixels)
                        lp.height = (sh + (e.rawY - sy).toInt()).coerceIn(dp(300), dm.heightPixels)
                        try { wm.updateViewLayout(panel, lp) } catch (_: Exception) {}
                    }
                }
                return true
            }
        })

        // WebView Google
        val wv = WebView(ctx)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportZoom(false)
            userAgentString = userAgentString
                .replace("; wv", "")
                .replace("Version/4.0 ", "")
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        wv.setBackgroundColor(Color.WHITE)
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val s = request.url.scheme ?: ""
                return !(s == "http" || s == "https") // blokir intent:// dsb, sisanya tetap di dalam jendela
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) showStatus("Gagal memuat: ${error.description}")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, resp: WebResourceResponse) {
                if (request.isForMainFrame && resp.statusCode >= 400) showStatus("Situs membalas HTTP ${resp.statusCode}")
            }

            override fun onPageFinished(view: WebView, url: String?) {
                // 3 detik setelah selesai: bila isi halaman kosong, tampilkan penyebab yang terbaca
                ui.postDelayed({
                    if (web !== view) return@postDelayed
                    view.evaluateJavascript("(document.body?document.body.innerText.length:-1)") { r ->
                        val n = r?.trim()?.toIntOrNull() ?: 0
                        if (n < 5) showStatus("Halaman kosong" + if (lastConsoleErr.isNotEmpty()) ": $lastConsoleErr" else "")
                    }
                }, 3000)
                val text = pendingText ?: return
                val host = pendingHost ?: return
                if (url != null && url.contains(host)) {
                    pendingText = null
                    view.evaluateJavascript(fillScript(text), null)
                }
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) lastConsoleErr = m.message().take(140)
                return false
            }
        }
        // ketuk WebView -> jendela ambil fokus supaya papan ketik bisa muncul
        wv.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) winFocusable(true)
            false
        }
        holder.addView(wv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val st = TextView(ctx).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setBackgroundColor(Color.parseColor("#D9000000"))
            visibility = View.GONE
            isClickable = true
            setOnClickListener { visibility = View.GONE; lastUrl?.let { web?.loadUrl(it) } }
        }
        holder.addView(st, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
        statusView = st
        web = wv
        win = panel
    }

    /** Bilah kecil di bawah halaman: menjelaskan kenapa halaman kosong. Ketuk untuk memuat ulang. */
    private fun showStatus(t: String?) {
        val v = statusView ?: return
        if (t == null) { v.visibility = View.GONE; return }
        v.text = t + "\n(ketuk untuk muat ulang)"
        v.visibility = View.VISIBLE
    }

    fun closeWindow() {
        win?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        web?.let {
            it.stopLoading()
            webHolder?.removeAllViews()
            it.destroy()
        }
        web = null; webHolder = null; win = null; winLp = null; titleView = null; statusView = null
        pendingText = null; pendingHost = null
    }

    fun closeAll() {
        closeSelect()
        closeWindow()
    }

    fun destroy() {
        closeAll()
        try { recognizer.close() } catch (_: Exception) {}
    }

    // ------------------------------------------------------- kotak pemilih area

    @SuppressLint("ViewConstructor")
    private inner class SelectView(c: Context) : View(c) {
        val r = RectF()
        private val pad = dp(18).toFloat()
        private val dotR = dp(15).toFloat()
        private val hit = dp(36).toFloat()
        private val minW = dp(90).toFloat()
        private val minH = dp(60).toFloat()
        private val rad = dp(14).toFloat()

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL; color = Ui.tint(Ui.PRIMARY, 0x40)
        }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); color = Ui.PRIMARY
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4FC3F7") }

        // 0 = tidak ada, 1 = geser, 2 = kiri-atas, 3 = kanan-atas, 4 = kiri-bawah, 5 = kanan-bawah
        private var drag = 0
        private var lx = 0f
        private var ly = 0f

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val s = savedRect
            if (s != null && s.right <= w && s.bottom <= h) r.set(s)
            else r.set(w * 0.08f, h * 0.18f, w * 0.92f, h * 0.45f)
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRoundRect(r, rad, rad, fill)
            canvas.drawRoundRect(r, rad, rad, line)
            canvas.drawCircle(r.left, r.top, dotR, dot)
            canvas.drawCircle(r.right, r.top, dotR, dot)
            canvas.drawCircle(r.left, r.bottom, dotR, dot)
            canvas.drawCircle(r.right, r.bottom, dotR, dot)
        }

        private fun near(x: Float, y: Float, cx: Float, cy: Float) =
            (x - cx) * (x - cx) + (y - cy) * (y - cy) <= hit * hit

        private fun hitTest(x: Float, y: Float): Int = when {
            near(x, y, r.left, r.top) -> 2
            near(x, y, r.right, r.top) -> 3
            near(x, y, r.left, r.bottom) -> 4
            near(x, y, r.right, r.bottom) -> 5
            r.contains(x, y) -> 1
            else -> 0
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drag = hitTest(e.x, e.y); lx = e.x; ly = e.y
                    return drag != 0
                }
                MotionEvent.ACTION_MOVE -> {
                    if (drag == 0) return false
                    val dx = e.x - lx; val dy = e.y - ly
                    lx = e.x; ly = e.y
                    val w = width.toFloat(); val h = height.toFloat()
                    when (drag) {
                        1 -> {
                            val nx = dx.coerceIn(pad - r.left, w - pad - r.right)
                            val ny = dy.coerceIn(pad - r.top, h - pad - r.bottom)
                            r.offset(nx, ny)
                        }
                        2 -> { r.left = (r.left + dx).coerceIn(pad, r.right - minW); r.top = (r.top + dy).coerceIn(pad, r.bottom - minH) }
                        3 -> { r.right = (r.right + dx).coerceIn(r.left + minW, w - pad); r.top = (r.top + dy).coerceIn(pad, r.bottom - minH) }
                        4 -> { r.left = (r.left + dx).coerceIn(pad, r.right - minW); r.bottom = (r.bottom + dy).coerceIn(r.top + minH, h - pad) }
                        5 -> { r.right = (r.right + dx).coerceIn(r.left + minW, w - pad); r.bottom = (r.bottom + dy).coerceIn(r.top + minH, h - pad) }
                    }
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    drag = 0
                    savedRect = RectF(r)
                }
            }
            return true
        }
    }
}
