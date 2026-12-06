package com.rapidnotify.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import android.widget.Toast

/**
 * One-tap home screen button that fires a group's pre-configured emergency message.
 * Each widget is tied to one group, but never shows which one (privacy).
 */
class AlertWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_FIRE = "com.rapidnotify.app.WIDGET_FIRE"
        const val ACTION_PINNED = "com.rapidnotify.app.WIDGET_PINNED"
        private const val LABEL = "🚨\nALERT"

        private fun views(ctx: Context, widgetId: Int, label: String): RemoteViews =
            RemoteViews(ctx.packageName, R.layout.widget_alert).apply {
                setTextViewText(R.id.widget_label, label)
                val pi = PendingIntent.getBroadcast(
                    ctx, widgetId,
                    Intent(ctx, AlertWidget::class.java).setAction(ACTION_FIRE)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                setOnClickPendingIntent(R.id.widget_root, pi)
            }

        fun update(ctx: Context, widgetId: Int, label: String = LABEL) =
            AppWidgetManager.getInstance(ctx).updateAppWidget(widgetId, views(ctx, widgetId, label))

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            mgr.getAppWidgetIds(ComponentName(ctx, AlertWidget::class.java)).forEach { update(ctx, it) }
        }
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(ctx, it) }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) {
        ids.forEach { Groups.removeWidget(ctx, it) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val app = ctx.applicationContext
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        when (intent.action) {
            ACTION_PINNED -> {
                // The launcher placed a widget the user added from a group's settings.
                Groups.takePendingWidgetGroup(app) // used up; don't let it leak into a later manual add
                val g = Groups.get(app, intent.getStringExtra(SettingsActivity.EXTRA_GROUP))
                if (g != null && widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    Groups.setWidgetGroup(app, widgetId, g)
                    update(app, widgetId)
                }
            }
            ACTION_FIRE -> fire(app, widgetId)
        }
    }

    private fun fire(app: Context, widgetId: Int) {
        val main = Handler(Looper.getMainLooper())
        val group = Groups.forWidget(app, widgetId)
        if (group == null) {
            update(app, widgetId, "SETUP")
            Toast.makeText(app, "This widget's group was deleted. Remove it and add a new one.", Toast.LENGTH_LONG).show()
            main.postDelayed({ update(app, widgetId) }, 4000)
            return
        }
        val pending = goAsync()
        update(app, widgetId, "Sending…")
        Thread {
            val result = runCatching { Sender.sendEmergency(app, group) }.getOrDefault(Sender.Result.QUEUED)
            main.post {
                val (label, toast) = when (result) {
                    Sender.Result.SENT -> "SENT ✓" to "Alert sent"
                    Sender.Result.QUEUED -> "QUEUED" to "No connection — alert queued, will retry"
                    Sender.Result.NOT_CONFIGURED -> "SETUP" to "Open RapidNotify and set a topic first"
                }
                update(app, widgetId, label)
                Toast.makeText(app, toast, Toast.LENGTH_SHORT).show()
                main.postDelayed({ update(app, widgetId) }, 4000)
                pending.finish()
            }
        }.start()
        ListenerService.start(app)
    }
}
