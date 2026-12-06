package com.rapidnotify.app

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.UUID

/** One logged relapse. Several entries may share a date. */
data class Relapse(val id: String, val date: LocalDate, val loggedAt: Long)

/** A streak goal, e.g. 7 days. */
data class Milestone(val days: Int, val label: String)

object Milestones {
    val ALL = listOf(
        Milestone(1, "1 day"), Milestone(3, "3 days"), Milestone(7, "7 days"),
        Milestone(14, "14 days"), Milestone(30, "30 days"), Milestone(90, "90 days"),
        Milestone(180, "180 days"), Milestone(365, "1 year"), Milestone(730, "2 years"),
        Milestone(1095, "3 years"), Milestone(1460, "4 years"), Milestone(1825, "5 years"),
    )

    /** Highest milestone reached by a streak of [days], or null if under 1 day. */
    fun reached(days: Long): Milestone? = ALL.lastOrNull { it.days <= days }

    /** Next goal after a streak of [days], or null once every milestone is reached. */
    fun next(days: Long): Milestone? = ALL.firstOrNull { it.days > days }
}

/** Formatting and per-group lookup. Each group has its own, separate relapse tracker. */
object RelapseStore {
    private const val LEGACY_FILE = "relapses" // v1.2 and earlier: one tracker for the whole app

    private val fmt: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    fun format(d: LocalDate): String = d.format(fmt)

    private val trackers = HashMap<String, RelapseTracker>()

    @Synchronized
    fun of(g: Group): RelapseTracker = trackers.getOrPut(g.id) { RelapseTracker(g.id) }

    /** Deletes a group's relapse history. */
    @Synchronized
    fun removeGroup(ctx: Context, groupId: String) {
        trackers.remove(groupId)
        runCatching { ctx.deleteSharedPreferences(RelapseTracker.fileName(groupId)) }
    }

    /** Moves the old app-wide history into [into] (the first group), once. */
    @Synchronized
    fun migrateLegacy(ctx: Context, into: Group) {
        val old = ctx.getSharedPreferences(LEGACY_FILE, Context.MODE_PRIVATE)
        if (old.all.isEmpty()) return
        val target = ctx.getSharedPreferences(RelapseTracker.fileName(into.id), Context.MODE_PRIVATE)
        if (target.all.isEmpty()) {
            target.edit(commit = true) {
                old.getString(RelapseTracker.KEY_ENTRIES, null)?.let { putString(RelapseTracker.KEY_ENTRIES, it) }
                old.getStringSet(RelapseTracker.KEY_LEGACY, null)?.let { putStringSet(RelapseTracker.KEY_LEGACY, it) }
            }
        }
        old.edit(commit = true) { clear() }
        runCatching { ctx.deleteSharedPreferences(LEGACY_FILE) }
        trackers.remove(into.id)
    }
}

/** One group's relapse history, stored in its own prefs file. */
class RelapseTracker(val groupId: String) {
    companion object {
        const val KEY_ENTRIES = "entries"
        const val KEY_LEGACY = "days" // v1.1: a set of epoch days, one per date
        fun fileName(groupId: String) = "relapses_$groupId"
    }

    private var cache: MutableList<Relapse>? = null

    /** Oldest first; same-day entries in the order they were logged. */
    @Synchronized
    fun chronological(ctx: Context): List<Relapse> = load(ctx).toList()

    /** Newest first. */
    fun all(ctx: Context): List<Relapse> = chronological(ctx).asReversed()

    fun onDate(ctx: Context, d: LocalDate) = chronological(ctx).filter { it.date == d }
    fun countsByDate(ctx: Context): Map<LocalDate, Int> = chronological(ctx).groupingBy { it.date }.eachCount()
    fun latestDate(ctx: Context): LocalDate? = chronological(ctx).lastOrNull()?.date

    /** Whole days since the latest relapse (0 = relapsed today), or null if none logged. */
    fun daysSince(ctx: Context, today: LocalDate = LocalDate.now()): Long? =
        latestDate(ctx)?.let { ChronoUnit.DAYS.between(it, today).coerceAtLeast(0) }

    /**
     * The streak each relapse ended: days since the previous entry (0 for a second relapse on
     * the same day). The very first entry has no known streak, so it maps to null.
     */
    fun streaks(ctx: Context): Map<String, Long?> {
        val list = chronological(ctx)
        return list.mapIndexed { i, r ->
            r.id to if (i == 0) null else ChronoUnit.DAYS.between(list[i - 1].date, r.date)
        }.toMap()
    }

    fun bestStreak(ctx: Context): Long {
        val past = streaks(ctx).values.filterNotNull().maxOrNull() ?: 0L
        return maxOf(past, daysSince(ctx) ?: 0L)
    }

    /**
     * How many relapses happened after reaching each milestone (keyed by milestone days, 0 = before
     * reaching 1 day). A relapse on day 4 counts under 3 days; on day 7, under 7 days.
     */
    fun relapsesByMilestone(ctx: Context): Map<Int, Int> {
        val out = linkedMapOf(0 to 0)
        Milestones.ALL.forEach { out[it.days] = 0 }
        streaks(ctx).values.filterNotNull().forEach { s ->
            val key = Milestones.reached(s)?.days ?: 0
            out[key] = out.getValue(key) + 1
        }
        return out
    }

    @Synchronized
    fun add(ctx: Context, d: LocalDate): Relapse {
        val r = Relapse(UUID.randomUUID().toString(), d, System.currentTimeMillis())
        val list = load(ctx)
        list.add(r)
        save(ctx, list)
        return r
    }

    @Synchronized
    fun move(ctx: Context, id: String, to: LocalDate) {
        val list = load(ctx)
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        list[i] = list[i].copy(date = to)
        save(ctx, list)
    }

    @Synchronized
    fun remove(ctx: Context, id: String) {
        val list = load(ctx)
        list.removeAll { it.id == id }
        save(ctx, list)
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences(fileName(groupId), Context.MODE_PRIVATE)

    private fun load(ctx: Context): MutableList<Relapse> {
        cache?.let { return it }
        val p = sp(ctx)
        val list = mutableListOf<Relapse>()
        val raw = p.getString(KEY_ENTRIES, null)
        if (raw != null) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(Relapse(o.getString("id"), LocalDate.parse(o.getString("date")), o.getLong("loggedAt")))
                }
            }
        } else {
            // Migrate from v1.1 (one entry per date).
            p.getStringSet(KEY_LEGACY, emptySet())?.mapNotNull { it.toLongOrNull() }?.sorted()?.forEach {
                list.add(Relapse(UUID.randomUUID().toString(), LocalDate.ofEpochDay(it), 0L))
            }
        }
        sort(list)
        cache = list
        if (raw == null && list.isNotEmpty()) save(ctx, list)
        return list
    }

    private fun sort(list: MutableList<Relapse>) = list.sortWith(compareBy({ it.date }, { it.loggedAt }))

    private fun save(ctx: Context, list: MutableList<Relapse>) {
        sort(list)
        cache = list
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("date", it.date.toString()).put("loggedAt", it.loggedAt))
        }
        sp(ctx).edit { putString(KEY_ENTRIES, arr.toString()).remove(KEY_LEGACY) }
    }
}
