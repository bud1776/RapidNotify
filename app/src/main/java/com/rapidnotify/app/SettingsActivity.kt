package com.rapidnotify.app

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.security.SecureRandom

class SettingsActivity : AppCompatActivity() {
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
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().replace(R.id.container, SettingsFragment()).commit()
        }
    }

    override fun onResume() {
        super.onResume()
        // Someone left the app and came back: require the PIN again.
        if (PinLock.isLocked(this)) finish()
    }
}

class SettingsFragment : PreferenceFragmentCompat() {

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
        setPreferencesFromResource(R.xml.preferences, rootKey)
        val ctx = requireContext()

        findPreference<EditTextPreference>(Prefs.KEY_USERNAME)?.apply {
            summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                it.text?.trim().takeUnless { t -> t.isNullOrEmpty() } ?: "Not set — messages are sent without a name"
            }
        }
        findPreference<EditTextPreference>(Prefs.KEY_EMERGENCY)?.apply {
            summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                it.text?.trim().takeUnless { t -> t.isNullOrEmpty() } ?: Prefs.DEFAULT_EMERGENCY
            }
        }
        findPreference<EditTextPreference>(Prefs.KEY_SERVER)?.apply {
            setOnBindEditTextListener { it.inputType = InputType.TYPE_TEXT_VARIATION_URI }
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { Prefs.server(ctx) }
            setOnPreferenceChangeListener { _, v ->
                val s = (v as String).trim()
                val ok = s.isEmpty() || s.startsWith("https://") || s.startsWith("http://")
                if (!ok) toast("Server must start with https://")
                else main { ListenerService.start(ctx, reconnect = true) }
                ok
            }
        }
        findPreference<EditTextPreference>(Prefs.KEY_TOPIC)?.apply {
            setOnBindEditTextListener { it.inputType = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD }
            summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                it.text?.trim().takeUnless { t -> t.isNullOrEmpty() } ?: "Not set — required"
            }
            setOnPreferenceChangeListener { _, v ->
                val ok = Prefs.isValidTopic(v as String)
                if (!ok) toast("Topic may only contain letters, numbers, - and _ (max 64)")
                else main { ListenerService.start(ctx, reconnect = true) }
                ok
            }
        }
        findPreference<Preference>("generate_topic")?.setOnPreferenceClickListener {
            val chars = "abcdefghijkmnpqrstuvwxyz23456789"
            val rnd = SecureRandom()
            val topic = "rapid-" + (1..20).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
            findPreference<EditTextPreference>(Prefs.KEY_TOPIC)?.text = topic
            ListenerService.start(ctx, reconnect = true)
            toast("New topic created. Share it with your group.")
            true
        }
        findPreference<EditTextPreference>(Prefs.KEY_TOKEN)?.apply {
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                if (it.text.isNullOrBlank()) "None (public server/topic)" else "Set"
            }
            setOnPreferenceChangeListener { _, _ -> main { ListenerService.start(ctx, reconnect = true) }; true }
        }
        findPreference<Preference>("share")?.setOnPreferenceClickListener {
            if (!Prefs.isConfigured(ctx)) { toast("Set a topic first"); return@setOnPreferenceClickListener true }
            val text = "Join my RapidNotify alert group.\n\nServer: ${Prefs.server(ctx)}\nTopic: ${Prefs.topic(ctx)}\n\n" +
                "Open RapidNotify → Settings and enter the server and topic above."
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                    "Share group settings"
                )
            )
            true
        }

        findPreference<SwitchPreferenceCompat>(Prefs.KEY_MASK)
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
        findPreference<Preference>("add_widget")?.setOnPreferenceClickListener {
            val mgr = android.appwidget.AppWidgetManager.getInstance(ctx)
            if (mgr.isRequestPinAppWidgetSupported) {
                mgr.requestPinAppWidget(android.content.ComponentName(ctx, AlertWidget::class.java), null, null)
            } else {
                toast("Long-press your home screen \u2192 Widgets \u2192 RapidNotify")
            }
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
                summary = "A PIN is required to view messages and change settings. Tap to change or remove."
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

    private fun toast(s: String) = Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()

    /** Runs after the preference value is persisted. */
    private fun main(block: () -> Unit) = view?.post(block) ?: block()
}
