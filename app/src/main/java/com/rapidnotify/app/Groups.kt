package com.rapidnotify.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.core.content.edit
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet

/** One group: an ntfy topic plus everything configured for it. Settings live in their own prefs file. */
data class Group(val id: String) {

    fun sp(ctx: Context): SharedPreferences = ctx.getSharedPreferences(Groups.prefsName(id), Context.MODE_PRIVATE)

    fun name(ctx: Context): String = str(ctx, KEY_NAME).ifEmpty { "Unnamed group" }
    fun server(ctx: Context): String = str(ctx, KEY_SERVER).trimEnd('/').ifEmpty { DEFAULT_SERVER }
    fun topic(ctx: Context): String = str(ctx, KEY_TOPIC)
    fun token(ctx: Context): String = str(ctx, KEY_TOKEN)
    fun username(ctx: Context): String = str(ctx, KEY_USERNAME)
    fun emergencyMessage(ctx: Context): String = str(ctx, KEY_EMERGENCY).ifEmpty { DEFAULT_EMERGENCY }
    fun mask(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_MASK, false)
    fun trackerEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_TRACKER, true)

    fun isConfigured(ctx: Context) = isValidTopic(topic(ctx))

    fun withName(ctx: Context, msg: String): String {
        val u = username(ctx)
        return if (u.isEmpty()) msg else "$u: $msg"
    }

    /** Identifies the subscription, so the stream restarts when server/topic/token change. */
    fun connectionKey(ctx: Context) = server(ctx) + "|" + topic(ctx) + "|" + token(ctx)

    private fun sinceKey(ctx: Context) = "since_" + sha256(server(ctx) + "|" + topic(ctx)).take(16)
    fun since(ctx: Context): String? = sp(ctx).getString(sinceKey(ctx), null)
    fun setSince(ctx: Context, v: String) = sp(ctx).edit { putString(sinceKey(ctx), v) }

    private fun str(ctx: Context, key: String) = (sp(ctx).getString(key, null) ?: "").trim()

    companion object {
        const val DEFAULT_SERVER = "https://ntfy.sh"
        const val DEFAULT_EMERGENCY = "URGENT - I need help now!"

        const val KEY_NAME = "group_name"
        const val KEY_USERNAME = "username"
        const val KEY_EMERGENCY = "emergency_message"
        const val KEY_SERVER = "server"
        const val KEY_TOPIC = "topic"
        const val KEY_TOKEN = "token"
        const val KEY_MASK = "mask"
        const val KEY_TRACKER = "show_tracker"

        /** Keys a group owns; in v1.2 and earlier these lived in the global prefs. */
        val SETTING_KEYS = listOf(KEY_USERNAME, KEY_EMERGENCY, KEY_SERVER, KEY_TOPIC, KEY_TOKEN, KEY_MASK, KEY_TRACKER)

        private val TOPIC_RE = Regex("^[-_A-Za-z0-9]{1,64}$")
        fun isValidTopic(t: String) = TOPIC_RE.matches(t.trim())

        private fun sha256(s: String) =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

object Groups {
    private const val KEY_IDS = "group_ids"
    private const val KEY_SELECTED = "selected_group"
    private const val KEY_WIDGET = "widget_group_"
    private const val KEY_PIN_PENDING = "widget_pin_pending"

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)
    private fun changed() = main.post { listeners.forEach { it() } }

    fun prefsName(id: String) = "group_$id"

    private fun global(ctx: Context) = Prefs.sp(ctx)

    @Synchronized
    fun ids(ctx: Context): List<String> {
        ensure(ctx)
        return global(ctx).getString(KEY_IDS, "")!!.split(',').filter { it.isNotEmpty() }
    }

    fun all(ctx: Context): List<Group> = ids(ctx).map { Group(it) }
    fun count(ctx: Context) = ids(ctx).size
    fun get(ctx: Context, id: String?): Group? = id?.takeIf { it in ids(ctx) }?.let { Group(it) }
    fun configured(ctx: Context) = all(ctx).filter { it.isConfigured(ctx) }

    /** The group shown on the main screen. */
    fun current(ctx: Context): Group =
        get(ctx, global(ctx).getString(KEY_SELECTED, null)) ?: all(ctx).first()

    fun select(ctx: Context, g: Group) {
        global(ctx).edit { putString(KEY_SELECTED, g.id) }
        changed()
    }

    @Synchronized
    fun create(ctx: Context, name: String): Group {
        val g = Group(UUID.randomUUID().toString().replace("-", "").take(12))
        g.sp(ctx).edit { putString(Group.KEY_NAME, name.trim()) }
        saveIds(ctx, ids(ctx) + g.id)
        changed()
        return g
    }

    /** Deletes a group and its messages. Deleting the only group leaves a fresh, empty one. */
    @Synchronized
    fun delete(ctx: Context, g: Group) {
        val remaining = ids(ctx) - g.id
        g.sp(ctx).edit { clear() }
        runCatching { ctx.deleteSharedPreferences(prefsName(g.id)) }
        MessageStore.removeGroup(ctx, g.id)
        RelapseStore.removeGroup(ctx, g.id)
        global(ctx).edit {
            global(ctx).all.keys.filter { it.startsWith(KEY_WIDGET) && global(ctx).getString(it, null) == g.id }
                .forEach { remove(it) }
        }
        saveIds(ctx, remaining)
        if (remaining.isEmpty()) create(ctx, "My group")
        if (global(ctx).getString(KEY_SELECTED, null) == g.id) global(ctx).edit { remove(KEY_SELECTED) }
        changed()
    }

    // ---- Widgets: each widget instance is tied to one group ----

    /** The group a widget sends to. Unmapped widgets fall back to the only group, if there is just one. */
    fun forWidget(ctx: Context, widgetId: Int): Group? =
        get(ctx, global(ctx).getString(KEY_WIDGET + widgetId, null)) ?: all(ctx).singleOrNull()

    fun setWidgetGroup(ctx: Context, widgetId: Int, g: Group) =
        global(ctx).edit { putString(KEY_WIDGET + widgetId, g.id) }

    fun removeWidget(ctx: Context, widgetId: Int) = global(ctx).edit { remove(KEY_WIDGET + widgetId) }

    /** Remembers which group the user is adding a widget for, while the launcher's add flow runs. */
    fun setPendingWidgetGroup(ctx: Context, g: Group) =
        global(ctx).edit { putString(KEY_PIN_PENDING, g.id + "|" + System.currentTimeMillis()) }

    fun takePendingWidgetGroup(ctx: Context): Group? {
        val v = global(ctx).getString(KEY_PIN_PENDING, null) ?: return null
        global(ctx).edit { remove(KEY_PIN_PENDING) }
        val (id, at) = v.split('|').let { it[0] to (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
        return if (System.currentTimeMillis() - at < 2 * 60_000) get(ctx, id) else null
    }

    // ---- Storage / migration ----

    private fun saveIds(ctx: Context, ids: List<String>) =
        global(ctx).edit { putString(KEY_IDS, ids.joinToString(",")) }

    private var ensured = false

    /** Creates the first group, moving v1.2 settings, messages and widgets into it. */
    @Synchronized
    fun ensure(ctx: Context) {
        if (ensured) return
        ensured = true
        val p = global(ctx)
        if (p.contains(KEY_IDS) && p.getString(KEY_IDS, "")!!.isNotEmpty()) return

        val g = Group(UUID.randomUUID().toString().replace("-", "").take(12))
        val legacy = p.all
        g.sp(ctx).edit {
            putString(Group.KEY_NAME, "My group")
            for ((k, v) in legacy) {
                if (k !in Group.SETTING_KEYS && !k.startsWith("since_")) continue
                when (v) {
                    is String -> putString(k, v)
                    is Boolean -> putBoolean(k, v)
                }
            }
        }
        p.edit {
            Group.SETTING_KEYS.forEach { remove(it) }
            legacy.keys.filter { it.startsWith("since_") }.forEach { remove(it) }
            putString(KEY_IDS, g.id)
            putString(KEY_SELECTED, g.id)
            // Existing home screen widgets keep working, now tied to this group.
            runCatching {
                AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, AlertWidget::class.java))
                    .forEach { putString(KEY_WIDGET + it, g.id) }
            }
        }
        MessageStore.assignUnowned(ctx, g.id)
    }
}
