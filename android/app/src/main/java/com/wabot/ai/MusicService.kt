package com.wabot.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * Keadaan pemutar yang dibagi antara layar AURALYX dan [MusicService].
 * Semua perubahan dilakukan di thread utama; layar mendengarkan lewat [listeners].
 */
object Player {
    @Volatile var svc: MusicService? = null
    var queue: List<Track> = emptyList()
    var index = -1
    var playing = false
    var preparing = false
    var shuffle = false
    var repeat = 0 // 0 = mati, 1 = ulangi semua, 2 = ulangi satu
    var speed = 1f
    var error: String? = null
    var sleepAtMs = 0L

    val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    val current: Track? get() = queue.getOrNull(index)

    fun changed() { main.post { listeners.forEach { try { it() } catch (_: Throwable) {} } } }

    fun position(): Int = svc?.positionMs() ?: 0
    fun duration(): Int = svc?.durationMs() ?: (current?.durationMs ?: 0L).toInt()

    private fun send(c: Context, action: String) {
        c.startForegroundService(Intent(c, MusicService::class.java).setAction(action))
    }

    fun play(c: Context, list: List<Track>, start: Int) {
        if (list.isEmpty()) return
        queue = list.toList()
        index = start.coerceIn(0, list.size - 1)
        error = null
        send(c, MusicService.ACTION_LOAD)
    }

    fun jump(c: Context, i: Int) {
        if (i !in queue.indices) return
        index = i
        error = null
        val s = svc
        if (s != null) s.playIndex(i) else send(c, MusicService.ACTION_LOAD)
    }

    fun enqueue(c: Context, t: Track, next: Boolean) {
        if (queue.isEmpty() || index < 0) { play(c, listOf(t), 0); return }
        val l = queue.toMutableList()
        if (next) l.add(index + 1, t) else l.add(t)
        queue = l
        changed()
    }

    fun toggle(c: Context) {
        val s = svc
        if (s != null) s.togglePlay() else if (queue.isNotEmpty()) send(c, MusicService.ACTION_LOAD)
    }

    fun next() { svc?.next(false) }
    fun prev() { svc?.prev() }
    fun seek(ms: Int) { svc?.seek(ms) }
    fun changeSpeed(s: Float) { speed = s; svc?.applySpeedNow(); changed() }
    fun setSleep(min: Int) { svc?.setSleep(min) }
    fun toggleShuffle() { shuffle = !shuffle; changed() }
    fun cycleRepeat() { repeat = (repeat + 1) % 3; changed() }
}

class MusicService : Service() {
    companion object {
        const val ACTION_LOAD = "com.wabot.ai.MUSIC_LOAD"
        const val ACTION_TOGGLE = "com.wabot.ai.MUSIC_TOGGLE"
        const val ACTION_NEXT = "com.wabot.ai.MUSIC_NEXT"
        const val ACTION_PREV = "com.wabot.ai.MUSIC_PREV"
        const val ACTION_STOP = "com.wabot.ai.MUSIC_STOP"
        private const val CH = "auralyx"
        private const val NID = 7
        private const val UA = "AURALYX/1.0 (Android)"
        private const val IDLE_STOP_MS = 30 * 60_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val artIo = Executors.newSingleThreadExecutor()
    private var mp: MediaPlayer? = null
    private var prepared = false
    private var token = 0
    private var errStreak = 0
    private var artBmp: Bitmap? = null
    private var fgStarted = false
    private var resumeOnFocus = false
    private var focus: AudioFocusRequest? = null
    private lateinit var session: MediaSession
    private lateinit var am: AudioManager

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pause()
        }
    }
    private val idleStop = Runnable { stopAll() }
    private val sleepStop = Runnable { Player.sleepAtMs = 0L; stopAll() }
    private val tick = object : Runnable {
        override fun run() {
            savePos()
            main.postDelayed(this, 5000)
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> { resumeOnFocus = false; pause() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { if (Player.playing) { resumeOnFocus = true; pause() } }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> { try { mp?.setVolume(0.25f, 0.25f) } catch (_: Throwable) {} }
            AudioManager.AUDIOFOCUS_GAIN -> {
                try { mp?.setVolume(1f, 1f) } catch (_: Throwable) {}
                if (resumeOnFocus) { resumeOnFocus = false; resume() }
            }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Theme.load(this)
        Player.svc = this
        am = getSystemService(AudioManager::class.java)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CH, "AURALYX Musik", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "AURALYX").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { resume() }
                override fun onPause() { pause() }
                override fun onSkipToNext() { next(false) }
                override fun onSkipToPrevious() { prev() }
                override fun onSeekTo(pos: Long) { seek(pos.toInt()) }
                override fun onStop() { stopAll() }
            })
            isActive = true
        }
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val a = intent?.action
        if (a != ACTION_LOAD && Player.current == null) { stopSelf(); return START_NOT_STICKY }
        when (a) {
            ACTION_LOAD -> { ensureForeground(); playIndex(Player.index) }
            ACTION_TOGGLE -> togglePlay()
            ACTION_NEXT -> next(false)
            ACTION_PREV -> prev()
            ACTION_STOP -> stopAll()
            else -> ensureForeground()
        }
        return START_NOT_STICKY
    }

    // ------------------------------------------------------------------ kontrol

    fun playIndex(i: Int) {
        val t = Player.queue.getOrNull(i) ?: return
        savePos()
        Player.index = i
        Player.preparing = true
        Player.playing = false
        Player.error = null
        ensureForeground()
        val my = ++token
        releasePlayer()
        main.removeCallbacks(idleStop)
        state(); updateNotif(); Player.changed()
        io.execute {
            val url = try { AuralyxApi.resolveUrl(t) } catch (_: Throwable) { t.url }
            main.post { if (my == token) startPlayer(t, url) }
        }
    }

    private fun startPlayer(t: Track, url: String) {
        requestFocus()
        val p = MediaPlayer()
        mp = p
        prepared = false
        try {
            p.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            p.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            p.setDataSource(applicationContext, Uri.parse(url), mapOf("User-Agent" to UA))
            p.setOnPreparedListener { m ->
                if (mp === m) {
                    prepared = true
                    errStreak = 0
                    Player.preparing = false
                    if (t.isPodcast) {
                        val at = AuralyxStore.getPos(this, t.id)
                        if (at > 3000 && at < m.duration - 8000) m.seekTo(at)
                    }
                    m.start()
                    Player.playing = true
                    applySpeed()
                    AuralyxStore.addRecent(this, t)
                    onStarted(t)
                }
            }
            p.setOnCompletionListener { m -> if (mp === m) onComplete() }
            p.setOnErrorListener { m, what, _ -> if (mp === m) onError(what); true }
            p.prepareAsync()
        } catch (_: Exception) {
            onError(-1)
        }
    }

    private fun onStarted(t: Track) {
        main.removeCallbacks(idleStop)
        main.removeCallbacks(tick)
        main.postDelayed(tick, 5000)
        updateMeta(t)
        state(); updateNotif(); Player.changed()
        loadArtAsync(t)
    }

    private fun onComplete() {
        val t = Player.current
        if (t != null && t.isPodcast) AuralyxStore.setPos(this, t.id, 0)
        if (Player.repeat == 2) {
            try { mp?.seekTo(0); mp?.start() } catch (_: Throwable) {}
            return
        }
        next(true)
    }

    private fun onError(what: Int) {
        Player.preparing = false
        Player.playing = false
        Player.error = "Tidak bisa memutar lagu ini (kode $what). Cek koneksi internet."
        errStreak++
        releasePlayer()
        main.removeCallbacks(tick)
        state(); updateNotif(); Player.changed()
        if (errStreak < 3 && Player.queue.size > 1) main.postDelayed({ next(true) }, 900)
    }

    fun togglePlay() { if (Player.playing) pause() else resume() }

    fun pause() {
        val p = mp
        try { if (p != null && prepared && p.isPlaying) p.pause() } catch (_: Throwable) {}
        savePos()
        Player.playing = false
        main.removeCallbacks(tick)
        main.removeCallbacks(idleStop)
        main.postDelayed(idleStop, IDLE_STOP_MS)
        state(); updateNotif(); Player.changed()
    }

    fun resume() {
        val p = mp
        if (p == null || !prepared) {
            if (!Player.preparing) playIndex(Player.index)
            return
        }
        requestFocus()
        try { p.start() } catch (_: Throwable) { playIndex(Player.index); return }
        Player.playing = true
        applySpeed()
        main.removeCallbacks(idleStop)
        main.removeCallbacks(tick)
        main.postDelayed(tick, 5000)
        state(); updateNotif(); Player.changed()
    }

    fun next(auto: Boolean) {
        val q = Player.queue
        if (q.isEmpty()) return
        var i = Player.index
        if (Player.shuffle && q.size > 1) {
            do { i = Random.nextInt(q.size) } while (i == Player.index)
        } else {
            i++
            if (i >= q.size) {
                if (Player.repeat == 1 || !auto) i = 0 else { finishQueue(); return }
            }
        }
        playIndex(i)
    }

    fun prev() {
        if (positionMs() > 3000) { seek(0); return }
        var i = Player.index - 1
        if (i < 0) i = if (Player.repeat == 1) Player.queue.size - 1 else 0
        playIndex(i)
    }

    private fun finishQueue() {
        savePos()
        releasePlayer()
        Player.playing = false
        Player.preparing = false
        main.removeCallbacks(tick)
        main.postDelayed(idleStop, IDLE_STOP_MS)
        state(); updateNotif(); Player.changed()
    }

    fun seek(ms: Int) {
        try { if (prepared) mp?.seekTo(ms) } catch (_: Throwable) {}
        state()
    }

    fun setSleep(min: Int) {
        main.removeCallbacks(sleepStop)
        if (min > 0) {
            main.postDelayed(sleepStop, min * 60_000L)
            Player.sleepAtMs = System.currentTimeMillis() + min * 60_000L
        } else Player.sleepAtMs = 0L
        Player.changed()
    }

    fun applySpeedNow() { applySpeed(); state() }

    private fun applySpeed() {
        val p = mp ?: return
        if (!prepared) return
        try {
            val pp = p.playbackParams
            if (pp.speed != Player.speed && Player.playing) p.playbackParams = pp.setSpeed(Player.speed)
        } catch (_: Throwable) {}
    }

    fun positionMs(): Int = try { if (prepared) (mp?.currentPosition ?: 0) else 0 } catch (_: Throwable) { 0 }

    fun durationMs(): Int = try {
        val d = if (prepared) (mp?.duration ?: 0) else 0
        if (d > 0) d else (Player.current?.durationMs ?: 0L).toInt()
    } catch (_: Throwable) { 0 }

    private fun savePos() {
        val t = Player.current ?: return
        if (!t.isPodcast || !prepared) return
        val pos = positionMs()
        val dur = durationMs()
        AuralyxStore.setPos(this, t.id, if (dur > 0 && pos > dur - 10_000) 0 else pos)
    }

    fun stopAll() {
        token++
        savePos()
        releasePlayer()
        abandonFocus()
        main.removeCallbacksAndMessages(null)
        Player.playing = false
        Player.preparing = false
        Player.sleepAtMs = 0L
        Player.changed()
        stopForeground(STOP_FOREGROUND_REMOVE)
        fgStarted = false
        stopSelf()
    }

    private fun releasePlayer() {
        try { mp?.release() } catch (_: Throwable) {}
        mp = null
        prepared = false
    }

    // ------------------------------------------------------------------ audio focus

    private fun requestFocus() {
        val req = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            .setOnAudioFocusChangeListener(focusListener)
            .build().also { focus = it }
        am.requestAudioFocus(req)
    }

    private fun abandonFocus() {
        focus?.let { am.abandonAudioFocusRequest(it) }
        focus = null
    }

    // ------------------------------------------------------------------ sesi media & notifikasi

    private fun state() {
        val st = when {
            Player.preparing -> PlaybackState.STATE_BUFFERING
            Player.playing -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP
        session.setPlaybackState(
            PlaybackState.Builder().setActions(actions)
                .setState(st, positionMs().toLong(), if (Player.playing) Player.speed else 0f).build()
        )
    }

    private fun updateMeta(t: Track) {
        val b = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs().toLong())
        artBmp?.let { b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        session.setMetadata(b.build())
    }

    private fun loadArtAsync(t: Track) {
        artBmp = null
        if (t.art.isBlank()) return
        artIo.execute {
            val b = AuralyxImages.fetchBlocking(t.art)
            main.post {
                if (b != null && Player.current?.id == t.id) {
                    artBmp = b
                    updateMeta(t)
                    updateNotif()
                }
            }
        }
    }

    private fun act(a: String, code: Int): PendingIntent = PendingIntent.getService(
        this, code, Intent(this, MusicService::class.java).setAction(a),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotification(): Notification {
        val t = Player.current
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, AuralyxActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        fun action(icon: Int, label: String, pi: PendingIntent) =
            Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build()
        val sub = Player.error ?: if (Player.preparing) "Memuat..." else (t?.artist ?: "")
        val b = Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(t?.title ?: "AURALYX")
            .setContentText(sub)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(Player.playing)
        artBmp?.let { b.setLargeIcon(it) }
        b.addAction(action(android.R.drawable.ic_media_previous, "Sebelumnya", act(ACTION_PREV, 1)))
        b.addAction(
            if (Player.playing) action(android.R.drawable.ic_media_pause, "Jeda", act(ACTION_TOGGLE, 2))
            else action(android.R.drawable.ic_media_play, "Putar", act(ACTION_TOGGLE, 2))
        )
        b.addAction(action(android.R.drawable.ic_media_next, "Berikutnya", act(ACTION_NEXT, 3)))
        b.addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Tutup", act(ACTION_STOP, 4)))
        b.setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
        return b.build()
    }

    private fun ensureForeground() {
        if (fgStarted) return
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NID, n)
        fgStarted = true
    }

    private fun updateNotif() {
        if (!fgStarted) return
        getSystemService(NotificationManager::class.java).notify(NID, buildNotification())
    }

    /** Aplikasi digeser dari daftar "baru dibuka": musik TETAP berjalan (sengaja tidak berhenti). */
    override fun onTaskRemoved(rootIntent: Intent?) { super.onTaskRemoved(rootIntent) }

    override fun onDestroy() {
        Player.svc = null
        main.removeCallbacksAndMessages(null)
        releasePlayer()
        try { session.release() } catch (_: Throwable) {}
        try { unregisterReceiver(noisy) } catch (_: Throwable) {}
        io.shutdownNow()
        artIo.shutdownNow()
        Player.playing = false
        Player.preparing = false
        Player.changed()
        super.onDestroy()
    }
}
