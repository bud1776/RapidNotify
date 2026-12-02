package com.rapidnotify.app

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Verse(
    val id: String,
    val text: String,
    val reference: String,
    val starred: Boolean,
    val addedAt: Long,
)

data class VerseSection(
    val id: String,
    val name: String,
    val builtIn: Boolean,
    val verses: List<Verse>,
) {
    /** Starred verses first, then in the order they were added. */
    val sorted: List<Verse> get() = verses.sortedWith(compareBy({ !it.starred }, { it.addedAt }))
}

object VerseStore {
    private const val FILE = "verses"
    private const val KEY = "sections"
    private const val KEY_EXPANDED = "expanded"

    /** Built-in sections. Their verses will ship in a later version; users can add their own now. */
    private val BUILT_INS = listOf(
        "general" to "General",
        "pornography" to "Pornography",
        "substance" to "Substance & alcohol",
    )

    private var cache: MutableList<VerseSection>? = null

    @Synchronized
    fun sections(ctx: Context): List<VerseSection> = load(ctx).toList()

    @Synchronized
    fun addSection(ctx: Context, name: String): VerseSection {
        val s = VerseSection(UUID.randomUUID().toString(), name.trim(), false, emptyList())
        mutate(ctx) { it.add(s) }
        return s
    }

    fun renameSection(ctx: Context, id: String, name: String) =
        updateSection(ctx, id) { it.copy(name = name.trim()) }

    @Synchronized
    fun deleteSection(ctx: Context, id: String) = mutate(ctx) { list -> list.removeAll { it.id == id && !it.builtIn } }

    fun addVerse(ctx: Context, sectionId: String, text: String, reference: String) =
        updateSection(ctx, sectionId) {
            it.copy(verses = it.verses + Verse(UUID.randomUUID().toString(), text.trim(), reference.trim(), false, System.currentTimeMillis()))
        }

    fun editVerse(ctx: Context, sectionId: String, verseId: String, text: String, reference: String) =
        updateVerse(ctx, sectionId, verseId) { it.copy(text = text.trim(), reference = reference.trim()) }

    fun toggleStar(ctx: Context, sectionId: String, verseId: String) =
        updateVerse(ctx, sectionId, verseId) { it.copy(starred = !it.starred) }

    fun deleteVerse(ctx: Context, sectionId: String, verseId: String) =
        updateSection(ctx, sectionId) { s -> s.copy(verses = s.verses.filterNot { it.id == verseId }) }

    // ---- Expanded/collapsed state ----
    fun isExpanded(ctx: Context, id: String) =
        sp(ctx).getStringSet(KEY_EXPANDED, emptySet())!!.contains(id)

    fun setExpanded(ctx: Context, id: String, expanded: Boolean) {
        val set = sp(ctx).getStringSet(KEY_EXPANDED, emptySet())!!.toMutableSet()
        if (expanded) set.add(id) else set.remove(id)
        sp(ctx).edit { putStringSet(KEY_EXPANDED, set) }
    }

    fun toJson(ctx: Context): JSONArray = encode(sections(ctx))

    // ---- Internals ----

    private fun updateVerse(ctx: Context, sectionId: String, verseId: String, f: (Verse) -> Verse) =
        updateSection(ctx, sectionId) { s -> s.copy(verses = s.verses.map { if (it.id == verseId) f(it) else it }) }

    @Synchronized
    private fun updateSection(ctx: Context, id: String, f: (VerseSection) -> VerseSection) =
        mutate(ctx) { list -> list.indices.forEach { if (list[it].id == id) list[it] = f(list[it]) } }

    private fun mutate(ctx: Context, f: (MutableList<VerseSection>) -> Unit) {
        val list = load(ctx)
        f(list)
        cache = list
        sp(ctx).edit { putString(KEY, encode(list).toString()) }
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun load(ctx: Context): MutableList<VerseSection> {
        cache?.let { return it }
        val list = mutableListOf<VerseSection>()
        runCatching {
            val arr = JSONArray(sp(ctx).getString(KEY, "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val va = o.optJSONArray("verses") ?: JSONArray()
                val verses = (0 until va.length()).map { j ->
                    val v = va.getJSONObject(j)
                    Verse(v.getString("id"), v.getString("text"), v.optString("reference"),
                        v.optBoolean("starred"), v.optLong("added_at"))
                }
                list.add(VerseSection(o.getString("id"), o.getString("name"), o.optBoolean("built_in"), verses))
            }
        }
        // Make sure the built-in sections exist, in order, at the top.
        BUILT_INS.asReversed().forEach { (id, name) ->
            if (list.none { it.id == id }) list.add(0, VerseSection(id, name, true, emptyList()))
        }
        cache = list
        return list
    }

    private fun encode(list: List<VerseSection>): JSONArray {
        val arr = JSONArray()
        list.forEach { s ->
            val va = JSONArray()
            s.verses.forEach { v ->
                va.put(JSONObject().put("id", v.id).put("text", v.text).put("reference", v.reference)
                    .put("starred", v.starred).put("added_at", v.addedAt))
            }
            arr.put(JSONObject().put("id", s.id).put("name", s.name).put("built_in", s.builtIn).put("verses", va))
        }
        return arr
    }
}
