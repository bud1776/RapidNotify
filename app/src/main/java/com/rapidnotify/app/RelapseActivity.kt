package com.rapidnotify.app

import android.content.Context
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.DateValidatorPointBackward
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Date

class RelapseActivity : AppCompatActivity() {

    private lateinit var count: TextView
    private lateinit var countLabel: TextView
    private lateinit var lastLine: TextView
    private lateinit var goalTitle: TextView
    private lateinit var goalProgress: LinearProgressIndicator
    private lateinit var goalDetail: TextView
    private lateinit var chips: ChipGroup
    private lateinit var stats: LinearLayout
    private lateinit var monthTitle: TextView
    private lateinit var calendar: RelapseCalendarView
    private lateinit var history: LinearLayout
    private lateinit var historyEmpty: TextView
    private val monthFmt = DateTimeFormatter.ofPattern("LLLL yyyy")

    /** Each group keeps its own tracker; this screen shows the one it was opened for. */
    private lateinit var group: Group
    private val store get() = RelapseStore.of(group)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        group = Groups.get(this, intent.getStringExtra(EXTRA_GROUP)) ?: Groups.current(this)
        setContentView(R.layout.activity_relapse)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        val tb = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(tb)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        // Same look as before with one group; with several, say whose tracker this is.
        if (Groups.count(this) > 1) supportActionBar?.subtitle = group.name(this)
        tb.setNavigationOnClickListener { finish() }

        count = findViewById(R.id.count)
        countLabel = findViewById(R.id.count_label)
        lastLine = findViewById(R.id.last_line)
        goalTitle = findViewById(R.id.goal_title)
        goalProgress = findViewById(R.id.goal_progress)
        goalDetail = findViewById(R.id.goal_detail)
        chips = findViewById(R.id.milestone_chips)
        stats = findViewById(R.id.stats)
        monthTitle = findViewById(R.id.month_title)
        calendar = findViewById(R.id.calendar)
        history = findViewById(R.id.history)
        historyEmpty = findViewById(R.id.history_empty)

        findViewById<MaterialButton>(R.id.log_button).setOnClickListener { chooseDateToLog() }
        findViewById<View>(R.id.prev_month).setOnClickListener { calendar.month = calendar.month.minusMonths(1); refresh() }
        findViewById<View>(R.id.next_month).setOnClickListener { calendar.month = calendar.month.plusMonths(1); refresh() }
        monthTitle.setOnClickListener { calendar.month = YearMonth.now(); refresh() }
        calendar.onDayClick = { d -> onDayTapped(d) }
    }

    override fun onResume() {
        super.onResume()
        if (PinLock.isLocked(this)) { finish(); return }
        refresh()
    }

    private fun refresh() {
        val all = store.all(this)
        val days = store.daysSince(this)
        if (days == null) {
            count.text = "–"
            countLabel.text = "No relapses logged"
            lastLine.text = "Log your most recent relapse date to start counting."
        } else {
            count.text = days.toString()
            countLabel.text = if (days == 1L) "day since last relapse" else "days since last relapse"
            lastLine.text = "Last relapse: ${RelapseStore.format(all.first().date)} · " +
                "Best streak: ${plural(store.bestStreak(this))}"
        }
        refreshGoals(days)
        refreshStats()

        monthTitle.text = calendar.month.format(monthFmt)
        calendar.relapses = store.countsByDate(this)

        history.removeAllViews()
        historyEmpty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        val streaks = store.streaks(this)
        val perDay = store.countsByDate(this)
        all.forEach { r ->
            val row = layoutInflater.inflate(R.layout.item_relapse, history, false)
            row.findViewById<TextView>(R.id.date).text = RelapseStore.format(r.date) +
                if ((perDay[r.date] ?: 0) > 1 && r.loggedAt > 0) " · logged ${timeOf(r.loggedAt)}" else ""
            row.findViewById<TextView>(R.id.detail).text = describeStreak(streaks[r.id])
            row.setOnClickListener { editOrDelete(r) }
            history.addView(row)
        }
    }

    private fun refreshGoals(days: Long?) {
        val d = days ?: 0L
        val next = Milestones.next(d)
        if (days == null) {
            goalTitle.text = "First goal: ${Milestones.ALL.first().label}"
            goalProgress.max = 1; goalProgress.progress = 0
            goalDetail.text = "Your streak starts when you log your last relapse date."
        } else if (next == null) {
            goalTitle.text = "Every milestone reached 🎉"
            goalProgress.max = 1; goalProgress.progress = 1
            goalDetail.text = "${plural(d)} and counting."
        } else {
            goalTitle.text = "Next goal: ${next.label}"
            goalProgress.max = next.days
            goalProgress.progress = d.toInt()
            val left = next.days - d
            goalDetail.text = "$d of ${next.days} days · ${plural(left)} to go"
        }

        chips.removeAllViews()
        val green = ContextCompat.getColor(this, R.color.ok_green)
        Milestones.ALL.forEach { m ->
            val reached = days != null && d >= m.days
            chips.addView(Chip(this).apply {
                text = if (reached) "✓ ${m.label}" else m.label
                isClickable = false
                isCheckable = false
                if (reached) {
                    chipBackgroundColor = ColorStateList.valueOf(green)
                    setTextColor(0xFFFFFFFF.toInt())
                } else if (m == next) {
                    chipStrokeColor = ColorStateList.valueOf(green)
                    chipStrokeWidth = 2 * resources.displayMetrics.density
                }
            })
        }
    }

    private fun refreshStats() {
        stats.removeAllViews()
        val counts = store.relapsesByMilestone(this)
        val muted = ContextCompat.getColor(this, R.color.muted)
        val normal = ContextCompat.getColor(this, R.color.text_primary)
        counts.forEach { (milestoneDays, n) ->
            val label = if (milestoneDays == 0) "Before reaching 1 day"
            else "After reaching " + Milestones.ALL.first { it.days == milestoneDays }.label
            val row = layoutInflater.inflate(R.layout.item_stat, stats, false)
            row.findViewById<TextView>(R.id.label).apply { text = label; setTextColor(if (n == 0) muted else normal) }
            row.findViewById<TextView>(R.id.value).apply {
                text = n.toString()
                setTextColor(if (n == 0) muted else ContextCompat.getColor(this@RelapseActivity, R.color.alert_red))
            }
            stats.addView(row)
        }
    }

    // ---- Logging ----

    private fun chooseDateToLog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("When did it happen?")
            .setItems(arrayOf("Today", "Yesterday", "Pick an earlier date…")) { _, which ->
                when (which) {
                    0 -> confirmLog(LocalDate.now())
                    1 -> confirmLog(LocalDate.now().minusDays(1))
                    else -> pickDate("Date of relapse", null) { confirmLog(it) }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun onDayTapped(d: LocalDate) {
        if (d.isAfter(LocalDate.now())) return
        val onDay = store.onDate(this, d)
        if (onDay.isEmpty()) { confirmLog(d); return }
        val items = listOf("Log another relapse on this day") +
            onDay.mapIndexed { i, r ->
                "Edit relapse ${i + 1}" + if (r.loggedAt > 0) " (logged ${timeOf(r.loggedAt)})" else ""
            }
        MaterialAlertDialogBuilder(this)
            .setTitle("${RelapseStore.format(d)} · ${onDay.size} logged")
            .setItems(items.toTypedArray()) { _, which ->
                if (which == 0) confirmLog(d) else editOrDelete(onDay[which - 1])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmLog(d: LocalDate) {
        val already = store.onDate(this, d).size
        MaterialAlertDialogBuilder(this)
            .setTitle("Log relapse on ${RelapseStore.format(d)}?")
            .setMessage(
                (if (already > 0) "This will be relapse #${already + 1} on that day.\n\n" else "") +
                    "Your group will be notified."
            )
            .setPositiveButton("Log relapse") { _, _ -> logRelapse(d) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun logRelapse(d: LocalDate) {
        val r = store.add(this, d)
        val streak = store.streaks(this)[r.id]
        val whenText = when (d) {
            LocalDate.now() -> "today"
            LocalDate.now().minusDays(1) -> "yesterday (${RelapseStore.format(d)})"
            else -> "on ${RelapseStore.format(d)}"
        }
        val sameDay = store.onDate(this, d).size
        val msg = buildString {
            append("Logged a relapse ").append(whenText)
            if (sameDay > 1) append(" (#").append(sameDay).append(" that day)")
            append('.')
            if (streak != null && streak > 0) {
                append(" Previous streak: ").append(plural(streak))
                Milestones.reached(streak)?.let { append(", after reaching ").append(it.label) }
                append('.')
            }
        }
        notifyGroup(msg)
        calendar.month = YearMonth.from(d)
        refresh()
    }

    // ---- Editing ----

    private fun editOrDelete(r: Relapse) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Relapse on ${RelapseStore.format(r.date)}")
            .setItems(arrayOf("Change date", "Delete entry")) { _, which ->
                if (which == 0) pickDate("Correct date", r.date) { newDate -> changeDate(r, newDate) }
                else confirmDelete(r)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun changeDate(r: Relapse, to: LocalDate) {
        if (r.date == to) return
        store.move(this, r.id, to)
        notifyGroup(
            "Corrected a relapse date: ${RelapseStore.format(r.date)} → ${RelapseStore.format(to)}." +
                currentCountSuffix()
        )
        calendar.month = YearMonth.from(to)
        refresh()
    }

    private fun confirmDelete(r: Relapse) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete relapse on ${RelapseStore.format(r.date)}?")
            .setMessage("Your group will be notified of the change.")
            .setPositiveButton("Delete") { _, _ ->
                store.remove(this, r.id)
                notifyGroup("Removed a relapse entry for ${RelapseStore.format(r.date)}." + currentCountSuffix())
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun currentCountSuffix(): String {
        val days = store.daysSince(this) ?: return ""
        return " Now ${plural(days)} since last relapse."
    }

    // ---- Helpers ----

    private fun describeStreak(s: Long?): String = when {
        s == null -> "First logged relapse"
        s == 0L -> "Same day as the previous relapse"
        else -> "After a $s-day streak" +
            (Milestones.reached(s)?.let { " · reached ${it.label}" } ?: "")
    }

    private fun timeOf(millis: Long) = DateFormat.getTimeFormat(this).format(Date(millis))

    /** Sends the update to this tracker's group only. */
    private fun notifyGroup(text: String) {
        if (!group.isConfigured(this)) {
            toast("Saved. (This group has no topic set, so nobody was notified.)"); return
        }
        // Normal priority on purpose: relapse updates should not sound like an emergency.
        Sender.sendAsync(this, group, text, Ntfy.PRIORITY_DEFAULT, "calendar")
        toast("Saved \u2014 group notified")
    }

    private fun pickDate(title: String, initial: LocalDate?, onPicked: (LocalDate) -> Unit) {
        val todayUtc = LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val sel = initial?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli() ?: todayUtc
        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(title)
            .setSelection(sel)
            .setCalendarConstraints(
                CalendarConstraints.Builder()
                    .setEnd(todayUtc)
                    .setValidator(DateValidatorPointBackward.before(todayUtc + 1))
                    .build()
            )
            .build()
        picker.addOnPositiveButtonClickListener { millis ->
            onPicked(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
        }
        picker.show(supportFragmentManager, "date")
    }

    private fun plural(days: Long) = if (days == 1L) "1 day" else "$days days"
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object {
        const val EXTRA_GROUP = "group_id"

        fun intent(ctx: Context, g: Group) =
            android.content.Intent(ctx, RelapseActivity::class.java).putExtra(EXTRA_GROUP, g.id)

        /** Second line for the main screen tile. */
        fun summary(ctx: Context, g: Group): String {
            val d = RelapseStore.of(g).daysSince(ctx) ?: return "Tap to start"
            return if (d == 1L) "1 day" else "$d days"
        }
    }
}
