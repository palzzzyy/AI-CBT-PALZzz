package com.wabot.ai

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val fields = ArrayList<EditText>()
    private lateinit var phone: EditText
    private lateinit var session: Auth.Session
    private lateinit var dash: Dashboard
    private lateinit var shell: Shell
    private lateinit var pageViews: List<View>
    private var curPage = 0

    // tampilan status
    private lateinit var dot: View
    private lateinit var badge: TextView
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var codeBox: LinearLayout
    private lateinit var codeText: TextView
    private lateinit var debugBox: LinearLayout
    private lateinit var debugText: TextView
    private var pulse: ObjectAnimator? = null
    private var lastState = ""

    private val ui = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            refreshStatus(); refreshAdb()
            if (::shell.isInitialized) shell.syncHome(statusTitle.text.toString(), badge.text.toString(), badge.currentTextColor)
            ui.postDelayed(this, 1500)
        }
    }

    private fun dp(v: Int) = Ui.dp(this, v)

    private class Prov(val tag: String, val name: String, val hint: String, val color: Int, val initial: String)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        session = Auth.current(this) ?: run { goLogin(); return }
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        @Suppress("DEPRECATION")
        if (Theme.cur.light) window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        dash = Dashboard(this) { settingsPage.visibility = View.VISIBLE }
        shell = Shell(this, session, dash, object : Shell.Actions {
            override fun menu() = openDrawer()
            override fun settings() { settingsPage.visibility = View.VISIBLE }
            override fun page(i: Int) = showPage(i)
            override fun startBot() = this@MainActivity.startBot()
            override fun startOverlay() = this@MainActivity.startOverlay()
            override fun logout() = this@MainActivity.logout()
            override fun openKeys() = openKeyPage()
            override fun pickAvatar() = pickMedia(Dashboard.REQ_AVATAR)
            override fun openAuralyx() { startActivity(Intent(this@MainActivity, AuralyxActivity::class.java)) }
            override fun openBooster() { startActivity(Intent(this@MainActivity, GameSpaceActivity::class.java)) }
        })

        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val wall = dash.wallpaper()
        if (wall != null) root.addView(wall, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        fun pageCol() = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(16))
        }
        val homeCol = shell.home()
        val apiCol = pageCol().apply { addView(buildApiCard()); addView(saveButton()) }
        val botCol = pageCol().apply { addView(buildStatusCard()); addView(buildPhoneCard()); addView(buildBotControls()) }
        val fiturCol = pageCol().apply { addView(buildFiturControls()); addView(buildCaptureCard()); addView(buildAdbCard()); addView(buildPermCard()) }
        val profCol = shell.profile()
        pageViews = listOf(homeCol, apiCol, botCol, fiturCol, profCol).map { c ->
            ScrollView(this).apply {
                setBackgroundColor(Color.TRANSPARENT)
                isFillViewport = true
                addView(c)
            }
        }

        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (wall != null) Color.TRANSPARENT else Ui.BG)
        }
        main.addView(shell.topBar(), LinearLayout.LayoutParams(Ui.MATCH, dp(56)).apply {
            leftMargin = dp(16); rightMargin = dp(16); topMargin = dp(10); bottomMargin = dp(8)
        })
        val frame = FrameLayout(this)
        pageViews.forEach { frame.addView(it, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)) }
        main.addView(frame, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        main.addView(shell.bottomNav(), LinearLayout.LayoutParams(Ui.MATCH, dp(76)).apply {
            leftMargin = dp(16); rightMargin = dp(16); topMargin = dp(6); bottomMargin = dp(12)
        })
        root.addView(main, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        showPage(curPage)

        if (session.isAdmin) {
            root.addView(buildKeyPage(), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        settingsPage = buildSettingsPage()
        root.addView(settingsPage, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        root.addView(buildDrawer(), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        if (intent.getBooleanExtra("settings", false)) settingsPage.visibility = View.VISIBLE
        Ui.applyFont(root)
        if (wall != null && dash.glassAlpha() < 255) Glass.apply(main, dash.glassAlpha())
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    // ------------------------------------------------------------------ UI

    private fun showPage(i: Int) {
        curPage = i
        pageViews.forEachIndexed { k, v -> v.visibility = if (k == i) View.VISIBLE else View.GONE }
        shell.select(i)
    }

    private fun saveButton(): View =
        Ui.button(this, "Simpan", Ui.round(this, Ui.PRIMARY, 16), Ui.ON, heightDp = 52) { save(); toast("Tersimpan") }

    private fun animateIn(col: LinearLayout) {
        for (i in 0 until col.childCount) {
            val v = col.getChildAt(i)
            v.alpha = 0f
            v.translationY = Ui.dpf(this, 16f)
            v.animate().alpha(1f).translationY(0f).setStartDelay(60L * i).setDuration(350).start()
        }
    }

    private fun greeting(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            h < 11 -> "Selamat pagi"
            h < 15 -> "Selamat siang"
            h < 18 -> "Selamat sore"
            else -> "Selamat malam"
        }
    }

    private fun versionName(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
    } catch (_: Exception) { "1.0" }

    private fun buildStatusCard(): View {
        val card = Ui.card(this)

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dot = View(this).apply {
            background = Ui.round(this@MainActivity, Ui.ERR, 6)
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { rightMargin = dp(10) }
        }
        top.addView(dot)
        top.addView(Ui.text(this, "Status WhatsApp", 13f, Ui.TEXT2, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        badge = Ui.pill(this, "OFFLINE", Ui.ERR)
        top.addView(badge)
        card.addView(top)

        statusTitle = Ui.text(this, "Bot belum berjalan", 19f, Ui.TEXT, true).apply { setPadding(0, dp(12), 0, 0) }
        card.addView(statusTitle)
        statusDetail = Ui.text(this, "", 13.5f, Ui.TEXT2).apply {
            setPadding(0, dp(6), 0, 0)
            setLineSpacing(0f, 1.15f)
            setTextIsSelectable(true)
        }
        card.addView(statusDetail)

        // kotak kode tautan (hanya tampil saat kode tersedia)
        codeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            background = Ui.round(this@MainActivity, Ui.BG2, 16, Ui.PRIMARY, 2)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(14) }
        }
        codeBox.addView(Ui.text(this, "KODE TAUTAN", 11f, Ui.TEXT2, true))
        codeText = Ui.text(this, "", 28f, Ui.TEXT, true).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(4))
            setTextIsSelectable(true)
        }
        codeBox.addView(codeText)
        codeBox.addView(
            Ui.button(
                this, "Salin kode",
                Ui.round(this, Ui.tint(Ui.PRIMARY, 0x40), 14, Ui.PRIMARY, 1), Ui.TEXT, heightDp = 42
            ) { copyCode() }
        )
        card.addView(codeBox)

        // pesan debug terakhir dari bot
        debugBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = Ui.round(this@MainActivity, Ui.BG2, 14, Ui.BORDER, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(14) }
        }
        debugBox.addView(Ui.text(this, "Pesan terakhir diterima bot", 11.5f, Ui.TEXT2, true))
        debugText = Ui.text(this, "", 11f, Ui.TEXT2).apply {
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4), 0, 0)
            setTextIsSelectable(true)
        }
        debugBox.addView(debugText)
        card.addView(debugBox)
        return card
    }

    private fun buildApiCard(): View {
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Konfigurasi API", 16f, Ui.TEXT, true))

        val provs = listOf(
            Prov("V1", "Groq", "gsk_...", Color.parseColor("#F55036"), "G"),
            Prov("V2", "Gemini", "AQ... / AIza...", Color.parseColor("#4285F4"), "G"),
            Prov("V3", "Cohere", "API Key Cohere", Color.parseColor("#39D3B0"), "C"),
            Prov("V4", "OpenRouter", "sk-or-...", Color.parseColor("#8B5CF6"), "O"),
            Prov("V5", "AI Bebas", "OpenAI, Claude, DeepSeek, dll", Color.parseColor("#F59E0B"), "5")
        )
        provs.forEachIndexed { i, p ->
            card.addView(buildProviderRow(i, p))
            if (i == 4) buildV5Extras(card)
        }
        return card
    }

    // ---- V5: key AI apa saja + pilihan provider / model / base URL (opsional)
    private val V5_PROVS = listOf(
        "auto" to "Otomatis (deteksi dari key)",
        "openai" to "OpenAI (GPT)",
        "anthropic" to "Anthropic (Claude)",
        "gemini" to "Google Gemini",
        "groq" to "Groq",
        "openrouter" to "OpenRouter",
        "deepseek" to "DeepSeek",
        "mistral" to "Mistral",
        "xai" to "xAI (Grok)",
        "together" to "Together AI",
        "cerebras" to "Cerebras",
        "perplexity" to "Perplexity",
        "nvidia" to "NVIDIA NIM",
        "cohere" to "Cohere",
        "custom" to "Kustom (isi Base URL + Model)"
    )
    private var v5ProvIdx = 0
    private lateinit var v5ProvBtn: TextView
    private lateinit var v5Model: EditText
    private lateinit var mGemini: EditText
    private lateinit var mGroq: EditText
    private lateinit var mGroqV: EditText
    private lateinit var mOr: EditText
    private lateinit var v5Url: EditText

    private fun plainInput(hintText: String, saved: String): EditText = EditText(this).apply {
        hint = hintText
        setHintTextColor(Ui.HINT)
        setTextColor(Ui.TEXT)
        textSize = 13.5f
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_URI
        background = Ui.inputBg(this@MainActivity)
        setPadding(dp(14), 0, dp(14), 0)
        setText(saved)
        layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(46)).apply { topMargin = dp(8) }
    }

    private fun updateV5Btn() {
        v5ProvBtn.text = "Jenis AI: ${V5_PROVS[v5ProvIdx].second}  ▾"
    }

    private fun buildV5Extras(card: LinearLayout) {
        val saved = Store.get(this, "k5_prov")
        v5ProvIdx = V5_PROVS.indexOfFirst { it.first == saved }.let { if (it < 0) 0 else it }
        v5ProvBtn = Ui.button(this, "", Ui.round(this, Ui.BG2, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 46) {
            Themed.dialog(this, "Jenis AI untuk V5") { box, dlg ->
                V5_PROVS.forEachIndexed { i, p ->
                    box.addView(Themed.option(this, p.second) { v5ProvIdx = i; updateV5Btn(); dlg.dismiss() })
                }
            }
        }
        card.addView(v5ProvBtn)
        updateV5Btn()
        v5Model = plainInput("Model (opsional, contoh: gpt-4o-mini)", Store.get(this, "k5_model"))
        card.addView(v5Model)
        v5Url = plainInput("Base URL (opsional; wajib untuk Kustom)", Store.get(this, "k5_url"))
        card.addView(v5Url)

        card.addView(Ui.text(this, "Model (opsional)", 13f, Ui.TEXT, true).apply { setPadding(0, dp(14), 0, 0) })
        mGemini = plainInput("Model Gemini V2 (contoh: gemini-2.5-flash)", Store.get(this, "m_gemini"))
        card.addView(mGemini)
        mGroq = plainInput("Model teks Groq V1 (contoh: llama-3.3-70b-versatile)", Store.get(this, "m_groq"))
        card.addView(mGroq)
        mGroqV = plainInput("Model gambar Groq V1 (harus bisa baca gambar)", Store.get(this, "m_groq_v"))
        card.addView(mGroqV)
        mOr = plainInput("Model OpenRouter V4 (contoh: openai/gpt-4o-mini)", Store.get(this, "m_or"))
        card.addView(mOr)
    }

    private fun buildProviderRow(i: Int, p: Prov): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(12) }
        }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(Ui.text(this, p.initial, 14f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = Ui.round(this@MainActivity, p.color, 12)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(10) }
        })
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(Ui.text(this, "${p.tag} · ${p.name}", 14f, Ui.TEXT, true))
        names.addView(Ui.text(this, p.hint, 11.5f, Ui.HINT))
        head.addView(names, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val state = Ui.pill(this, "KOSONG", Ui.HINT)
        head.addView(state)
        row.addView(head)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
        }
        val e = EditText(this).apply {
            hint = "Tempel API Key ${p.name}"
            setHintTextColor(Ui.HINT)
            setTextColor(Ui.TEXT)
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            transformationMethod = PasswordTransformationMethod.getInstance()
            background = Ui.inputBg(this@MainActivity)
            setPadding(dp(14), 0, dp(14), 0)
            setText(Store.get(this@MainActivity, "k${i + 1}"))
        }
        inputRow.addView(e, LinearLayout.LayoutParams(0, dp(48), 1f))

        var shown = false
        val eye = Ui.text(this, "Tampil", 12f, Ui.ACCENT, true).apply {
            gravity = Gravity.CENTER
            background = Ui.ripple(this@MainActivity, Ui.round(this@MainActivity, Ui.BG2, 14, Ui.BORDER, 1), 14)
            isClickable = true
            setOnClickListener {
                shown = !shown
                e.transformationMethod = if (shown) null else PasswordTransformationMethod.getInstance()
                e.setSelection(e.text.length)
                text = if (shown) "Sembunyi" else "Tampil"
            }
            Ui.pressable(this)
        }
        inputRow.addView(eye, LinearLayout.LayoutParams(dp(76), dp(48)).apply { leftMargin = dp(8) })
        row.addView(inputRow)

        fun refreshPill() {
            if (e.text.isNullOrBlank()) Ui.setPill(this, state, "KOSONG", Ui.HINT)
            else Ui.setPill(this, state, "TERISI", Ui.OK)
        }
        refreshPill()
        e.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { refreshPill() }
        })

        fields.add(e)
        return row
    }

    private fun buildPhoneCard(): View {
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Nomor WhatsApp", 16f, Ui.TEXT, true))
        phone = EditText(this).apply {
            hint = "628123456789"
            setHintTextColor(Ui.HINT)
            setTextColor(Ui.TEXT)
            textSize = 16f
            inputType = InputType.TYPE_CLASS_PHONE
            background = Ui.inputBg(this@MainActivity)
            setPadding(dp(14), 0, dp(14), 0)
            setText(Store.get(this@MainActivity, "phone"))
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(50)).apply { topMargin = dp(10) }
        }
        card.addView(phone)
        return card
    }

    private fun buildBotControls(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(Ui.button(this, "Simpan", Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT) { save(); toast("Tersimpan") })
        box.addView(Ui.button(this, "Mulai Bot", Ui.round(this, Ui.PRIMARY, 16), Ui.ON, heightDp = 56) { startBot() })
        box.addView(Ui.button(this, "Hentikan Bot", Ui.round(this, Ui.tint(Ui.ERR, 0x1A), 16, Ui.ERR, 1), Ui.ERR) {
            stopService(Intent(this, BotService::class.java))
        })
        box.addView(Ui.button(this, "Tautkan Ulang", Ui.round(this, Ui.CARD, 16, Ui.PRIMARY, 1), Ui.PRIMARY) { confirmReset() })
        return box
    }

    private fun buildFiturControls(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(Ui.button(this, "Jendela Mengambang + Scan", Ui.round(this, Ui.PRIMARY, 16), Ui.ON, heightDp = 56) { startOverlay() })
        box.addView(Ui.button(this, "🎮 GAME SPACE", Ui.round(this, Ui.CARD, 16, Ui.PRIMARY, 1), Ui.PRIMARY) {
            startActivity(Intent(this, GameSpaceActivity::class.java))
        })
        box.addView(Ui.button(this, "☁️ CLOUD PHONE", Ui.round(this, Ui.CARD, 16, Ui.PRIMARY, 1), Ui.PRIMARY) {
            startActivity(Intent(this, CloudPhoneActivity::class.java))
        })
        box.addView(Ui.button(this, "🎵 AURALYX Music Player", Ui.round(this, Ui.CARD, 16, Ui.SECONDARY, 1), Ui.SECONDARY) {
            startActivity(Intent(this, AuralyxActivity::class.java))
        })
        box.addView(Ui.button(this, "Aktifkan Layanan Auto Klik", Ui.round(this, Ui.CARD, 16, Ui.PRIMARY, 1), Ui.PRIMARY) {
            toast("Cari 'AI PALZzz Auto Klik' lalu aktifkan. Jika terblokir: Info Aplikasi > titik tiga > Izinkan setelan terbatas.")
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
        })
        box.addView(View(this), LinearLayout.LayoutParams(Ui.MATCH, dp(14)))
        return box
    }

    private fun copyCode() {
        val code = codeText.text.toString()
        if (code.isEmpty()) return
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("kode tautan", code))
        toast("Kode disalin")
    }

    // ------------------------------------------------------------ ADB (Auto Jawab)

    private lateinit var adbStatus: TextView

    private fun buildAdbCard(): View {
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Auto Jawab (ADB)", 16f, Ui.TEXT, true))
        adbStatus = Ui.text(this, "ADB: Belum terhubung", 13.5f, Ui.ERR, true).apply { setPadding(0, dp(4), 0, 0) }
        card.addView(adbStatus)
        card.addView(Ui.text(this, "Cara mengisi kode pairing", 13f, Ui.TEXT2).apply { setPadding(0, dp(12), 0, 0) })
        val pm = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pairOverlay = Ui.button(this, "Layar Mengambang", Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT, heightDp = 46) {
            Store.put(this, "pair_mode" to "overlay"); refreshAdb()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { topMargin = dp(6); rightMargin = dp(6) } }
        pairNotif = Ui.button(this, "Notifikasi", Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT, heightDp = 46) {
            Store.put(this, "pair_mode" to "notif"); refreshAdb()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { topMargin = dp(6); leftMargin = dp(6) } }
        pm.addView(pairOverlay); pm.addView(pairNotif)
        card.addView(pm)
        pairInfo = Ui.text(this, "", 12f, Ui.TEXT2).apply { setPadding(0, dp(6), 0, 0) }
        card.addView(pairInfo)
        card.addView(Ui.button(this, "Pairing ADB", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON) { startPair() })
        card.addView(Ui.button(this, "Hubungkan ADB", Ui.round(this, Ui.BG2, 16, Ui.SECONDARY, 1), Ui.SECONDARY) { connectAdb() })
        refreshAdb()
        return card
    }

    // ------------------------------------------------------------ izin aplikasi

    private lateinit var permWrite: TextView
    private lateinit var permOverlay: TextView

    private fun buildPermCard(): View {
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Izin Aplikasi", 16f, Ui.TEXT, true))
        card.addView(Ui.text(this, "Ketuk baris untuk membuka halaman izinnya. Status diperbarui otomatis.", 12.5f, Ui.TEXT2).apply { setPadding(0, dp(4), 0, dp(4)) })
        permWrite = Ui.button(this, "", Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT, heightDp = 50) { requestWriteSettings() }
        permOverlay = Ui.button(this, "", Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT, heightDp = 50) {
            if (Settings.canDrawOverlays(this)) toast("Izin 'Tampil di atas aplikasi lain' sudah aktif")
            else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        card.addView(permWrite)
        card.addView(permOverlay)
        refreshPerms()
        return card
    }

    private fun requestWriteSettings() {
        if (Settings.System.canWrite(this)) { toast("Izin 'Ubah setelan sistem' sudah aktif"); return }
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            toast("Aktifkan 'Izinkan mengubah setelan sistem' untuk aplikasi ini")
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS))
        }
    }

    private fun refreshPerms() {
        fun mark(b: TextView, label: String, on: Boolean) {
            b.text = (if (on) "✓ " else "✗ ") + label + (if (on) " (aktif)" else " (ketuk untuk mengizinkan)")
            b.setTextColor(if (on) Ui.OK else Ui.ERR)
        }
        mark(permWrite, "Ubah setelan sistem", Settings.System.canWrite(this))
        mark(permOverlay, "Tampil di atas aplikasi lain", Settings.canDrawOverlays(this))
    }

    private lateinit var pairOverlay: TextView
    private lateinit var pairNotif: TextView
    private lateinit var pairInfo: TextView

    private fun refreshAdb() {
        if (AdbHelper.connected) { adbStatus.text = "ADB: Terhubung"; adbStatus.setTextColor(Ui.OK) }
        else if (AdbHelper.isPaired(this)) {
            adbStatus.text = "ADB: Sudah dipasangkan, belum tersambung (tekan Hubungkan ADB)"
            adbStatus.setTextColor(Ui.SECONDARY)
        } else { adbStatus.text = "ADB: Belum dipasangkan"; adbStatus.setTextColor(Ui.ERR) }
        if (AdbHelper.lastError.isNotBlank()) adbStatus.text = adbStatus.text.toString() + "\nGalat terakhir: " + AdbHelper.lastError.take(400)
        if (::permWrite.isInitialized) refreshPerms()
        if (::pairOverlay.isInitialized) {
            val notif = PairService.mode(this) == "notif"
            fun style(b: TextView, on: Boolean) {
                b.background = Ui.ripple(this, if (on) Ui.round(this, Ui.PRIMARY, 16) else Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), 16)
                b.setTextColor(if (on) Ui.ON else Ui.TEXT)
            }
            style(pairOverlay, !notif)
            style(pairNotif, notif)
            pairInfo.text = if (notif) "Tarik bar notifikasi, ketuk 'Masukkan kode', ketik 6 digit kode (port terdeteksi otomatis)."
            else "Panel kecil muncul di atas layar; tahan judulnya untuk menggeser, tombol – untuk memperkecil."
        }
        if (::capProj.isInitialized) refreshCapture()
    }

    // ------------------------------------------------------------ metode tangkap layar

    private lateinit var capProj: TextView
    private lateinit var capAdb: TextView
    private lateinit var capInfo: TextView

    private fun buildCaptureCard(): View {
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Metode Tangkap Layar", 16f, Ui.TEXT, true))
        card.addView(Ui.text(
            this,
            "Dipakai tombol Scan, INJECT dan Scanning AI di ikon mengambang. Pilih ADB Nirkabel bila rekam layar " +
                "aplikasi lain sering berhenti: cara ini tidak memakai transmisi layar sama sekali.",
            12.5f, Ui.TEXT2
        ).apply { setPadding(0, dp(4), 0, dp(2)) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        capProj = Ui.button(this, "Transmisi Layar", Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT, heightDp = 50) {
            setCaptureMode(OverlayService.CAP_PROJECTION)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { topMargin = dp(10); rightMargin = dp(6) } }
        capAdb = Ui.button(this, "ADB Nirkabel", Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT, heightDp = 50) {
            setCaptureMode(OverlayService.CAP_ADB)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { topMargin = dp(10); leftMargin = dp(6) } }
        row.addView(capProj); row.addView(capAdb)
        card.addView(row)

        capInfo = Ui.text(this, "", 12.5f, Ui.TEXT2).apply { setPadding(0, dp(10), 0, 0) }
        card.addView(capInfo)
        refreshCapture()
        return card
    }

    private fun refreshCapture() {
        val adb = OverlayService.capMode(this) == OverlayService.CAP_ADB
        fun style(b: TextView, on: Boolean) {
            b.background = Ui.ripple(this, if (on) Ui.round(this, Ui.PRIMARY, 16) else Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), 16)
            b.setTextColor(if (on) Ui.ON else Ui.TEXT)
        }
        style(capProj, !adb)
        style(capAdb, adb)
        capInfo.text = if (adb) {
            if (AdbHelper.connected) "Aktif: ADB Nirkabel (terhubung). Tidak ada transmisi layar."
            else "Aktif: ADB Nirkabel, tetapi ADB belum terhubung. Tekan Pairing ADB / Hubungkan ADB di bawah."
        } else "Aktif: Transmisi Layar. Izin tangkap layar diminta saat Scan pertama."
    }

    private fun setCaptureMode(m: String) {
        Store.put(this, "cap_mode" to m)
        if (m == OverlayService.CAP_ADB && OverlayService.running) {
            // lepaskan transmisi layar yang masih aktif di ikon mengambang
            startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_RELEASE))
        }
        refreshCapture()
        if (m == OverlayService.CAP_ADB && !AdbHelper.connected) {
            toast("ADB belum terhubung. Tekan 'Pairing ADB' (sekali saja), lalu 'Hubungkan ADB'.")
        }
    }

    private fun startPair() {
        val notif = PairService.mode(this) == "notif"
        if (!notif && !Settings.canDrawOverlays(this)) {
            toast("Izinkan 'Tampil di atas aplikasi lain', lalu kembali dan tekan lagi")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        startForegroundService(Intent(this, PairService::class.java))
        toast(
            if (notif) "Buka Debugging nirkabel > Pasangkan perangkat dengan kode pairing, lalu ketik kodenya di notifikasi"
            else "Buka Debugging nirkabel > Pasangkan perangkat dengan kode pairing, lalu isi kodenya di panel"
        )
        try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) } catch (_: Exception) {}
    }

    private fun connectAdb() {
        toast("Menghubungkan ADB...")
        Thread {
            val ok = AdbHelper.connect(this)
            runOnUiThread {
                refreshAdb()
                toast(if (ok) "ADB terhubung" else "Gagal: ${AdbHelper.lastError}")
            }
        }.start()
    }

    // ------------------------------------------------------------ akun & admin

    private fun goLogin() {
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    private fun logout() {
        stopService(Intent(this, BotService::class.java))
        stopService(Intent(this, OverlayService::class.java))
        Auth.logout(this)
        goLogin()
    }

    private fun fmt(ms: Long): String =
        if (ms == 0L) "Permanen"
        else SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("id", "ID")).format(Date(ms))

    private fun copyText(label: String, s: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, s))
        toast("Disalin")
    }

    private val EXP = arrayOf(
        "1 Hari", "2 Hari", "1 Minggu", "2 Minggu", "1 Bulan", "2 Bulan", "3 Bulan",
        "4 Bulan", "5 Bulan", "1 Tahun", "Permanen", "Custom"
    )
    private var expIdx = 0
    private var customExpiry = 0L
    private var lastShare = ""
    private lateinit var adminUser: EditText
    private lateinit var expBtn: TextView
    private lateinit var resultBox: LinearLayout
    private lateinit var resultText: TextView
    private lateinit var histBox: LinearLayout

    private fun expiryFor(idx: Int): Long {
        if (idx == 10) return 0L
        if (idx == 11) return customExpiry
        val c = Calendar.getInstance()
        when (idx) {
            0 -> c.add(Calendar.DAY_OF_YEAR, 1)
            1 -> c.add(Calendar.DAY_OF_YEAR, 2)
            2 -> c.add(Calendar.DAY_OF_YEAR, 7)
            3 -> c.add(Calendar.DAY_OF_YEAR, 14)
            4 -> c.add(Calendar.MONTH, 1)
            5 -> c.add(Calendar.MONTH, 2)
            6 -> c.add(Calendar.MONTH, 3)
            7 -> c.add(Calendar.MONTH, 4)
            8 -> c.add(Calendar.MONTH, 5)
            9 -> c.add(Calendar.YEAR, 1)
        }
        return c.timeInMillis
    }

    private fun updateExpBtn() {
        expBtn.text = if (expIdx == 11 && customExpiry > 0) "Masa berlaku: Custom (sampai ${fmt(customExpiry)})"
        else "Masa berlaku: ${EXP[expIdx]}  ▾"
    }

    private fun pickExpiry() {
        Themed.dialog(this, "Masa berlaku KEY") { box, dlg ->
            EXP.forEachIndexed { i, label ->
                box.addView(Themed.option(this, label) {
                    dlg.dismiss()
                    expIdx = i
                    if (i == 11) pickCustomDate() else updateExpBtn()
                })
            }
        }
    }

    private fun pickCustomDate() {
        val t = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
        Themed.dialog(this, "Tanggal kadaluarsa") { box, dlg ->
            fun input(label: String, value: Int): EditText {
                box.addView(Ui.text(this, label, 12f, Ui.TEXT2).apply { setPadding(0, dp(8), 0, 0) })
                val e = plainInput(label, value.toString()).apply { inputType = InputType.TYPE_CLASS_NUMBER }
                box.addView(e)
                return e
            }
            val day = input("Tanggal", t.get(Calendar.DAY_OF_MONTH))
            val month = input("Bulan (1-12)", t.get(Calendar.MONTH) + 1)
            val year = input("Tahun", t.get(Calendar.YEAR))
            box.addView(Themed.option(this, "OK") {
                fun n(e: EditText) = e.text.toString().toIntOrNull() ?: 0
                val ms = try {
                    Calendar.getInstance().apply {
                        clear()
                        isLenient = false
                        set(n(year), n(month) - 1, n(day), 23, 59, 59)
                    }.timeInMillis
                } catch (_: IllegalArgumentException) { 0L }
                if (ms <= System.currentTimeMillis()) toast("Tanggal tidak valid")
                else { customExpiry = ms; updateExpBtn(); dlg.dismiss() }
            })
        }
    }

    private fun createUserKey() {
        val name = adminUser.text.toString().trim()
        if (name.length < 3) { toast("Username minimal 3 karakter"); return }
        if (name.equals(Auth.ADMIN_NAME, ignoreCase = true)) { toast("Username itu dipakai Owner"); return }
        val exp = expiryFor(expIdx)
        if (expIdx == 11 && exp <= System.currentTimeMillis()) { toast("Pilih tanggal kadaluarsa yang valid"); return }

        val key = Auth.createKey(name, exp)
        Auth.addHistory(this, name, exp, key)
        lastShare = "Akun Dark Angel PALZzz AI\nUsername: $name\nBerlaku sampai: ${fmt(exp)}\nKEY: $key"
        resultText.text = key
        resultBox.visibility = View.VISIBLE
        renderHistory()
    }

    private fun smallBtn(label: String, color: Int, onClick: () -> Unit): TextView =
        Ui.button(this, label, Ui.round(this, Ui.tint(color, 0x1A), 12, color, 1), color, heightDp = 38, onClick = onClick).apply {
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { topMargin = dp(8); rightMargin = dp(6) }
        }

    // ---- menu garis 3 (khusus Owner/Admin) -> halaman Buat KEY
    private lateinit var drawerRoot: FrameLayout
    private lateinit var drawerPanel: LinearLayout
    private lateinit var keyPage: LinearLayout
    private var drawerOpen = false

    private fun buildDrawer(): View {
        drawerRoot = FrameLayout(this).apply { visibility = View.GONE }
        drawerRoot.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            isClickable = true
            setOnClickListener { closeDrawer() }
        }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        drawerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG2)
            setPadding(dp(16), dp(28), dp(16), dp(16))
            isClickable = true
            elevation = Ui.dpf(this@MainActivity, 12f)
        }
        drawerPanel.addView(Ui.text(this, if (session.isAdmin) "Menu Owner" else "Menu", 18f, Ui.TEXT, true))
        drawerPanel.addView(Ui.text(this, session.username, 12.5f, Ui.TEXT2).apply { setPadding(0, dp(2), 0, dp(16)) })
        drawerPanel.addView(Ui.button(this, "Setting", Ui.round(this, Ui.CARD, 16, Ui.BORDER, 1), Ui.TEXT) {
            closeDrawer(); settingsPage.visibility = View.VISIBLE
        })
        if (session.isAdmin) drawerPanel.addView(
            Ui.button(this, "Buat KEY", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON, heightDp = 52) {
                closeDrawer(); openKeyPage()
            }
        )
        val w = minOf(dp(290), (resources.displayMetrics.widthPixels * 0.8f).toInt())
        drawerRoot.addView(drawerPanel, FrameLayout.LayoutParams(w, Ui.MATCH))
        return drawerRoot
    }

    private fun openDrawer() {
        if (drawerOpen) return
        drawerOpen = true
        drawerRoot.visibility = View.VISIBLE
        drawerRoot.alpha = 0f
        drawerPanel.translationX = -dp(300).toFloat()
        drawerRoot.animate().alpha(1f).setDuration(180).start()
        drawerPanel.animate().translationX(0f).setDuration(220).start()
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        drawerRoot.animate().alpha(0f).setDuration(160).withEndAction { drawerRoot.visibility = View.GONE }.start()
        drawerPanel.animate().translationX(-dp(300).toFloat()).setDuration(180).start()
    }

    private fun buildKeyPage(): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            visibility = View.GONE
            isClickable = true
        }
        keyPage = page
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        bar.addView(Ui.text(this, "←  Kembali", 14f, Ui.ACCENT, true).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = Ui.ripple(this@MainActivity, Ui.round(this@MainActivity, Ui.CARD, 14, Ui.BORDER, 1), 14)
            isClickable = true
            setOnClickListener { closeKeyPage() }
            Ui.pressable(this)
        })
        bar.addView(Ui.text(this, "Buat KEY", 18f, Ui.TEXT, true).apply { setPadding(dp(14), 0, 0, 0) })
        page.addView(bar)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(28))
        }
        body.addView(buildAdminCard())
        page.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        return page
    }

    private fun openKeyPage() {
        keyPage.alpha = 0f
        keyPage.visibility = View.VISIBLE
        keyPage.animate().alpha(1f).setDuration(180).start()
    }

    private fun closeKeyPage() {
        keyPage.visibility = View.GONE
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (::drawerRoot.isInitialized && drawerOpen) { closeDrawer(); return }
        if (::keyPage.isInitialized && keyPage.visibility == View.VISIBLE) { closeKeyPage(); return }
        if (settingsPage.visibility == View.VISIBLE) { settingsPage.visibility = View.GONE; return }
        if (curPage != 0) { showPage(0); return }
        super.onBackPressed()
    }

    // ------------------------------------------------------------ setting: tampilan / tema
    private lateinit var settingsPage: View

    private fun buildSettingsPage(): View {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }
        body.addView(Ui.button(this, "←  Kembali", Ui.round(this, Ui.CARD, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 46) {
            settingsPage.visibility = View.GONE
        })
        body.addView(Ui.text(this, "Setting", 22f, Ui.TEXT, true).apply { setPadding(0, dp(16), 0, 0) })
        body.addView(dash.settingsCard({ pickMedia(it) }, {
            save()
            intent.putExtra("settings", true)
            recreate()
        }, { setAccent(it) }))
        val d = resources.displayMetrics.density
        for (t in Theme.ALL) {
            // tiap tombol menampilkan pratinjau gayanya sendiri
            val preview = ThemeDrawable(t, t.card, t.card, t.border, d, 16 * d, d)
            val mark = if (t === Theme.cur) "> " else ""
            body.addView(Ui.button(this, mark + t.label, preview, t.text, heightDp = 62) { applyTheme(t) }.apply {
                typeface = t.face(Typeface.BOLD)
                tag = "keep"
            })
        }
        return ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            isClickable = true
            visibility = View.GONE
            addView(body)
        }
    }

    private fun setAccent(hex: String?) {
        save()
        Store.put(this, "accent" to (hex ?: ""))
        Theme.load(this)
        if (OverlayService.running) startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_THEME))
        Themed.refreshNotifications(this)
        intent.putExtra("settings", true)
        recreate()
    }

    private fun applyTheme(t: Theme) {
        if (t === Theme.cur) return
        save()
        Store.put(this, "theme" to t.style.name)
        Theme.load(this)
        stopService(Intent(this, PairService::class.java))
        if (OverlayService.running) startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_THEME))
        intent.putExtra("settings", true)
        Themed.refreshNotifications(this)
        recreate()
    }

    private fun buildAdminCard(): View {
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Panel Admin", 16f, Ui.TEXT, true))
        card.addView(Ui.text(this, "Buat KEY untuk user: isi username dan pilih masa berlaku.", 12.5f, Ui.TEXT2).apply {
            setPadding(0, dp(2), 0, dp(6))
        })

        adminUser = EditText(this).apply {
            hint = "Username untuk user"
            setHintTextColor(Ui.HINT)
            setTextColor(Ui.TEXT)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(24))
            background = Ui.inputBg(this@MainActivity)
            setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(48)).apply { topMargin = dp(6) }
        }
        card.addView(adminUser)

        expBtn = Ui.button(this, "Masa berlaku: ${EXP[0]}  ▾", Ui.round(this, Ui.BG2, 14, Ui.BORDER, 1), Ui.TEXT, heightDp = 48) { pickExpiry() }
        card.addView(expBtn)
        card.addView(Ui.button(this, "Buat KEY", Ui.gradient(this, Ui.PRIMARY, Ui.SECONDARY, 16), Ui.ON, heightDp = 52) { createUserKey() })

        resultBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = Ui.round(this@MainActivity, Ui.BG2, 16, Ui.PRIMARY, 2)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(14) }
        }
        resultBox.addView(Ui.text(this, "KEY BARU", 11f, Ui.TEXT2, true))
        resultText = Ui.text(this, "", 12f, Ui.TEXT).apply {
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6), 0, 0)
            setTextIsSelectable(true)
        }
        resultBox.addView(resultText)
        val rb = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rb.addView(smallBtn("Salin KEY", Ui.SECONDARY) { copyText("KEY", resultText.text.toString()) })
        rb.addView(smallBtn("Bagikan", Ui.ACCENT) {
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, lastShare), "Bagikan KEY"
            ))
        })
        resultBox.addView(rb)
        card.addView(resultBox)

        card.addView(Ui.text(this, "Riwayat KEY", 14f, Ui.TEXT, true).apply { setPadding(0, dp(18), 0, 0) })
        histBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(histBox)
        renderHistory()
        return card
    }

    private fun renderHistory() {
        histBox.removeAllViews()
        val list = Auth.history(this)
        if (list.isEmpty()) {
            histBox.addView(Ui.text(this, "Belum ada KEY yang dibuat.", 12.5f, Ui.TEXT2).apply { setPadding(0, dp(6), 0, 0) })
            return
        }
        val now = System.currentTimeMillis()
        for (e in list) {
            val valid = e.exp == 0L || e.exp > now
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.round(this@MainActivity, Ui.BG2, 14, Ui.BORDER, 1)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8) }
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(Ui.text(this, "${e.user} · User", 14f, Ui.TEXT, true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            top.addView(Ui.pill(this, if (valid) "VALID" else "EXPIRED", if (valid) Ui.OK else Ui.ERR))
            row.addView(top)
            row.addView(Ui.text(this, "Berlaku sampai: ${fmt(e.exp)}", 12f, Ui.TEXT2).apply { setPadding(0, dp(3), 0, 0) })
            val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btns.addView(smallBtn("Salin", Ui.SECONDARY) { copyText("KEY", e.key) })
            btns.addView(smallBtn("Hapus", Ui.ERR) { Auth.removeHistory(this, e.key); renderHistory() })
            row.addView(btns)
            histBox.addView(row)
        }
    }

    // --------------------------------------------------- logika (tidak diubah)

    private fun toast(s: String) = Themed.toast(this, s)

    private fun save() {
        Store.put(
            this,
            "k1" to fields[0].text.toString(), "k2" to fields[1].text.toString(),
            "k3" to fields[2].text.toString(), "k4" to fields[3].text.toString(),
            "k5" to fields[4].text.toString(),
            "k5_prov" to V5_PROVS[v5ProvIdx].first,
            "k5_model" to v5Model.text.toString(),
            "k5_url" to v5Url.text.toString(),
            "m_gemini" to mGemini.text.toString(), "m_groq" to mGroq.text.toString(),
            "m_groq_v" to mGroqV.text.toString(), "m_or" to mOr.text.toString(),
            "phone" to phone.text.toString()
        )
    }

    private fun startBot() {
        save()
        val ph = phone.text.toString().trim()
        if (ph.isEmpty()) { toast("Isi nomor WhatsApp dulu"); return }
        startForegroundService(Intent(this, BotService::class.java).putExtra("phone", ph))
    }

    private fun startOverlay() {
        save()
        if (!Settings.canDrawOverlays(this)) {
            toast("Izinkan 'Tampil di atas aplikasi lain', lalu kembali dan tekan lagi")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        startForegroundService(Intent(this, OverlayService::class.java))
        moveTaskToBack(true)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req in Dashboard.REQ_BANNER..Dashboard.REQ_AVATAR) {
            val uri = data?.data
            if (res == RESULT_OK && uri != null) {
                dash.handlePicked(req, uri) {
                    save()
                    intent.putExtra("settings", true)
                    recreate()
                }
            }
            return
        }
    }

    private fun pickMedia(req: Int) {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            when (req) {
                Dashboard.REQ_AVATAR -> type = "image/*"
                else -> { type = "*/*"; putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*")) }
            }
        }
        @Suppress("DEPRECATION")
        startActivityForResult(Intent.createChooser(i, "Pilih file"), req)
    }

    private fun confirmReset() {
        Themed.dialog(this, "Tautkan ulang?") { box, dlg ->
            box.addView(Ui.text(this, "Sesi lama dihapus dari HP ini. Aplikasi akan menutup sendiri. Setelah itu buka lagi, tekan Mulai Bot WhatsApp, lalu minta kode tautan baru.", 13.5f, Ui.TEXT2))
            box.addView(Themed.option(this, "Ya, reset") { dlg.dismiss(); resetSession() })
            box.addView(Themed.option(this, "Batal") { dlg.dismiss() })
        }
    }

    private fun resetSession() {
        stopService(Intent(this, BotService::class.java))
        try { Native.stopWhatsApp() } catch (_: Throwable) {}
        filesDir.listFiles()?.filter { it.name.startsWith("whatsapp.db") }?.forEach { it.delete() }
        toast("Sesi direset. Buka aplikasi lagi lalu tekan Mulai Bot WhatsApp.")
        ui.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 1500)
    }

    private var startingSince = 0L

    private fun applyState(state: String, badgeText: String, color: Int) {
        Ui.setPill(this, badge, badgeText, color)
        dot.background = Ui.round(this, color, 6)
        if (state == lastState) return
        lastState = state
        pulse?.cancel()
        dot.alpha = 1f
        if (state == "CONNECTING") {
            pulse = ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.25f).apply {
                duration = 800
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                start()
            }
        }
    }

    private fun refreshStatus() {
        val s = try { Native.waStatus() } catch (t: Throwable) { "ERROR:${t.message}" }
        if (s != "STARTING") startingSince = 0L

        var title: String
        var detail: String
        var detailColor = Ui.TEXT2
        var code = ""

        when {
            s.isEmpty() -> {
                applyState("OFFLINE", "OFFLINE", Ui.ERR)
                title = "Bot belum berjalan"
                detail = "Bot WhatsApp belum berjalan."
            }
            s == "STARTING" -> {
                applyState("CONNECTING", "CONNECTING", Ui.SECONDARY)
                if (startingSince == 0L) startingSince = System.currentTimeMillis()
                title = "Memulai..."
                detail = if (System.currentTimeMillis() - startingSince > 25000)
                    "Masih memulai... Kalau kamu sudah keluar (log out) dari Perangkat Tertaut di WhatsApp, tekan 'Tautkan Ulang (Reset Sesi WhatsApp)' lalu minta kode baru."
                else "Memulai..."
            }
            s.startsWith("CODE:") -> {
                applyState("CONNECTING", "CONNECTING", Ui.SECONDARY)
                code = s.removePrefix("CODE:")
                title = "Menunggu penautan"
                detail = "Kode tautan: $code\n\nBuka WhatsApp > Perangkat tertaut > Tautkan perangkat > Tautkan dengan nomor telepon, lalu masukkan kode ini."
            }
            s.startsWith("QR:") -> {
                applyState("CONNECTING", "CONNECTING", Ui.SECONDARY)
                title = "Menunggu penautan"
                detail = "Menunggu penautan. Gunakan kode tautan (isi nomor WhatsApp lalu mulai ulang bot)."
            }
            s == "CONNECTED" -> {
                applyState("ONLINE", "ONLINE", Ui.OK)
                title = "Terhubung"
                detail = "Terhubung. Buka chat 'Kirim pesan ke diri sendiri' di WhatsApp dan ketik pertanyaanmu. Ketik /reset untuk hapus riwayat."
            }
            else -> {
                applyState("OFFLINE", "OFFLINE", Ui.ERR)
                title = "Terjadi masalah"
                detail = s
                detailColor = Ui.ERR
            }
        }

        statusTitle.text = title
        if (statusDetail.text.toString() != detail) statusDetail.text = detail
        statusDetail.setTextColor(detailColor)

        if (code.isNotEmpty()) {
            if (codeText.text.toString() != code) codeText.text = code
            codeBox.visibility = View.VISIBLE
        } else {
            codeBox.visibility = View.GONE
        }

        val d = try { Native.waDebug() } catch (t: Throwable) { "" }
        if (d.isNotEmpty()) {
            if (debugText.text.toString() != d) debugText.text = d
            debugBox.visibility = View.VISIBLE
        } else {
            debugBox.visibility = View.GONE
        }
    }

    override fun onResume() {
        super.onResume()
        if (Auth.current(this) == null) { goLogin(); return }
        ui.post(poll)
        if (::dash.isInitialized) dash.resume()
    }
    override fun onPause() {
        ui.removeCallbacks(poll)
        if (::dash.isInitialized) dash.pause()
        super.onPause()
    }
    override fun onDestroy() {
        if (::dash.isInitialized) dash.destroy()
        super.onDestroy()
    }
}
