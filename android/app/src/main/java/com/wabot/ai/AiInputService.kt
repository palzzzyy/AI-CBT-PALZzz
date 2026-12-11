package com.wabot.ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs
import kotlin.math.max

/**
 * Sensor kontroler untuk AI Control Game (layanan Aksesibilitas, OPSIONAL, HANYA MENGAMATI).
 *
 *  - Tombol gamepad / keyboard fisik: onKeyEvent() selalu mengembalikan false, jadi tombol tetap
 *    diteruskan ke game tanpa diubah. Kode tombol TIDAK disimpan; hanya dicatat "ada aktivitas".
 *  - Joystick analog: Android 15+ (API 35) mengizinkan layanan "mengamati" MotionEvent joystick
 *    tanpa mengambilnya dari game (setObservedMotionEventSources). Di Android lebih lama hanya tombol
 *    yang terbaca, karena mengambil event joystick akan membuat game tidak menerimanya.
 *  - Joystick virtual di layar game (FF/MLBB) adalah bagian dari game; tidak bisa dibaca aplikasi lain.
 *  - Filter hanya aktif saat AI Control Game berjalan. Tidak membaca isi layar, tidak mengirim input.
 */
class AiInputService : AccessibilityService() {
    companion object {
        @Volatile var connected = false
            private set
        @Volatile private var instance: AiInputService? = null
        @Volatile private var watching = false

        /** true bila sistem mendukung pengamatan joystick analog (Android 15+). */
        val stickSupported: Boolean get() = Build.VERSION.SDK_INT >= 35

        fun setWatching(on: Boolean) {
            watching = on
            instance?.let { s -> s.applyInfo() }
        }

        fun isEnabled(c: Context): Boolean {
            if (connected) return true
            val list = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return list.split(':').any { it.equals("${c.packageName}/${AiInputService::class.java.name}", true) || it.equals("${c.packageName}/.AiInputService", true) }
        }

        fun openSettings(c: Context) {
            try { c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
        }

        private const val DEADZONE = 0.18f
    }

    private var lastStickSignal = 0L

    override fun onServiceConnected() {
        instance = this
        connected = true
        applyInfo()
        AiControlStore.ping()
    }

    /** Pasang/lepas filter sesuai status AI Control Game. */
    fun applyInfo() {
        try {
            val info = serviceInfo ?: return
            info.flags = if (watching) info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            else info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
            if (Build.VERSION.SDK_INT >= 35) {
                val src = if (watching) InputDevice.SOURCE_JOYSTICK else 0
                // urutan penting: sumber yang diamati harus bagian dari motionEventSources
                info.motionEventSources = src
                try {
                    AccessibilityServiceInfo::class.java
                        .getMethod("setObservedMotionEventSources", Int::class.javaPrimitiveType)
                        .invoke(info, src)
                } catch (_: Throwable) {
                    info.motionEventSources = 0 // tanpa mode amati, jangan ambil event joystick dari game
                }
            }
            serviceInfo = info
        } catch (_: Throwable) {}
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (watching && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val src = event.source
            val pad = KeyEvent.isGamepadButton(event.keyCode) ||
                (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                (src and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
            val external = event.device?.let { d -> !d.isVirtual && (Build.VERSION.SDK_INT < 29 || d.isExternal) } ?: false
            when {
                pad -> AiControlService.signal(AiControlService.SIG_PAD)
                external -> AiControlService.signal(AiControlService.SIG_KEY)
                // tombol bawaan HP (volume dll) tidak dihitung sebagai bermain
            }
        }
        return false // jangan pernah menahan tombol: tetap diteruskan ke game
    }

    override fun onMotionEvent(event: MotionEvent) {
        if (!watching) return
        if ((event.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) return
        var m = 0f
        for (axis in intArrayOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ,
            MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER)) {
            m = max(m, abs(event.getAxisValue(axis)))
        }
        if (m < DEADZONE) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastStickSignal < 100L) return // cukup 10x per detik
        lastStickSignal = now
        AiControlService.signal(AiControlService.SIG_STICK, m)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        connected = false
        AiControlStore.ping()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        connected = false
        super.onDestroy()
    }
}
