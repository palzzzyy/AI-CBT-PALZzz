package com.wabot.ai

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import java.util.LinkedList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Menemukan port Debugging nirkabel lewat mDNS (NsdManager), seperti Shizuku:
 *  - [PAIRING] port "Pasangkan dengan kode pairing" (muncul hanya saat dialog kodenya terbuka)
 *  - [CONNECT] port koneksi utama Debugging nirkabel
 * MulticastLock dipegang selama mencari karena sebagian HP mengabaikan paket mDNS tanpa itu.
 */
object AdbDiscovery {
    const val PAIRING = "_adb-tls-pairing._tcp"
    const val CONNECT = "_adb-tls-connect._tcp"

    class Watch(c: Context, private val type: String, private val onPort: (Int?) -> Unit) {
        private val app = c.applicationContext
        private val nsd = app.getSystemService(Context.NSD_SERVICE) as NsdManager
        private val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        private val ui = Handler(Looper.getMainLooper())
        private val pending = LinkedList<NsdServiceInfo>()
        private val ports = LinkedHashMap<String, Int>()
        private var lock: WifiManager.MulticastLock? = null
        private var resolving = false
        @Volatile private var stopped = false
        private var started = false

        private val disc = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String?) {}
            override fun onStartDiscoveryFailed(t: String?, e: Int) {}
            override fun onStopDiscoveryFailed(t: String?, e: Int) {}
            override fun onDiscoveryStopped(t: String?) {}
            override fun onServiceFound(si: NsdServiceInfo) {
                synchronized(this@Watch) { pending.add(si) }
                next()
            }
            override fun onServiceLost(si: NsdServiceInfo) {
                synchronized(this@Watch) { ports.remove(si.serviceName) }
                report()
            }
        }

        private fun report() {
            val p = synchronized(this) { ports.values.lastOrNull() }
            if (!stopped) onPort(p)
        }

        private fun next() {
            val si: NsdServiceInfo = synchronized(this) {
                if (stopped || resolving) null
                else {
                    val x = pending.poll()
                    if (x != null) resolving = true
                    x
                }
            } ?: return
            try {
                @Suppress("DEPRECATION")
                nsd.resolveService(si, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo?, e: Int) {
                        synchronized(this@Watch) {
                            resolving = false
                            if (e == NsdManager.FAILURE_ALREADY_ACTIVE && s != null) pending.add(s)
                        }
                        ui.postDelayed({ next() }, 300)
                    }
                    override fun onServiceResolved(s: NsdServiceInfo) {
                        synchronized(this@Watch) { ports[s.serviceName] = s.port; resolving = false }
                        report()
                        ui.post { next() }
                    }
                })
            } catch (_: Throwable) {
                synchronized(this) { resolving = false }
            }
        }

        fun start(): Watch {
            if (started) return this
            started = true
            try {
                lock = wifi.createMulticastLock("auralyx-adb").apply { setReferenceCounted(false); acquire() }
            } catch (_: Throwable) {}
            try { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, disc) } catch (_: Throwable) {}
            return this
        }

        fun stop() {
            if (stopped) return
            stopped = true
            try { nsd.stopServiceDiscovery(disc) } catch (_: Throwable) {}
            try { lock?.release() } catch (_: Throwable) {}
        }
    }

    /** Mendengarkan terus sampai [Watch.stop]. [onPort] null = layanan hilang. Dipanggil dari thread mana pun. */
    fun watch(c: Context, type: String, onPort: (Int?) -> Unit): Watch = Watch(c, type, onPort).start()

    /** Cari satu kali; null bila tidak ada dalam [timeoutMs]. */
    fun findOnce(c: Context, type: String, timeoutMs: Long): Int? {
        val found = AtomicInteger(-1)
        val latch = CountDownLatch(1)
        val w = Watch(c, type) { p -> if (p != null && p > 0) { found.set(p); latch.countDown() } }.start()
        try { latch.await(timeoutMs, TimeUnit.MILLISECONDS) } finally { w.stop() }
        return found.get().takeIf { it > 0 }
    }
}
