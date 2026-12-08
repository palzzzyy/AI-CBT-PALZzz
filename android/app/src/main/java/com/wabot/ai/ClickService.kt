package com.wabot.ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Layanan Aksesibilitas: hanya dipakai untuk mengirim ketukan/geseran (tidak membaca isi layar). */
class ClickService : AccessibilityService() {
    companion object {
        @Volatile var instance: ClickService? = null
    }

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }

    /** Kirim satu gestur dan tunggu selesai (dipanggil dari thread latar, bukan thread utama). */
    fun gesture(path: Path, durMs: Long): Boolean {
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durMs.coerceAtLeast(1)))
            .build()
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        val posted = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { ok.set(true); latch.countDown() }
            override fun onCancelled(gestureDescription: GestureDescription?) { latch.countDown() }
        }, null)
        if (!posted) return false
        latch.await(durMs + 1500, TimeUnit.MILLISECONDS)
        return ok.get()
    }
}

/** Ketuk/geser: pakai Layanan Aksesibilitas bila aktif, kalau tidak pakai ADB nirkabel (bila sudah terhubung). */
object Gesture {
    fun available(): Boolean = ClickService.instance != null || AdbHelper.connected

    fun tap(c: Context, x: Int, y: Int): Boolean {
        val s = ClickService.instance
        if (s != null) {
            val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            return s.gesture(p, 25)
        }
        return try { AdbHelper.exec(c, "input tap $x $y"); true } catch (_: Throwable) { false }
    }

    fun swipe(c: Context, x1: Int, y1: Int, x2: Int, y2: Int, durMs: Long): Boolean {
        val s = ClickService.instance
        if (s != null) {
            val p = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
            return s.gesture(p, durMs)
        }
        return try { AdbHelper.exec(c, "input swipe $x1 $y1 $x2 $y2 $durMs"); true } catch (_: Throwable) { false }
    }
}
