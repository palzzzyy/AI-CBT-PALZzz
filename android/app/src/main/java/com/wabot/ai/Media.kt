package com.wabot.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.ExifInterface
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import java.io.File

/** Penyimpanan media kustom (video banner, gambar dashboard, wallpaper). File disalin ke penyimpanan internal app. */
object Media {
    private fun dir(c: Context) = File(c.filesDir, "media").apply { mkdirs() }

    fun exists(path: String) = path.isNotEmpty() && File(path).exists()

    /** Salin file pilihan pengguna ke penyimpanan app (slot: banner / dash / wall). Mengembalikan path, atau null bila gagal. */
    fun importUri(c: Context, uri: Uri, slot: String): String? {
        val d = dir(c)
        val out = File(d, "${slot}_${System.currentTimeMillis()}")
        val ok = c.contentResolver.openInputStream(uri)?.use { i ->
            out.outputStream().use { o -> i.copyTo(o) }
            true
        } ?: false
        if (!ok || out.length() == 0L) { out.delete(); return null }
        d.listFiles()?.filter { it.name.startsWith("${slot}_") && it != out }?.forEach { it.delete() }
        return out.absolutePath
    }

    fun remove(path: String) { if (path.isNotEmpty()) File(path).delete() }

    /** Baca gambar dengan ukuran dibatasi (hemat memori) dan putar sesuai EXIF. */
    fun bitmap(path: String, maxSide: Int): Bitmap? {
        if (!exists(path)) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var ss = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / ss > maxSide) ss *= 2
            val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = ss }) ?: return null
            val rot = when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (rot == 0f) bmp
            else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot) }, true)
        } catch (_: Throwable) { null }
    }
}

/** Video berulang tanpa henti, memenuhi tampilan (center-crop). Dipakai untuk banner dan wallpaper. */
class LoopVideoView(c: Context) : TextureView(c), TextureView.SurfaceTextureListener {
    var muted = true
        set(v) { field = v; applyVolume() }

    private var path: String? = null
    private var mp: MediaPlayer? = null
    private var surface: Surface? = null
    private var vw = 0
    private var vh = 0
    private var wantPlay = true

    /** true = isi penuh lalu dipotong (wallpaper); false = muat utuh tanpa terpotong (banner). */
    var crop = true
        set(v) { field = v; fit() }

    init { surfaceTextureListener = this }

    fun setSource(p: String) {
        path = p
        if (isAvailable) startPlayer()
    }

    fun resume() {
        wantPlay = true
        val m = mp
        if (m == null) { if (isAvailable) startPlayer() }
        else try { if (!m.isPlaying) m.start() } catch (_: Exception) {}
    }

    fun pause() {
        wantPlay = false
        try { mp?.pause() } catch (_: Exception) {}
    }

    fun release() {
        try { mp?.release() } catch (_: Exception) {}
        mp = null
        surface?.release()
        surface = null
    }

    private fun applyVolume() {
        val v = if (muted) 0f else 1f
        try { mp?.setVolume(v, v) } catch (_: Exception) {}
    }

    private fun startPlayer() {
        val p = path ?: return
        val st = surfaceTexture ?: return
        release()
        try {
            surface = Surface(st)
            mp = MediaPlayer().apply {
                setDataSource(p)
                setSurface(surface)
                isLooping = true
                setOnVideoSizeChangedListener { _, w, h -> vw = w; vh = h; fit() }
                setOnPreparedListener { m -> applyVolume(); if (wantPlay) m.start() }
                setOnErrorListener { _, _, _ -> true }
                prepareAsync()
            }
            applyVolume()
        } catch (_: Throwable) { release() }
    }

    private fun fit() {
        val w = width.toFloat(); val h = height.toFloat()
        if (vw == 0 || vh == 0 || w == 0f || h == 0f) return
        val s = if (crop) maxOf(w / vw, h / vh) else minOf(w / vw, h / vh)
        setTransform(Matrix().apply { setScale(vw * s / w, vh * s / h, w / 2f, h / 2f) })
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { startPlayer() }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { fit() }
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { release(); return true }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
}
