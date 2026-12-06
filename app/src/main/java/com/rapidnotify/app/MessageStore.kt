package com.rapidnotify.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet

data class Message(
    val groupId: String,
    val id: String,
    val time: Long,      // epoch millis
    val text: String,
    val priority: Int,
    val mine: Boolean,
    /** Emergency-button alert (tagged rotating_light, or max priority from older versions). */
    val urgent: Boolean = false,
)

/** Small persistent message history (newest first), shared by the whole process. */
object MessageStore {
    private const val FILE = "messages"
    private const val KEY = "list"
    private const val MAX = 200

    private var cache: MutableList<Message>? = null
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    /** Every group's messages, newest first. */
    @Synchronized
    fun all(ctx: Context): List<Message> = load(ctx).toList()

    @Synchronized
    fun forGroup(ctx: Context, groupId: String): List<Message> = load(ctx).filter { it.groupId == groupId }

    @Synchronized
    fun contains(ctx: Context, groupId: String, id: String) = load(ctx).any { it.id == id && it.groupId == groupId }

    /** Adds a message; returns false if a message with this id already exists. */
    fun add(ctx: Context, m: Message): Boolean {
        synchronized(this) {
            val list = load(ctx)
            if (list.any { it.id == m.id && it.groupId == m.groupId }) return false
            list.add(0, m)
            list.sortByDescending { it.time }
            // Keep at most MAX messages per group.
            val over = list.filter { it.groupId == m.groupId }.drop(MAX).toSet()
            if (over.isNotEmpty()) list.removeAll(over)
            save(ctx, list)
        }
        notifyListeners()
        return true
    }

    fun clear(ctx: Context, groupId: String) = removeGroup(ctx, groupId)

    fun removeGroup(ctx: Context, groupId: String) {
        synchronized(this) {
            val list = load(ctx)
            list.removeAll { it.groupId == groupId }
            save(ctx, list)
        }
        notifyListeners()
    }

    /** v1.2 messages had no group: give them the migrated group. */
    @Synchronized
    fun assignUnowned(ctx: Context, groupId: String) {
        val list = load(ctx)
        if (list.none { it.groupId.isEmpty() }) return
        save(ctx, list.map { if (it.groupId.isEmpty()) it.copy(groupId = groupId) else it }.toMutableList())
    }

    private fun notifyListeners() = main.post { listeners.forEach { it() } }

    private fun load(ctx: Context): MutableList<Message> {
        cache?.let { return it }
        val raw = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "[]")
        val list = mutableListOf<Message>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    Message(
                        o.optString("group", ""),
                        o.getString("id"), o.getLong("time"), o.getString("text"),
                        o.optInt("priority", 3), o.optBoolean("mine", false),
                        o.optBoolean("urgent", o.optInt("priority", 3) >= 5)
                    )
                )
            }
        }
        cache = list
        return list
    }

    private fun save(ctx: Context, list: MutableList<Message>) {
        cache = list
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("group", it.groupId).put("id", it.id).put("time", it.time).put("text", it.text)
                    .put("priority", it.priority).put("mine", it.mine).put("urgent", it.urgent)
            )
        }
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { putString(KEY, arr.toString()) }
    }
}
