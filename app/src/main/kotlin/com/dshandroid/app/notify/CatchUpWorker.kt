package com.dshandroid.app.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.PendingIntent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dshandroid.app.MainActivity
import com.dshandroid.app.data.GatewayClient
import com.dshandroid.app.data.PeakPolicy
import com.dshandroid.app.data.PeakSchedule
import com.dshandroid.app.data.cache.NotifyPrefsStore
import com.dshandroid.app.data.cache.OperationsJournal
import com.dshandroid.app.settings.ConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Periodic catch-up without a second persistent service (the original app ran
 * a whole second foreground service just to tick every 30 s):
 * - re-checks unknown operations receipts (completes forgotten silently),
 * - refreshes peak schedule and fires due peak alerts.
 * Also used as the one-shot scheduled peak alert (unique work per next event).
 */
class CatchUpWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        val cacheDir = File(ctx.cacheDir, "dsh_cache")
        val cfg = ConfigStore(ctx).load() ?: return@withContext Result.success()
        val prefs = NotifyPrefsStore(cacheDir).load()
        val client = GatewayClient(cfg.baseUrl, cfg.token, cfg.clientId)
        try {
            // Catch-up: resolve unknown receipts without spamming the user.
            val journal = OperationsJournal(cacheDir)
            val executor = client.operationsExecutor(journal)
            journal.loadActive(System.currentTimeMillis())
                .filter { it.phase == "unknown" }
                .take(20)
                .forEach { runCatching { executor.check(it.id) } }

            if (prefs.peaks) {
                val store = com.dshandroid.app.data.cache.PeakScheduleStore(cacheDir)
                val now = System.currentTimeMillis()
                var schedule = store.load(now)
                if (schedule == null) {
                    client.peakSchedule()?.let { fetched ->
                        store.save(fetched, now)
                        schedule = fetched
                    }
                }
                schedule?.let { s ->
                    if (s.enabled) {
                        val lastFired = store.lastFiredAt()
                        s.events.firstOrNull { PeakPolicy.isDue(now, it, s.validUntil, lastFired) }?.let { ev ->
                            postPeakNotification(ctx, ev.intoPeak, ev.at, now < ev.at)
                            store.setLastFiredAt(ev.at)
                        }
                        schedulePeakWork(ctx, s, now)
                    }
                }
            }
            Result.success()
        } catch (e: Exception) {
            // Transient network failure: WorkManager backoff retries later.
            Result.retry()
        }
    }

    private fun postPeakNotification(ctx: Context, intoPeak: Boolean, at: Long, upcoming: Boolean) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Peak pricing alerts", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(ctx, 8811, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))
        val title = if (intoPeak) "Entering peak pricing" else "Entering off-peak pricing"
        val body = (if (upcoming) "at " else "since ") + time + " · dsh-cost-meter rules"
        val note = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("DSH Android · $title")
            .setContentText(body)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        // Inline permission guard (lint-recognized; mirrors RemoteNotifyService.canNotify).
        val notificationGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
          ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (notificationGranted) {
          runCatching { NotificationManagerCompat.from(ctx).notify(if (intoPeak) 8811 else 8812, note) }
        }
    }

    companion object {
        const val CHANNEL_ID = "dsh_peaks"
        private const val PERIODIC_NAME = "dsh-catchup"
        private const val PEAK_NAME = "dsh-peak-next"

        fun schedulePeriodic(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<CatchUpWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun cancelPeak(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork(PEAK_NAME)
        }

        fun schedulePeakWork(ctx: Context, schedule: PeakSchedule, now: Long = System.currentTimeMillis()) {
            val next = PeakPolicy.nextEvent(schedule, now) ?: return
            val delayMs = (next.notifyAt - now).coerceAtLeast(0L)
            val req = OneTimeWorkRequestBuilder<CatchUpWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(PEAK_NAME, ExistingWorkPolicy.REPLACE, req)
        }
    }
}
