package com.rapidnotify.app

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Keeps a long-lived HTTP stream open to the ntfy server (no Google Play Services needed).
 */
class ListenerService : Service() {

    companion object {
        private const val TAG = "RapidNotify"
        const val ACTION_RECONNECT = "com.rapidnotify.app.RECONNECT"

        @Volatile var status: String = "Not connected"
            private set
        @Volatile var connected: Boolean = false
            private set
        private val statusListeners = CopyOnWriteArraySet<() -> Unit>()
        fun addStatusListener(l: () -> Unit) = statusListeners.add(l)
        fun removeStatusListener(l: () -> Unit) = statusListeners.remove(l)

        fun start(ctx: Context, reconnect: Boolean = false) {
            if (!Prefs.isConfigured(ctx)) {
                ctx.stopService(Intent(ctx, ListenerService::class.java))
                return
            }
            val i = Intent(ctx, ListenerService::class.java)
            if (reconnect) i.action = ACTION_RECONNECT
            try {
                ContextCompat.startForegroundService(ctx, i)
            } catch (e: Exception) {
                // Background start not allowed (Android 12+) — the watchdog / next app open will retry.
                Log.w(TAG, "Could not start service: $e")
            }
        }
    }

    private val lock = Object()
    @Volatile private var running = false
    @Volatile private var conn: HttpURLConnection? = null
    private var thread: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ServiceCompat.startForeground(
            this, Notifier.SERVICE_NOTIFICATION_ID,
            Notifier.serviceNotification(this, "Connecting…"),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
        val cm = getSystemService(ConnectivityManager::class.java)
        netCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = reconnectNow()
        }.also { runCatching { cm.registerDefaultNetworkCallback(it) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Prefs.isConfigured(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (thread?.isAlive != true) {
            running = true
            thread = Thread({ loop() }, "ntfy-listener").also { it.start() }
        } else if (intent?.action == ACTION_RECONNECT) {
            reconnectNow()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        reconnectNow()
        netCallback?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        setStatus("Not connected", false)
        super.onDestroy()
    }

    private fun reconnectNow() {
        Thread { runCatching { conn?.disconnect() } }.start()
        synchronized(lock) { lock.notifyAll() }
    }

    private fun loop() {
        var backoff = 2_000L
        while (running) {
            val started = System.currentTimeMillis()
            try {
                stream()
            } catch (e: Exception) {
                Log.w(TAG, "Stream ended: $e")
            }
            if (!running) break
            if (!status.startsWith("Server error")) setStatus("Reconnecting…", false)
            if (System.currentTimeMillis() - started > 60_000) backoff = 2_000L
            synchronized(lock) { lock.wait(backoff) }
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }

    private fun stream() {
        val ctx = applicationContext
        if (!Prefs.isConfigured(ctx)) {
            running = false; stopSelf(); return
        }
        val topic = Prefs.topic(ctx)
        val since = Prefs.since(ctx) ?: (System.currentTimeMillis() / 1000).toString().also { Prefs.setSince(ctx, it) }
        val url = URL("${Prefs.server(ctx)}/$topic/json?since=${URLEncoder.encode(since, "UTF-8")}")
        val c = url.openConnection() as HttpURLConnection
        conn = c
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 100_000 // ntfy sends keepalives every ~45s
            Ntfy.applyAuth(ctx, c)
            val code = c.responseCode
            if (code !in 200..299) {
                setStatus("Server error $code", false)
                throw java.io.IOException("HTTP $code")
            }
            c.inputStream.bufferedReader().use { reader ->
                while (running) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    handleLine(ctx, line, topic)
                }
            }
        } finally {
            runCatching { c.disconnect() }
            conn = null
        }
    }

    private fun handleLine(ctx: Context, line: String, topic: String) {
        val o = runCatching { JSONObject(line) }.getOrNull() ?: return
        when (o.optString("event")) {
            "open" -> setStatus("Listening on “$topic”", true)
            "keepalive" -> if (!connected) setStatus("Listening on “$topic”", true)
            "message" -> {
                val id = o.optString("id")
                if (id.isEmpty()) return
                Prefs.setSince(ctx, id)
                if (MessageStore.contains(ctx, id)) return
                val text = o.optString("message")
                val priority = o.optInt("priority", 3)
                val tags = o.optJSONArray("tags")
                val tagged = tags != null && (0 until tags.length()).any { tags.optString(it) == Ntfy.TAG_URGENT }
                val m = Message(
                    id = id,
                    time = o.optLong("time", System.currentTimeMillis() / 1000) * 1000,
                    text = text,
                    priority = priority,
                    mine = Sender.isOwnPending(text),
                    urgent = tagged || priority >= Ntfy.PRIORITY_URGENT,
                )
                if (MessageStore.add(ctx, m) && !m.mine) {
                    wakeScreenBriefly()
                    Notifier.showMessage(ctx, m)
                }
            }
        }
    }

    private fun wakeScreenBriefly() {
        // Brief wake lock so processing + notification complete even if the CPU was dozing.
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RapidNotify:msg").acquire(5_000)
        }
    }

    private fun setStatus(s: String, isConnected: Boolean) {
        if (s == status && isConnected == connected) return
        status = s
        connected = isConnected
        if (running) {
            runCatching {
                getSystemService(NotificationManager::class.java)
                    .notify(Notifier.SERVICE_NOTIFICATION_ID, Notifier.serviceNotification(this, s))
            }
        }
        main.post { statusListeners.forEach { it() } }
    }
}
