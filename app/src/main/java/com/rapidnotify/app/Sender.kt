package com.rapidnotify.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object Sender {
    enum class Result { SENT, QUEUED, NOT_CONFIGURED }

    /** Messages we are currently publishing, so the listener doesn't notify us about our own message. */
    private val pending = ConcurrentHashMap<String, Long>()
    private fun key(g: Group, body: String) = g.id + "\u0000" + body

    fun isOwnPending(g: Group, body: String): Boolean {
        val now = System.currentTimeMillis()
        pending.entries.removeIf { now - it.value > 120_000 }
        return pending.containsKey(key(g, body))
    }

    fun sendEmergency(ctx: Context, g: Group): Result =
        send(ctx, g, g.emergencyMessage(ctx), urgent = true)

    /** Blocking — call from a background thread. */
    fun send(ctx: Context, g: Group, raw: String, urgent: Boolean): Result =
        // High (4), not max (5): the alert is marked urgent by its tag instead.
        if (urgent) send(ctx, g, raw, Ntfy.PRIORITY_HIGH, Ntfy.TAG_URGENT)
        else send(ctx, g, raw, Ntfy.PRIORITY_HIGH, "speech_balloon")

    /** Blocking — call from a background thread. */
    fun send(ctx: Context, g: Group, raw: String, priority: Int, tags: String): Result {
        if (!g.isConfigured(ctx)) return Result.NOT_CONFIGURED
        val body = g.withName(ctx, raw)
        return if (publishNow(ctx, g, body, priority, tags)) {
            Result.SENT
        } else {
            enqueueRetry(ctx, g, body, priority, tags)
            Result.QUEUED
        }
    }

    /** Fire-and-forget version for UI code. */
    fun sendAsync(ctx: Context, g: Group, raw: String, priority: Int, tags: String) {
        val app = ctx.applicationContext
        Thread { runCatching { send(app, g, raw, priority, tags) } }.start()
    }

    internal fun publishNow(ctx: Context, g: Group, body: String, priority: Int, tags: String): Boolean {
        val app = ctx.applicationContext
        pending[key(g, body)] = System.currentTimeMillis()
        // Two quick attempts before falling back to the background queue.
        repeat(2) { attempt ->
            try {
                val id = Ntfy.publish(app, g, body, priority, tags)
                MessageStore.add(
                    app,
                    Message(g.id, id, System.currentTimeMillis(), body, priority, mine = true,
                        urgent = Ntfy.TAG_URGENT in tags.split(","))
                )
                return true
            } catch (e: Exception) {
                if (attempt == 0) Thread.sleep(700)
            }
        }
        return false
    }

    private fun enqueueRetry(ctx: Context, g: Group, body: String, priority: Int, tags: String) {
        val req = OneTimeWorkRequestBuilder<SendWorker>()
            .setInputData(workDataOf("group" to g.id, "body" to body, "priority" to priority, "tags" to tags))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx).enqueue(req)
    }
}

class SendWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val body = inputData.getString("body") ?: return Result.failure()
        // Queued before v1.3 (no group id): send to the current group.
        val g = Groups.get(applicationContext, inputData.getString("group"))
            ?: if (inputData.getString("group") == null) Groups.current(applicationContext) else return Result.failure()
        val priority = inputData.getInt("priority", Ntfy.PRIORITY_HIGH)
        val tags = inputData.getString("tags") ?: ""
        if (runAttemptCount > 30) return Result.failure()
        return if (Sender.publishNow(applicationContext, g, body, priority, tags)) {
            Result.success()
        } else {
            Result.retry()
        }
    }
}
