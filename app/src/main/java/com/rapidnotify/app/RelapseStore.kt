package com.rapidnotify.app

import android.content.Context
import androidx.core.content.edit
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

/** Relapse dates, stored as a sorted set of LocalDate epoch days. */
object RelapseStore {
    private const val FILE = "relapses"
    private const val KEY = "days"

    private val fmt: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    fun format(d: LocalDate): String = d.format(fmt)

    @Synchronized
    fun all(ctx: Context): List<LocalDate> =
        (sp(ctx).getStringSet(KEY, emptySet()) ?: emptySet())
            .mapNotNull { it.toLongOrNull() }
            .sortedDescending()
            .map { LocalDate.ofEpochDay(it) }

    fun latest(ctx: Context): LocalDate? = all(ctx).firstOrNull()

    /** Whole days since the latest relapse (0 = relapsed today), or null if none logged. */
    fun daysSince(ctx: Context, today: LocalDate = LocalDate.now()): Long? =
        latest(ctx)?.let { ChronoUnit.DAYS.between(it, today).coerceAtLeast(0) }

    /** Returns false if that day is already logged. */
    @Synchronized
    fun add(ctx: Context, d: LocalDate): Boolean {
        val set = raw(ctx)
        if (!set.add(d.toEpochDay().toString())) return false
        save(ctx, set)
        return true
    }

    /** Moves [from] to [to]. Returns false if [to] is already logged. */
    @Synchronized
    fun move(ctx: Context, from: LocalDate, to: LocalDate): Boolean {
        val set = raw(ctx)
        if (set.contains(to.toEpochDay().toString())) return false
        set.remove(from.toEpochDay().toString())
        set.add(to.toEpochDay().toString())
        save(ctx, set)
        return true
    }

    @Synchronized
    fun remove(ctx: Context, d: LocalDate) {
        val set = raw(ctx)
        set.remove(d.toEpochDay().toString())
        save(ctx, set)
    }

    @Synchronized
    fun replaceAll(ctx: Context, days: Collection<LocalDate>) =
        save(ctx, days.map { it.toEpochDay().toString() }.toMutableSet())

    /** Length in days of the streak that ended at [d] (from the previous relapse), or null if it was the first. */
    fun streakEndingAt(ctx: Context, d: LocalDate): Long? {
        val prev = all(ctx).filter { it < d }.maxOrNull() ?: return null
        return ChronoUnit.DAYS.between(prev, d)
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun raw(ctx: Context) = (sp(ctx).getStringSet(KEY, emptySet()) ?: emptySet()).toMutableSet()
    private fun save(ctx: Context, set: MutableSet<String>) = sp(ctx).edit { putStringSet(KEY, set) }
}
