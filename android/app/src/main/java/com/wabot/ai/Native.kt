package com.wabot.ai

object Native {
    init { System.loadLibrary("wabot_core") }

    external fun setConfig(json: String)
    external fun ask(prompt: String): String
    external fun askImage(jpeg: ByteArray): String
    external fun askInject(jpeg: ByteArray): String
    external fun startWhatsApp(dataDir: String, phone: String)
    external fun stopWhatsApp()
    external fun waStatus(): String
    external fun waDebug(): String
}
