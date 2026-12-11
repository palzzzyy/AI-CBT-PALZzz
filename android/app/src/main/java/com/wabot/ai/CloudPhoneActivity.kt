package com.wabot.ai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Menu Cloud Phone: pintasan ke layanan HP Android virtual di cloud.
 * Aplikasi tidak menjalankan cloud phone sendiri; menu ini membuka aplikasi/situs layanannya.
 */
class CloudPhoneActivity : Activity() {

    private class Service(val name: String, val keyword: String, val desc: String, val web: String, val emoji: String)

    private val services = listOf(
        Service("Redfinger", "redfinger", "Cloud phone Android 24 jam, cocok untuk game & aplikasi yang harus tetap jalan.", "https://www.cloudemulator.net", "☁️"),
        Service("UgPhone", "ugphone", "Cloud phone dengan pilihan spesifikasi dan masa sewa fleksibel.", "https://www.ugphone.com", "📱"),
        Service("VMOS Cloud", "vmos", "HP Android virtual di cloud dari pembuat VMOS.", "https://www.vmoscloud.com", "🛰️")
    )

    private lateinit var list: LinearLayout

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun toast(s: String) = Themed.toast(this, s)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        if (Auth.current(this) == null) { finish(); return }
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        @Suppress("DEPRECATION")
        if (Theme.cur.light) window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG) }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(16), dp(10))
        }
        top.addView(Ui.text(this, "‹", 30f, Ui.TEXT, true).apply {
            setPadding(dp(12), 0, dp(12), dp(4)); setOnClickListener { finish() }
        })
        top.addView(Ui.text(this, "☁️ Cloud Phone", 20f, Ui.TEXT, true))
        main.addView(top)
        val sv = ScrollView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(24)) }
        sv.addView(list)
        main.addView(sv, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        setContentView(main)
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized) render()
    }

    // ------------------------------------------------------------------ tampilan

    private fun render() {
        list.removeAllViews()
        val info = Ui.card(this)
        info.addView(Ui.text(this, "Apa itu cloud phone?", 16f, Ui.TEXT, true))
        info.addView(Ui.text(this, "HP Android virtual yang berjalan di server dan bisa kamu kendalikan dari HP ini, " +
            "misalnya agar game atau aplikasi tetap jalan saat HP-mu mati. Akun dan sewa diatur di layanan masing-masing; " +
            "menu ini hanya pintasan untuk membukanya.", 13.5f, Ui.TEXT2).apply { setLineSpacing(0f, 1.2f); setPadding(0, dp(6), 0, 0) })
        list.addView(info)

        list.addView(section("HP kedua milikku"))
        val mine = Ui.card(this)
        mine.addView(Ui.text(this, "📱 Cloud Phone dari HP bekas", 16.5f, Ui.TEXT, true))
        mine.addView(Ui.text(this, if (RemoteAdb.configured(this)) "Tersimpan: ${RemoteAdb.host(this)}:${RemoteAdb.port(this)}"
            else "Jadikan HP Android kedua sebagai cloud phone: pasang APK dari HP ini, jalankan game, lalu tinggal AFK. " +
                "Game tetap online di HP kedua walau aplikasi ini ditutup.", 13.5f, Ui.TEXT2).apply { setPadding(0, dp(6), 0, 0); setLineSpacing(0f, 1.15f) })
        mine.addView(Ui.button(this, if (RemoteAdb.configured(this)) "Buka HP kedua" else "Siapkan HP kedua",
            Ui.round(this, Ui.PRIMARY, 14), Ui.ON, heightDp = 46) { startActivity(Intent(this, CloudRemoteActivity::class.java)) },
            LinearLayout.LayoutParams(Ui.MATCH, dp(46)).apply { topMargin = dp(12) })
        list.addView(mine)

        list.addView(section("Layanan cloud phone berbayar"))
        for (s in services) list.addView(serviceCard(s.name, s.desc, s.emoji, findApp(s.keyword), s.web, true, null))

        list.addView(section("Layanan milikku"))
        val custom = loadCustom()
        if (custom.isEmpty()) list.addView(Ui.text(this, "Belum ada. Tambahkan layanan cloud phone lain dengan link situs atau nama aplikasinya.", 13.5f, Ui.TEXT2)
            .apply { setPadding(dp(4), dp(4), dp(4), dp(8)) })
        custom.forEachIndexed { i, (name, link) ->
            val isWeb = link.startsWith("http://") || link.startsWith("https://")
            val app = if (isWeb) null else findApp(link)
            list.addView(serviceCard(name, if (isWeb) link else "Aplikasi: $link", "🔗", app, if (isWeb) link else "", !isWeb, i))
        }
        list.addView(Ui.button(this, "+ Tambah layanan lain", Ui.round(this, Ui.CARD, 16, Ui.PRIMARY, 1), Ui.PRIMARY) { addCustom() })
    }

    private fun section(t: String) = Ui.text(this, t, 14f, Ui.TEXT2, true).apply { setPadding(dp(4), dp(10), 0, dp(8)) }

    private fun serviceCard(name: String, desc: String, emoji: String, app: Pair<String, Drawable?>?, web: String, canInstall: Boolean, customIdx: Int?): View {
        val c = Ui.card(this)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val iconBox = FrameLayout(this).apply { background = Ui.round(this@CloudPhoneActivity, Ui.tint(Ui.PRIMARY, 0x22), 14) }
        if (app?.second != null) iconBox.addView(ImageView(this).apply { setImageDrawable(app.second) }, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
        else iconBox.addView(TextView(this).apply { text = emoji; textSize = 24f; gravity = Gravity.CENTER }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        row.addView(iconBox, LinearLayout.LayoutParams(dp(52), dp(52)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        col.addView(Ui.text(this, name, 16.5f, Ui.TEXT, true))
        val status = when {
            app != null -> "● Terpasang"
            web.isNotEmpty() && !canInstall -> "● Situs web"
            else -> "○ Belum terpasang"
        }
        col.addView(Ui.text(this, status, 12.5f, if (app != null) Ui.PRIMARY else Ui.TEXT2, true).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        c.addView(row)
        c.addView(Ui.text(this, desc, 13.5f, Ui.TEXT2).apply { setPadding(0, dp(10), 0, 0); setLineSpacing(0f, 1.15f) })

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun add(label: String, primary: Boolean, click: () -> Unit) {
            val bt = Ui.button(this, label,
                if (primary) Ui.round(this, Ui.PRIMARY, 14) else Ui.round(this, Ui.CARD, 14, Ui.PRIMARY, 1),
                if (primary) Ui.ON else Ui.PRIMARY, heightDp = 44, onClick = click)
            btns.addView(bt, LinearLayout.LayoutParams(0, dp(44), 1f).apply { topMargin = dp(12); if (btns.childCount > 0) leftMargin = dp(8) })
        }
        when {
            app != null -> add("Buka aplikasi", true) { openPkg(app.first) }
            canInstall && customIdx == null -> add("Pasang", true) { openStore(name) }
        }
        if (web.isNotEmpty()) add(if (app == null && !canInstall) "Buka" else "Situs web", app == null && !canInstall) { openUrl(web) }
        if (customIdx != null) add("Hapus", false) { confirmDelete(customIdx, name) }
        c.addView(btns)
        return c
    }

    // ------------------------------------------------------------------ aksi

    /** Cari aplikasi terpasang yang nama paket atau labelnya memuat kata kunci. */
    private fun findApp(keyword: String): Pair<String, Drawable?>? {
        val k = keyword.lowercase().trim()
        if (k.isEmpty()) return null
        return try {
            val pm = packageManager
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            val acts = pm.queryIntentActivities(i, PackageManager.MATCH_ALL)
            val hit = acts.firstOrNull {
                val pkg = it.activityInfo.packageName
                pkg != packageName && (pkg.lowercase().contains(k) || it.loadLabel(pm).toString().lowercase().contains(k))
            } ?: return null
            Pair(hit.activityInfo.packageName, try { hit.loadIcon(pm) } catch (_: Throwable) { null })
        } catch (_: Throwable) { null }
    }

    private fun openPkg(pkg: String) {
        val li = packageManager.getLaunchIntentForPackage(pkg)
        if (li == null) { toast("Aplikasi tidak bisa dibuka"); return }
        startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun openStore(name: String) {
        val q = Uri.encode(name)
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=$q&c=apps"))) }
        catch (_: Throwable) { openUrl("https://play.google.com/store/search?q=$q&c=apps") }
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Throwable) { toast("Tidak ada browser untuk membuka link") }
    }

    // ------------------------------------------------------------------ layanan milik pengguna

    private fun loadCustom(): List<Pair<String, String>> =
        BoosterStore.str(this, "cp_custom").lines().mapNotNull {
            val p = it.split("|", limit = 2)
            if (p.size == 2 && p[0].isNotBlank() && p[1].isNotBlank()) Pair(p[0], p[1]) else null
        }

    private fun saveCustom(l: List<Pair<String, String>>) {
        BoosterStore.putStr(this, "cp_custom", l.joinToString("\n") { "${it.first}|${it.second}" })
    }

    private fun field(hint: String) = EditText(this).apply {
        this.hint = hint
        setTextColor(Ui.TEXT); setHintTextColor(Ui.TEXT2); textSize = 15f
        inputType = InputType.TYPE_CLASS_TEXT; setSingleLine(true)
        typeface = Typeface.DEFAULT
    }

    private fun addCustom() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = field("Nama layanan (mis. LDCloud)")
        val link = field("Link situs (https://…) atau nama aplikasinya")
        box.addView(name); box.addView(link)
        AlertDialog.Builder(this)
            .setTitle("Tambah layanan cloud phone")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val n = name.text.toString().trim().replace("|", " ")
                var l = link.text.toString().trim().replace("|", " ")
                if (n.isEmpty() || l.isEmpty()) { toast("Isi nama dan link dulu"); return@setPositiveButton }
                if (!l.startsWith("http") && !l.contains(" ") && (l.startsWith("www.") || l.contains("/"))) l = "https://$l"
                saveCustom(loadCustom() + Pair(n, l))
                render()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmDelete(i: Int, name: String) {
        AlertDialog.Builder(this)
            .setMessage("Hapus \"$name\" dari daftar?")
            .setPositiveButton("Hapus") { _, _ -> saveCustom(loadCustom().filterIndexed { k, _ -> k != i }); render() }
            .setNegativeButton("Batal", null)
            .show()
    }
}
