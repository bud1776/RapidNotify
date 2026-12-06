package com.rapidnotify.app

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Groups.ensure(this) // moves pre-1.3 single-group settings into the first group
        Groups.all(this).firstOrNull()?.let { RelapseStore.migrateLegacy(this, it) } // and the relapse history
        Notifier.createChannels(this)
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "watchdog", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
        )
        registerActivityLifecycleCallbacks(PinLock)
    }
}

/** Remembers whether the PIN was entered; relocks as soon as the app leaves the foreground. */
object PinLock : Application.ActivityLifecycleCallbacks {
    private var started = 0
    var unlocked = false

    fun isLocked(ctx: Context) = Prefs.hasPin(ctx) && !unlocked

    override fun onActivityStarted(a: Activity) { started++ }
    override fun onActivityStopped(a: Activity) {
        started--
        if (started <= 0 && !a.isChangingConfigurations) unlocked = false
    }
    override fun onActivityCreated(a: Activity, b: Bundle?) {}
    override fun onActivityResumed(a: Activity) {}
    override fun onActivityPaused(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
    override fun onActivityDestroyed(a: Activity) {}
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ListenerService.start(context)
    }
}

/** Periodically makes sure the listener is running (in case the OS killed it). */
class WatchdogWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        ListenerService.start(applicationContext)
        return Result.success()
    }
}
