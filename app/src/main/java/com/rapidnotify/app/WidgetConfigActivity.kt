package com.rapidnotify.app

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Shown by the launcher when a widget is added: choose which group the button alerts. */
class WidgetConfigActivity : AppCompatActivity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED, result())
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }

        // Added from a group's settings, or there's only one group: nothing to ask.
        val preset = Groups.takePendingWidgetGroup(this) ?: Groups.all(this).singleOrNull()
        if (preset != null) { choose(preset); return }

        val groups = Groups.all(this)
        MaterialAlertDialogBuilder(this)
            .setTitle("Which group should this button alert?")
            .setItems(groups.map { it.name(this) }.toTypedArray()) { _, which -> choose(groups[which]) }
            .setNegativeButton("Cancel") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun choose(g: Group) {
        Groups.setWidgetGroup(this, widgetId, g)
        AlertWidget.update(this, widgetId)
        setResult(RESULT_OK, result())
        finish()
    }

    private fun result() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
}
