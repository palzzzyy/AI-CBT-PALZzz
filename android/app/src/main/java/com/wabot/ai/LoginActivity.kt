package com.wabot.ai

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class LoginActivity : Activity() {
    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        if (Auth.current(this) != null) { goMain(); return }

        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val blue = Ui.PRIMARY
        val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(24), dp(28), dp(24))
        }
        col.addView(TextView(this).apply {
            text = "AI CBT PALZzz"
            textSize = 34f
            typeface = serifBold
            setTextColor(Ui.SECONDARY)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(40))
        })

        val input = EditText(this).apply {
            hint = "Masukkan KEY AI CBT PALZzz Mu"
            setHintTextColor(Ui.tint(Ui.ON, 0xAA))
            setTextColor(Ui.ON)
            textSize = 17f
            typeface = serifBold
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = Ui.round(this@LoginActivity, blue, 22)
            setPadding(dp(22), 0, dp(22), 0)
            layoutParams = LinearLayout.LayoutParams(Ui.MATCH, dp(60))
        }
        col.addView(input)

        val err = TextView(this).apply {
            textSize = 14f
            setTextColor(Ui.ERR)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
            visibility = android.view.View.GONE
        }
        if (Auth.lastError.isNotEmpty()) { err.text = Auth.lastError; err.visibility = android.view.View.VISIBLE }

        fun doLogin() {
            val r = Auth.login(this, input.text.toString())
            if (r.session != null) goMain()
            else { err.text = r.error ?: "KEY tidak valid"; err.visibility = android.view.View.VISIBLE }
        }
        input.setOnEditorActionListener { _, _, _ -> doLogin(); true }

        col.addView(Ui.button(this, "EnteR>_", Ui.round(this, blue, 22), Ui.ON, heightDp = 60) { doLogin() }.apply {
            typeface = serifBold
            textSize = 22f
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(14)
        })
        col.addView(err)

        Ui.applyFont(col)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            isFillViewport = true
            addView(col, ViewGroup.LayoutParams(Ui.MATCH, Ui.MATCH))
        })
    }

    private fun goMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
