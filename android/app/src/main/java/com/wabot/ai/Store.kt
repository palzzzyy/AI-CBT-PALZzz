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

    // V1=Groq, V2=Gemini, V3=Cohere, V4=OpenRouter, V5=AI apa saja (+ provider/model/url opsional)
    // [only] = hanya aktifkan satu penyedia ("groq","gemini","openrouter","custom"), sisanya dikosongkan.
    fun configJson(c: Context, only: String? = null): String {
        fun on(n: String) = only == null || only == n
        return JSONObject()
            .put("groq", if (on("groq")) get(c, "k1") else "")
            .put("gemini", if (on("gemini")) get(c, "k2") else "")
            .put("cohere", if (only == null) get(c, "k3") else "")
            .put("openrouter", if (on("openrouter")) get(c, "k4") else "")
            .put("custom", if (on("custom")) get(c, "k5") else "")
            .put("custom_provider", get(c, "k5_prov"))
            .put("custom_model", get(c, "k5_model"))
            .put("custom_url", get(c, "k5_url"))
            .put("gemini_model", get(c, "m_gemini"))
            .put("groq_model", get(c, "m_groq"))
            .put("groq_vision_model", get(c, "m_groq_v"))
            .put("openrouter_model", get(c, "m_or"))
            .toString()
    }
}
