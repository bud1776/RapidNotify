package com.rapidnotify.app

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.DateValidatorPointBackward
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class RelapseActivity : AppCompatActivity() {

    private lateinit var count: TextView
    private lateinit var countLabel: TextView
    private lateinit var lastLine: TextView
    private lateinit var monthTitle: TextView
    private lateinit var calendar: RelapseCalendarView
    private lateinit var history: LinearLayout
    private lateinit var historyEmpty: TextView
    private val monthFmt = DateTimeFormatter.ofPattern("LLLL yyyy")

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_relapse)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        val tb = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(tb)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        tb.setNavigationOnClickListener { finish() }

        count = findViewById(R.id.count)
        countLabel = findViewById(R.id.count_label)
        lastLine = findViewById(R.id.last_line)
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
        val all = RelapseStore.all(this)
        val days = RelapseStore.daysSince(this)
        if (days == null) {
            count.text = "–"
            countLabel.text = "No relapses logged"
            lastLine.text = "Log your most recent relapse date to start counting."
        } else {
            count.text = days.toString()
            countLabel.text = if (days == 1L) "day since last relapse" else "days since last relapse"
            lastLine.text = "Last relapse: ${RelapseStore.format(all.first())}"
        }
        monthTitle.text = calendar.month.format(monthFmt)
        calendar.relapses = all.toSet()

        history.removeAllViews()
        historyEmpty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        all.forEach { d ->
            val row = layoutInflater.inflate(R.layout.item_relapse, history, false)
            row.findViewById<TextView>(R.id.date).text = RelapseStore.format(d)
            val streak = RelapseStore.streakEndingAt(this, d)
            row.findViewById<TextView>(R.id.detail).text =
                if (streak == null) "First logged relapse" else "After a $streak-day streak"
            row.setOnClickListener { editOrDelete(d) }
            history.addView(row)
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
        if (d in RelapseStore.all(this)) editOrDelete(d) else confirmLog(d)
    }

    private fun confirmLog(d: LocalDate) {
        if (d in RelapseStore.all(this)) {
            toast("A relapse is already logged for ${RelapseStore.format(d)}"); return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Log relapse on ${RelapseStore.format(d)}?")
            .setMessage("Your group will be notified.")
            .setPositiveButton("Log relapse") { _, _ -> logRelapse(d) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun logRelapse(d: LocalDate) {
        if (!RelapseStore.add(this, d)) return
        val streak = RelapseStore.streakEndingAt(this, d)
        val whenText = when (d) {
            LocalDate.now() -> "today"
            LocalDate.now().minusDays(1) -> "yesterday (${RelapseStore.format(d)})"
            else -> "on ${RelapseStore.format(d)}"
        }
        val msg = buildString {
            append("Logged a relapse ").append(whenText).append('.')
            if (streak != null) append(" Previous streak: ").append(plural(streak)).append('.')
        }
        notifyGroup(msg)
        calendar.month = YearMonth.from(d)
        refresh()
    }

    // ---- Editing ----

    private fun editOrDelete(d: LocalDate) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Relapse on ${RelapseStore.format(d)}")
            .setItems(arrayOf("Change date", "Delete entry")) { _, which ->
                if (which == 0) pickDate("Correct date", d) { newDate -> changeDate(d, newDate) }
                else confirmDelete(d)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun changeDate(from: LocalDate, to: LocalDate) {
        if (from == to) return
        if (!RelapseStore.move(this, from, to)) {
            toast("A relapse is already logged for ${RelapseStore.format(to)}"); return
        }
        notifyGroup(
            "Corrected a relapse date: ${RelapseStore.format(from)} → ${RelapseStore.format(to)}." +
                currentCountSuffix()
        )
        calendar.month = YearMonth.from(to)
        refresh()
    }

    private fun confirmDelete(d: LocalDate) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete relapse on ${RelapseStore.format(d)}?")
            .setMessage("Your group will be notified of the change.")
            .setPositiveButton("Delete") { _, _ ->
                RelapseStore.remove(this, d)
                notifyGroup("Removed a relapse entry for ${RelapseStore.format(d)}." + currentCountSuffix())
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun currentCountSuffix(): String {
        val days = RelapseStore.daysSince(this) ?: return ""
        return " Now ${plural(days)} since last relapse."
    }

    // ---- Helpers ----

    private fun notifyGroup(text: String) {
        if (!Prefs.isConfigured(this)) {
            toast("Saved. (No group topic set, so the group was not notified.)"); return
        }
        // Normal priority on purpose: relapse updates should not sound like an emergency.
        Sender.sendAsync(this, text, Ntfy.PRIORITY_DEFAULT, "calendar")
        toast("Saved — group notified")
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
        /** Short label for the main screen card. */
        fun summary(ctx: android.content.Context): String {
            val d = RelapseStore.daysSince(ctx) ?: return "Relapse tracker — tap to start"
            return if (d == 1L) "1 day since last relapse" else "$d days since last relapse"
        }
    }
}
