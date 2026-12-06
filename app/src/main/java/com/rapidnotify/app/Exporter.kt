package com.rapidnotify.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

/** Writes all settings, relapse history, verses and the last 24 hours of messages as JSON. */
object Exporter {

    fun defaultFileName() = "rapidnotify-export-${LocalDate.now()}.json"

    fun build(ctx: Context): JSONObject {
        val snooze = Prefs.snoozeUntil(ctx)
        val global = JSONObject()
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

        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        val groups = JSONArray()
        Groups.all(ctx).forEach { g ->
            val messages = JSONArray()
            MessageStore.forGroup(ctx, g.id).filter { it.time >= cutoff }.sortedBy { it.time }.forEach {
                messages.put(
                    JSONObject()
                        .put("id", it.id)
                        .put("time", Instant.ofEpochMilli(it.time).toString())
                        .put("sent_by_me", it.mine)
                        .put("priority", it.priority)
                        .put("urgent", it.urgent)
                        .put("text", it.text)
                )
            }
            groups.put(
                JSONObject()
                    .put("name", g.name(ctx))
                    .put("settings", JSONObject()
                        .put("username", g.username(ctx))
                        .put("emergency_message", g.emergencyMessage(ctx))
                        .put("server", g.server(ctx))
                        .put("topic", g.topic(ctx))
                        .put("access_token", g.token(ctx))
                        .put("hide_message_text_in_notifications", g.mask(ctx))
                        .put("use_relapse_tracker", g.trackerEnabled(ctx)))
                    .put("relapse_tracker", tracker(ctx, g))
                    .put("messages_last_24h", messages)
                    )
        }

        return JSONObject()
            .put("format", "rapidnotify-export")
            .put("format_version", 4)
            .put("app_version", runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
            }.getOrNull() ?: "")
            .put("exported_at", Instant.now().toString())
            .put("global_settings", global)
            .put("groups", groups)
            .put("verse_sections", VerseStore.toJson(ctx))
    }

    /** One group's relapse history, streaks and per-milestone counts. */
    private fun tracker(ctx: Context, g: Group): JSONObject {
        val store = RelapseStore.of(g)
        val relapses = JSONArray()
        val streaks = store.streaks(ctx)
        store.chronological(ctx).forEach {
            relapses.put(
                JSONObject()
                    .put("date", it.date.toString())
                    .put("logged_at", if (it.loggedAt > 0) Instant.ofEpochMilli(it.loggedAt).toString() else JSONObject.NULL)
                    .put("streak_days_before", streaks[it.id] ?: JSONObject.NULL)
            )
        }
        val byMilestone = JSONObject()
        store.relapsesByMilestone(ctx).forEach { (days, n) ->
            byMilestone.put(if (days == 0) "before_1_day" else (Milestones.ALL.first { it.days == days }.label), n)
        }
        return JSONObject()
            .put("days_since_last_relapse", store.daysSince(ctx) ?: JSONObject.NULL)
            .put("best_streak_days", store.bestStreak(ctx))
            .put("relapses", relapses)
            .put("relapses_after_milestone", byMilestone)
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
