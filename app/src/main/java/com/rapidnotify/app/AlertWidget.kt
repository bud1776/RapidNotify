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

/** One-tap home screen button that fires the pre-configured emergency message. */
class AlertWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_FIRE = "com.rapidnotify.app.WIDGET_FIRE"
        private const val LABEL = "🚨\nALERT"

        private fun views(ctx: Context, label: String): RemoteViews =
            RemoteViews(ctx.packageName, R.layout.widget_alert).apply {
                setTextViewText(R.id.widget_button, label)
                val pi = PendingIntent.getBroadcast(
                    ctx, 0,
                    Intent(ctx, AlertWidget::class.java).setAction(ACTION_FIRE),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                setOnClickPendingIntent(R.id.widget_button, pi)
            }

        private fun updateAll(ctx: Context, label: String) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, AlertWidget::class.java))
            if (ids.isNotEmpty()) mgr.updateAppWidget(ids, views(ctx, label))
        }
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        mgr.updateAppWidget(ids, views(ctx, LABEL))
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action != ACTION_FIRE) return
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        val pending = goAsync()
        updateAll(app, "Sending…")
        Thread {
            val result = runCatching { Sender.sendEmergency(app) }.getOrDefault(Sender.Result.QUEUED)
            main.post {
                val (label, toast) = when (result) {
                    Sender.Result.SENT -> "SENT ✓" to "Alert sent"
                    Sender.Result.QUEUED -> "QUEUED" to "No connection — alert queued, will retry"
                    Sender.Result.NOT_CONFIGURED -> "SETUP" to "Open RapidNotify and set a topic first"
                }
                updateAll(app, label)
                Toast.makeText(app, toast, Toast.LENGTH_SHORT).show()
                main.postDelayed({ updateAll(app, LABEL) }, 4000)
                pending.finish()
            }
        }.start()
        ListenerService.start(app)
    }
}
