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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Keeps a long-lived HTTP stream open to each group's ntfy server (no Google Play Services needed).
 */
class ListenerService : Service() {

    data class Status(val text: String, val connected: Boolean)

    companion object {
        private const val TAG = "RapidNotify"
        const val ACTION_RECONNECT = "com.rapidnotify.app.RECONNECT"

        private val statuses = ConcurrentHashMap<String, Status>()
        fun status(groupId: String): Status = statuses[groupId] ?: Status("Not connected", false)

        private val statusListeners = CopyOnWriteArraySet<() -> Unit>()
        fun addStatusListener(l: () -> Unit) = statusListeners.add(l)
        fun removeStatusListener(l: () -> Unit) = statusListeners.remove(l)

        /** Starts the service, or (with [reconnect]) makes it pick up changed group settings now. */
        fun start(ctx: Context, reconnect: Boolean = false) {
            if (Groups.configured(ctx).isEmpty()) {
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

    private val workers = ConcurrentHashMap<String, Worker>()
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
            override fun onAvailable(network: Network) = workers.values.forEach { it.wake() }
        }.also { runCatching { cm.registerDefaultNetworkCallback(it) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        sync()
        if (workers.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    /** Starts/stops/restarts one connection per configured group to match the current settings. */
    @Synchronized
    private fun sync() {
        val ctx = applicationContext
        val wanted = Groups.configured(ctx).associateBy { it.id }
        for ((id, w) in workers) {
            val g = wanted[id]
            if (g == null || g.connectionKey(ctx) != w.key) {
                w.stop()
                workers.remove(id)
                statuses.remove(id)
            }
        }
        for ((id, g) in wanted) {
            if (!workers.containsKey(id)) workers[id] = Worker(g, g.connectionKey(ctx)).also { it.start() }
        }
        updateServiceNotification()
        main.post { statusListeners.forEach { it() } }
    }

    override fun onDestroy() {
        workers.values.forEach { it.stop() }
        workers.keys.forEach { statuses.remove(it) }
        workers.clear()
        netCallback?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        main.post { statusListeners.forEach { it() } }
        super.onDestroy()
    }

    private fun updateServiceNotification() {
        val ctx = applicationContext
        val ids = workers.keys.toList()
        val text = when {
            ids.isEmpty() -> "Not connected"
            ids.size == 1 -> status(ids[0]).text
            else -> {
                val up = ids.count { status(it).connected }
                if (up == ids.size) "Listening to ${ids.size} groups" else "Connected to $up of ${ids.size} groups"
            }
        }
        runCatching {
            getSystemService(NotificationManager::class.java)
                .notify(Notifier.SERVICE_NOTIFICATION_ID, Notifier.serviceNotification(ctx, text))
        }
    }

    private fun setStatus(groupId: String, text: String, connected: Boolean) {
        val s = Status(text, connected)
        if (statuses[groupId] == s || !workers.containsKey(groupId)) return
        statuses[groupId] = s
        updateServiceNotification()
        main.post { statusListeners.forEach { it() } }
    }

    private fun wakeBriefly() {
        // Brief wake lock so processing + notification complete even if the CPU was dozing.
        runCatching {
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RapidNotify:msg").acquire(5_000)
        }
    }

    /** One group's connection loop, on its own thread. */
    private inner class Worker(val group: Group, val key: String) {
        @Volatile private var running = true
        @Volatile private var conn: HttpURLConnection? = null
        private val lock = Object()
        private val thread = Thread({ loop() }, "ntfy-${group.id}")

        fun start() = thread.start()

        fun stop() {
            running = false
            wake()
        }

        /** Drop the current connection and reconnect right away. */
        fun wake() {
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
                if (!status(group.id).text.startsWith("Server error")) setStatus(group.id, "Reconnecting…", false)
                if (System.currentTimeMillis() - started > 60_000) backoff = 2_000L
                synchronized(lock) { lock.wait(backoff) }
                backoff = (backoff * 2).coerceAtMost(60_000L)
            }
        }

        private fun stream() {
            val ctx = applicationContext
            val topic = group.topic(ctx)
            val since = group.since(ctx)
                ?: (System.currentTimeMillis() / 1000).toString().also { group.setSince(ctx, it) }
            val url = URL("${group.server(ctx)}/$topic/json?since=${URLEncoder.encode(since, "UTF-8")}")
            val c = url.openConnection() as HttpURLConnection
            conn = c
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 100_000 // ntfy sends keepalives every ~45s
                Ntfy.applyAuth(ctx, group, c)
                val code = c.responseCode
                if (code !in 200..299) {
                    setStatus(group.id, "Server error $code", false)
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
            val listening = "Listening on “$topic”"
            when (o.optString("event")) {
                "open" -> setStatus(group.id, listening, true)
                "keepalive" -> if (!status(group.id).connected) setStatus(group.id, listening, true)
                "message" -> {
                    val id = o.optString("id")
                    if (id.isEmpty()) return
                    group.setSince(ctx, id)
                    if (MessageStore.contains(ctx, group.id, id)) return
                    val text = o.optString("message")
                    val priority = o.optInt("priority", 3)
                    val tags = o.optJSONArray("tags")
                    val tagged = tags != null && (0 until tags.length()).any { tags.optString(it) == Ntfy.TAG_URGENT }
                    val m = Message(
                        groupId = group.id,
                        id = id,
                        time = o.optLong("time", System.currentTimeMillis() / 1000) * 1000,
                        text = text,
                        priority = priority,
                        mine = Sender.isOwnPending(group, text),
                        urgent = tagged || priority >= Ntfy.PRIORITY_URGENT,
                    )
                    if (MessageStore.add(ctx, m) && !m.mine) {
                        wakeBriefly()
                        Notifier.showMessage(ctx, group, m)
                    }
                }
            }
        }
    }
}
