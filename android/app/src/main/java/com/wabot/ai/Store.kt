package com.wabot.ai

import android.content.Context
import org.json.JSONObject

object Store {
    private fun p(c: Context) = c.getSharedPreferences("wabot", Context.MODE_PRIVATE)

    fun get(c: Context, k: String): String = p(c).getString(k, "") ?: ""

    fun put(c: Context, vararg kv: Pair<String, String>) {
        val e = p(c).edit()
        kv.forEach { e.putString(it.first, it.second.trim()) }
        e.apply()
    }

    // V1=Groq, V2=Gemini, V3=Cohere, V4=OpenRouter
    fun configJson(c: Context): String = JSONObject()
        .put("groq", get(c, "k1"))
        .put("gemini", get(c, "k2"))
        .put("cohere", get(c, "k3"))
        .put("openrouter", get(c, "k4"))
        .toString()
}
