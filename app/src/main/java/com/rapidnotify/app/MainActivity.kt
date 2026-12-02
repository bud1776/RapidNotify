package com.rapidnotify.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.HapticFeedbackConstants
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.rapidnotify.app.Prefs.onboarded
import java.util.Date

class MainActivity : AppCompatActivity() {

    private lateinit var alertButton: MaterialButton
    private lateinit var sendButton: MaterialButton
    private lateinit var input: TextInputEditText
    private lateinit var status: TextView
    private lateinit var preview: TextView
    private lateinit var snoozeBanner: TextView
    private lateinit var list: ListView
    private lateinit var emptyView: TextView
    private lateinit var lockedView: TextView
    private lateinit var trackerTile: TextView
    private lateinit var versesTile: TextView
    private lateinit var adapter: MessageAdapter
    private val main = Handler(Looper.getMainLooper())
    private var sending = false

    private val onMessages: () -> Unit = { refreshMessages() }
    private val onStatus: () -> Unit = { refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        setSupportActionBar(findViewById<MaterialToolbar>(R.id.toolbar))

        alertButton = findViewById(R.id.alert_button)
        sendButton = findViewById(R.id.send_button)
        input = findViewById(R.id.message_input)
        status = findViewById(R.id.status)
        preview = findViewById(R.id.preview)
        snoozeBanner = findViewById(R.id.snooze_banner)
        list = findViewById(R.id.list)
        emptyView = findViewById(R.id.empty)
        lockedView = findViewById(R.id.locked)
        trackerTile = findViewById(R.id.tracker_tile)
        versesTile = findViewById(R.id.verses_tile)
        // Both sections open the same way: a tile on the main screen, behind the PIN if one is set.
        trackerTile.setOnClickListener {
            Dialogs.askPin(this) { startActivity(Intent(this, RelapseActivity::class.java)) }
        }
        versesTile.setOnClickListener {
            Dialogs.askPin(this) { startActivity(Intent(this, VersesActivity::class.java)) }
        }

        adapter = MessageAdapter(this)
        list.adapter = adapter

        alertButton.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            sendEmergency()
        }
        sendButton.setOnClickListener { sendTyped() }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) { sendTyped(); true } else false
        }
        snoozeBanner.setOnClickListener {
            Prefs.setSnoozeUntil(this, 0)
            refreshSnooze()
        }
        lockedView.setOnClickListener { Dialogs.askPin(this) { refreshMessages() } }
        status.setOnClickListener { if (!Prefs.isConfigured(this)) openSettings() }

        if (!onboarded) onboard()
    }

    override fun onResume() {
        super.onResume()
        MessageStore.addListener(onMessages)
        ListenerService.addStatusListener(onStatus)
        ListenerService.start(this)
        refreshAll()
    }

    override fun onPause() {
        MessageStore.removeListener(onMessages)
        ListenerService.removeStatusListener(onStatus)
        super.onPause()
    }

    private fun refreshAll() {
        refreshStatus()
        refreshSnooze()
        refreshMessages()
        preview.text = if (Prefs.isConfigured(this))
            "Sends: “${Prefs.withName(this, Prefs.emergencyMessage(this))}”"
        else ""
    }

    private fun refreshStatus() {
        if (!Prefs.isConfigured(this)) {
            status.text = "⚙️  No group topic set — tap here to set up"
            status.setTextColor(ContextCompat.getColor(this, R.color.alert_red))
            return
        }
        status.setTextColor(
            ContextCompat.getColor(this, if (ListenerService.connected) R.color.ok_green else R.color.muted)
        )
        status.text = (if (ListenerService.connected) "●  " else "○  ") + ListenerService.status
    }

    private fun refreshSnooze() {
        val until = Prefs.snoozeUntil(this)
        if (until > System.currentTimeMillis()) {
            val label = if (until == Long.MAX_VALUE) "until you turn them back on"
            else "until " + DateFormat.getTimeFormat(this).format(Date(until))
            snoozeBanner.text = "🔕  Notifications silenced $label · tap to unmute"
            snoozeBanner.visibility = View.VISIBLE
        } else {
            snoozeBanner.visibility = View.GONE
        }
        invalidateOptionsMenu()
    }

    private fun refreshMessages() {
        val locked = PinLock.isLocked(this)
        val lock = "\uD83D\uDD12"
        trackerTile.visibility = if (Prefs.showTracker(this)) View.VISIBLE else View.GONE
        trackerTile.text = tileText("\uD83D\uDDD3\uFE0F  Recovery", if (locked) lock else RelapseActivity.summary(this))
        versesTile.text = tileText("\uD83D\uDCD6  Verses", if (locked) lock else "Read & save")
        val msgs = MessageStore.all(this)
        lockedView.visibility = if (locked) View.VISIBLE else View.GONE
        list.visibility = if (locked) View.GONE else View.VISIBLE
        emptyView.visibility = if (!locked && msgs.isEmpty()) View.VISIBLE else View.GONE
        adapter.clear()
        if (!locked) adapter.addAll(msgs)
    }

    private fun tileText(title: String, sub: String): CharSequence =
        androidx.core.text.buildSpannedString {
            append(title, android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0)
            append("\n")
            append(sub, android.text.style.ForegroundColorSpan(ContextCompat.getColor(this@MainActivity, R.color.muted)), 0)
        }

    // ---- Sending ----

    private fun sendEmergency() {
        if (sending) return
        if (!Prefs.isConfigured(this)) {
            Toast.makeText(this, "Set your group topic first", Toast.LENGTH_SHORT).show()
            openSettings(); return
        }
        sending = true
        alertButton.isEnabled = false
        alertButton.text = "SENDING…"
        val app = applicationContext
        Thread {
            val r = Sender.sendEmergency(app)
            main.post { showResult(r) }
        }.start()
    }

    private fun showResult(r: Sender.Result) {
        val (label, color) = when (r) {
            Sender.Result.SENT -> "SENT ✓" to R.color.ok_green
            Sender.Result.QUEUED -> "QUEUED\n(retrying)" to R.color.warn_amber
            Sender.Result.NOT_CONFIGURED -> "NOT SET UP" to R.color.muted
        }
        if (r == Sender.Result.QUEUED) {
            Toast.makeText(this, "No connection — the alert will be sent as soon as possible", Toast.LENGTH_LONG).show()
        }
        alertButton.text = label
        alertButton.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, color))
        alertButton.isEnabled = true
        main.postDelayed({
            sending = false
            alertButton.text = getString(R.string.alert_button)
            alertButton.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.alert_red))
        }, 3000)
    }

    private fun sendTyped() {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        if (!Prefs.isConfigured(this)) {
            Toast.makeText(this, "Set your group topic first", Toast.LENGTH_SHORT).show()
            openSettings(); return
        }
        input.setText("")
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        val app = applicationContext
        Thread {
            val r = Sender.send(app, text, urgent = false)
            main.post {
                Toast.makeText(
                    this,
                    if (r == Sender.Result.SENT) "Message sent" else "No connection — message queued",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    // ---- Menu ----

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        menu.findItem(R.id.action_snooze)?.setIcon(
            if (Prefs.isSnoozed(this)) R.drawable.ic_bell_off else R.drawable.ic_bell
        )
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_snooze -> Dialogs.snooze(this) { refreshSnooze() }
            R.id.action_settings -> openSettings()
            R.id.action_clear -> {
                if (PinLock.isLocked(this)) Dialogs.askPin(this) { confirmClear() } else confirmClear()
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun confirmClear() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Clear message history?")
            .setPositiveButton("Clear") { _, _ -> MessageStore.clear(this) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openSettings() {
        Dialogs.askPin(this, "Enter PIN to open settings") {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    // ---- First run ----

    private fun onboard() {
        onboarded = true
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else {
            askBatteryExemption(this)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) askBatteryExemption(this)
    }

    companion object {
        fun isBatteryExempt(ctx: Context) =
            ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

        @SuppressLint("BatteryLife")
        fun askBatteryExemption(ctx: Context) {
            if (isBatteryExempt(ctx)) return
            MaterialAlertDialogBuilder(ctx)
                .setTitle("Allow background delivery")
                .setMessage(
                    "To receive alerts instantly (without Google Play Services), RapidNotify keeps a " +
                        "connection open to the server. Please allow it to ignore battery optimization, " +
                        "otherwise alerts may be delayed while your phone is idle."
                )
                .setPositiveButton("Allow") { _, _ ->
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                        )
                    }.onFailure {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                }
                .setNegativeButton("Not now", null)
                .show()
        }
    }
}

private class MessageAdapter(ctx: Context) : ArrayAdapter<Message>(ctx, R.layout.item_message) {
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val v = convertView ?: View.inflate(context, R.layout.item_message, null)
        val m = getItem(position)!!
        val text = v.findViewById<TextView>(R.id.text)
        val meta = v.findViewById<TextView>(R.id.meta)
        text.text = m.text
        val urgent = m.urgent
        text.setTextColor(
            ContextCompat.getColor(context, if (urgent) R.color.alert_red else R.color.text_primary)
        )
        val ago = DateUtils.getRelativeTimeSpanString(m.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        val clock = DateFormat.getTimeFormat(context).format(Date(m.time))
        meta.text = buildString {
            if (urgent) append("🚨 URGENT · ")
            if (m.mine) append("You · ")
            append(clock).append(" (").append(ago).append(")")
        }
        return v
    }
}
