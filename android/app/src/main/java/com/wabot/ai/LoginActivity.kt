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
        if (Auth.current(this) != null) { goMain(); return }

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val blue = Color.parseColor("#0047C8")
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
            setTextColor(Color.parseColor("#0A5CFF"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(40))
        })

        val input = EditText(this).apply {
            hint = "Masukkan KEY AI CBT PALZzz Mu"
            setHintTextColor(Color.parseColor("#4DA6FF"))
            setTextColor(Color.WHITE)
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

        col.addView(Ui.button(this, "EnteR>_", Ui.round(this, blue, 22), Color.WHITE, heightDp = 60) { doLogin() }.apply {
            typeface = serifBold
            textSize = 22f
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(14)
        })
        col.addView(err)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFillViewport = true
            addView(col, ViewGroup.LayoutParams(Ui.MATCH, Ui.MATCH))
        })
    }

    private fun goMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
