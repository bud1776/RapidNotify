package com.rapidnotify.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

/** Writes all settings, relapse history and the last 24 hours of messages as JSON. */
object Exporter {

    fun defaultFileName() = "rapidnotify-export-${LocalDate.now()}.json"

    fun build(ctx: Context): JSONObject {
        val snooze = Prefs.snoozeUntil(ctx)
        val settings = JSONObject()
            .put("username", Prefs.username(ctx))
            .put("emergency_message", Prefs.emergencyMessage(ctx))
            .put("server", Prefs.server(ctx))
            .put("topic", Prefs.topic(ctx))
            .put("access_token", Prefs.token(ctx))
            .put("hide_message_text_in_notifications", Prefs.mask(ctx))
            .put("show_relapse_tracker", Prefs.showTracker(ctx))
            // The PIN itself is never exported (only a salted hash is stored on the device).
            .put("pin_lock_enabled", Prefs.hasPin(ctx))
            .put(
                "notifications_silenced_until",
                when {
                    snooze <= System.currentTimeMillis() -> JSONObject.NULL
                    snooze == Long.MAX_VALUE -> "indefinitely"
                    else -> Instant.ofEpochMilli(snooze).toString()
                }
            )

        val relapses = JSONArray()
        RelapseStore.all(ctx).forEach { relapses.put(it.toString()) }

        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        val messages = JSONArray()
        MessageStore.all(ctx).filter { it.time >= cutoff }.sortedBy { it.time }.forEach {
            messages.put(
                JSONObject()
                    .put("id", it.id)
                    .put("time", Instant.ofEpochMilli(it.time).toString())
                    .put("sent_by_me", it.mine)
                    .put("priority", it.priority)
                    .put("text", it.text)
            )
        }

        return JSONObject()
            .put("format", "rapidnotify-export")
            .put("format_version", 1)
            .put("app_version", runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
            }.getOrNull() ?: "")
            .put("exported_at", Instant.now().toString())
            .put("settings", settings)
            .put("relapse_tracker", JSONObject()
                .put("days_since_last_relapse", RelapseStore.daysSince(ctx) ?: JSONObject.NULL)
                .put("relapse_dates", relapses))
            .put("messages_last_24h", messages)
    }

    /** Blocking. Returns null on success, or an error message. */
    fun writeTo(ctx: Context, uri: Uri): String? {
        return try {
            val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: return "Could not open file"
            // org.json escapes "/" as "\/"; that's valid but ugly, and safe to undo.
            val json = build(ctx).toString(2).replace("\\/", "/")
            out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            null
        } catch (e: Exception) {
            e.message ?: e.toString()
        }
    }
}
