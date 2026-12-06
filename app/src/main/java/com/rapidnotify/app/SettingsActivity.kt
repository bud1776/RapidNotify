package com.rapidnotify.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.security.SecureRandom

/** Global settings, or one group's settings when started with [EXTRA_GROUP]. */
class SettingsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_GROUP = "group_id"

        fun global(ctx: Context) = Intent(ctx, SettingsActivity::class.java)
        fun forGroup(ctx: Context, g: Group) =
            Intent(ctx, SettingsActivity::class.java).putExtra(EXTRA_GROUP, g.id)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        val root = findViewById<android.view.View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        val tb = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(tb)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        tb.setNavigationOnClickListener { finish() }

        val groupId = intent.getStringExtra(EXTRA_GROUP)
        if (groupId != null && Groups.get(this, groupId) == null) { finish(); return }
        tb.title = if (groupId == null) "Global settings" else "Group settings"
        if (savedInstanceState == null) {
            val f = if (groupId == null) GlobalSettingsFragment()
            else GroupSettingsFragment().apply { arguments = Bundle().apply { putString(EXTRA_GROUP, groupId) } }
            supportFragmentManager.beginTransaction().replace(R.id.container, f).commit()
        }
    }

    override fun onResume() {
        super.onResume()
        // Someone left the app and came back: require the PIN again.
        if (PinLock.isLocked(this)) finish()
    }
}

abstract class BaseSettingsFragment : PreferenceFragmentCompat() {
    protected fun toast(s: String) = Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()

    /** Runs after the preference value is persisted. */
    protected fun afterSave(block: () -> Unit) = view?.post(block) ?: block()
}

class GlobalSettingsFragment : BaseSettingsFragment() {

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@registerForActivityResult
            val app = requireContext().applicationContext
            Thread {
                val err = Exporter.writeTo(app, uri)
                view?.post { toast(if (err == null) "Export saved" else "Export failed: $err") }
            }.start()
        }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.prefs_global, rootKey)
        val ctx = requireContext()
        updatePinPref()

        findPreference<Preference>("battery")?.setOnPreferenceClickListener {
            if (MainActivity.isBatteryExempt(ctx)) toast("Already allowed ✓")
            else MainActivity.askBatteryExemption(requireActivity())
            true
        }
        findPreference<Preference>("notif_settings")?.setOnPreferenceClickListener {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            )
            true
        }
        findPreference<Preference>("export")?.setOnPreferenceClickListener {
            exportLauncher.launch(Exporter.defaultFileName())
            true
        }
        findPreference<Preference>("version")?.summary = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull()
    }

    override fun onResume() {
        super.onResume()
        findPreference<Preference>("battery")?.summary =
            if (MainActivity.isBatteryExempt(requireContext())) "Allowed ✓"
            else "Not allowed — alerts may be delayed when the phone is idle. Tap to fix."
    }

    private fun updatePinPref() {
        val ctx = requireContext()
        findPreference<Preference>(Prefs.KEY_PIN)?.apply {
            if (Prefs.hasPin(ctx)) {
                title = "PIN lock: ON"
                summary = "A PIN is required to view messages, Recovery, Verses and settings. Tap to change or remove."
                setOnPreferenceClickListener {
                    MaterialAlertDialogBuilder(ctx)
                        .setTitle("PIN lock")
                        .setItems(arrayOf("Change PIN", "Remove PIN")) { _, which ->
                            if (which == 0) Dialogs.setNewPin(ctx) { updatePinPref() }
                            else { Prefs.setPin(ctx, null); toast("PIN removed"); updatePinPref() }
                        }
                        .show()
                    true
                }
            } else {
                title = "PIN lock: OFF"
                summary = "Require a PIN to view messages in the app. Sending alerts never needs the PIN."
                setOnPreferenceClickListener { Dialogs.setNewPin(ctx) { updatePinPref() }; true }
            }
        }
    }
}

class GroupSettingsFragment : BaseSettingsFragment() {

    private lateinit var group: Group

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        group = Group(requireArguments().getString(SettingsActivity.EXTRA_GROUP)!!)
        // Every preference on this screen reads and writes this group's own settings file.
        preferenceManager.sharedPreferencesName = Groups.prefsName(group.id)
        setPreferencesFromResource(R.xml.prefs_group, rootKey)
        val ctx = requireContext()
        val reconnect = { afterSave { ListenerService.start(ctx, reconnect = true) } }

        findPreference<EditTextPreference>(Group.KEY_NAME)?.apply {
            setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { group.name(ctx) }
            setOnPreferenceChangeListener { _, v ->
                val ok = (v as String).isNotBlank()
                if (!ok) toast("Give the group a name")
                ok
            }
        }
        findPreference<EditTextPreference>(Group.KEY_USERNAME)?.apply {
            summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                it.text?.trim().takeUnless { t -> t.isNullOrEmpty() } ?: "Not set — messages are sent without a name"
            }
        }
        findPreference<EditTextPreference>(Group.KEY_EMERGENCY)?.apply {
            summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                it.text?.trim().takeUnless { t -> t.isNullOrEmpty() } ?: Group.DEFAULT_EMERGENCY
            }
        }
        findPreference<EditTextPreference>(Group.KEY_SERVER)?.apply {
            setOnBindEditTextListener { it.inputType = InputType.TYPE_TEXT_VARIATION_URI }
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { group.server(ctx) }
            setOnPreferenceChangeListener { _, v ->
                val s = (v as String).trim()
                val ok = s.isEmpty() || s.startsWith("https://") || s.startsWith("http://")
                if (!ok) toast("Server must start with https://") else reconnect()
                ok
            }
        }
        findPreference<EditTextPreference>(Group.KEY_TOPIC)?.apply {
            setOnBindEditTextListener { it.inputType = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD }
            summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                it.text?.trim().takeUnless { t -> t.isNullOrEmpty() } ?: "Not set — required"
            }
            setOnPreferenceChangeListener { _, v ->
                val ok = Group.isValidTopic(v as String)
                if (!ok) toast("Topic may only contain letters, numbers, - and _ (max 64)") else reconnect()
                ok
            }
        }
        findPreference<Preference>("generate_topic")?.setOnPreferenceClickListener {
            val chars = "abcdefghijkmnpqrstuvwxyz23456789"
            val rnd = SecureRandom()
            val topic = "rapid-" + (1..20).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
            findPreference<EditTextPreference>(Group.KEY_TOPIC)?.text = topic
            reconnect()
            toast("New topic created. Share it with your group.")
            true
        }
        findPreference<EditTextPreference>(Group.KEY_TOKEN)?.apply {
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                if (it.text.isNullOrBlank()) "None (public server/topic)" else "Set"
            }
            setOnPreferenceChangeListener { _, _ -> reconnect(); true }
        }
        findPreference<Preference>("share")?.setOnPreferenceClickListener {
            if (!group.isConfigured(ctx)) { toast("Set a topic first"); return@setOnPreferenceClickListener true }
            val text = "Join my RapidNotify alert group “${group.name(ctx)}”.\n\n" +
                "Server: ${group.server(ctx)}\nTopic: ${group.topic(ctx)}\n\n" +
                "Open RapidNotify → ⚙ → Add group, and enter the server and topic above."
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                    "Share group settings"
                )
            )
            true
        }
        findPreference<Preference>("add_widget")?.setOnPreferenceClickListener {
            addWidget(ctx)
            true
        }
        findPreference<Preference>("delete_group")?.apply {
            title = SpannableString(title).apply {
                setSpan(ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.alert_red)), 0, length, 0)
            }
            setOnPreferenceClickListener { confirmDelete(); true }
        }
    }

    private fun addWidget(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        if (!mgr.isRequestPinAppWidgetSupported) {
            toast("Long-press your home screen → Widgets → RapidNotify")
            return
        }
        // Remember the group for the widget-setup screen, and also get told the new widget's id.
        Groups.setPendingWidgetGroup(ctx, group)
        val callback = PendingIntent.getBroadcast(
            ctx, group.id.hashCode(),
            Intent(ctx, AlertWidget::class.java).setAction(AlertWidget.ACTION_PINNED)
                .putExtra(SettingsActivity.EXTRA_GROUP, group.id),
            // Mutable: the launcher adds the new widget's id to this intent.
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        mgr.requestPinAppWidget(ComponentName(ctx, AlertWidget::class.java), null, callback)
    }

    private fun confirmDelete() {
        val ctx = requireContext()
        val only = Groups.count(ctx) == 1
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Delete “${group.name(ctx)}”?")
            .setMessage(
                "This removes the group's settings, messages and relapse history from this phone, and its home screen " +
                    "widgets will stop working. Other members are not affected." +
                    if (only) "\n\nThis is your only group, so a new empty group will be created." else ""
            )
            .setPositiveButton("Delete") { _, _ ->
                Groups.delete(ctx, group)
                ListenerService.start(ctx, reconnect = true)
                AlertWidget.refreshAll(ctx)
                toast("Group deleted")
                requireActivity().finish()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
