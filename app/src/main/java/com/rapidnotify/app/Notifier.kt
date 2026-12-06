package com.rapidnotify.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object Notifier {
    // v1.2: new id. Channel sound settings can't be changed after creation, and the old
    // "urgent" channel used the alarm stream, which ignores vibrate/silent mode.
    const val CH_URGENT = "urgent_v2"
    private const val CH_URGENT_OLD = "urgent"
    const val CH_MESSAGES = "messages"
    const val CH_SILENT = "silenced"
    const val CH_SERVICE = "service"
    const val SERVICE_NOTIFICATION_ID = 1

    private val VIBRATE_URGENT = longArrayOf(0, 600, 250, 600, 250, 600, 250, 1200)
    private val VIBRATE_NORMAL = longArrayOf(0, 300, 200, 300)

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)

        nm.deleteNotificationChannel(CH_URGENT_OLD)
        // Default notification sound + usage: rings when the ringer is on, only vibrates
        // in vibrate mode, silent in silent mode, and follows Do Not Disturb.
        val urgent = NotificationChannel(CH_URGENT, "Urgent alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Emergency button alerts from your group"
            enableVibration(true)
            vibrationPattern = VIBRATE_URGENT
            enableLights(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val messages = NotificationChannel(CH_MESSAGES, "Group messages", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Typed messages from your group"
            enableVibration(true)
            vibrationPattern = VIBRATE_NORMAL
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val silent = NotificationChannel(CH_SILENT, "Silenced messages", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Messages received while notifications are silenced"
            setSound(null, null)
            enableVibration(false)
        }
        val service = NotificationChannel(CH_SERVICE, "Connection status", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Keeps the connection to the server alive. Safe to hide."
            setShowBadge(false)
        }
        nm.createNotificationChannels(listOf(urgent, messages, silent, service))
    }

    private fun openAppIntent(ctx: Context, group: Group? = null): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        group?.let { i.putExtra(MainActivity.EXTRA_GROUP, it.id) }
        return PendingIntent.getActivity(
            ctx, group?.id?.hashCode() ?: 0, i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    fun showMessage(ctx: Context, group: Group, m: Message) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val urgent = m.urgent
        val snoozed = Prefs.isSnoozed(ctx)
        val masked = group.mask(ctx)
        val channel = when {
            snoozed -> CH_SILENT
            urgent -> CH_URGENT
            else -> CH_MESSAGES
        }
        // With several groups, say which one (unless the group hides message details).
        val groupLabel = if (!masked && Groups.count(ctx) > 1) group.name(ctx) else null
        val title = when {
            urgent && groupLabel != null -> "🚨 Urgent · $groupLabel"
            urgent -> "🚨 Urgent alert"
            groupLabel != null -> groupLabel
            else -> "RapidNotify"
        }
        val text = if (masked) "New alert — open the app to view" else m.text

        val publicVersion = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(title)
            .setContentText("New alert — open the app to view")
            .build()

        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setColor(ContextCompat.getColor(ctx, R.color.alert_red))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(if (masked) null else NotificationCompat.BigTextStyle().bigText(m.text))
            .setWhen(m.time)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx, group))
            // CATEGORY_MESSAGE (not ALARM) so Do Not Disturb's "allow alarms" doesn't let it through.
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(if (snoozed) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()

        try {
            NotificationManagerCompat.from(ctx).notify((group.id + m.id).hashCode(), n)
        } catch (_: SecurityException) {
        }
    }

    fun serviceNotification(ctx: Context, status: String): Notification =
        NotificationCompat.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle("RapidNotify")
            .setContentText(status)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openAppIntent(ctx))
            .build()
}
