package com.backup.source

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit

internal const val SHOW_WATCH_NOTIFICATION = false

internal fun ensureWatchChannel(c: Context) {
    if (!SHOW_WATCH_NOTIFICATION) return
    if (Build.VERSION.SDK_INT >= 26) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel("watch") == null) {
            nm.createNotificationChannel(
                NotificationChannel("watch", "مراقبة النسخ الاحتياطي", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }
}

internal fun buildWatchForegroundInfo(c: Context): ForegroundInfo {
    ensureWatchChannel(c)
    val n = NotificationCompat.Builder(c, "watch")
        .setContentTitle("النسخ الاحتياطي يعمل")
        .setContentText("مراقبة الرسائل والمكالمات وجهات الاتصال")
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setOngoing(true)
        .build()
    val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
    return ForegroundInfo(1, n, type)
}

internal fun tryStartWatcherService(c: Context) {
    try {
        val intent = Intent(c, WatcherService::class.java)
        if (SHOW_WATCH_NOTIFICATION) {
            ContextCompat.startForegroundService(c, intent)
        } else {
            c.startService(intent)
        }
    } catch (_: Exception) {
    }
}

class SyncWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun getForegroundInfo(): ForegroundInfo = buildWatchForegroundInfo(applicationContext)

    override suspend fun doWork(): Result = try {
        tryStartWatcherService(applicationContext)
        withTimeout(9 * 60_000L) { Sync.run(applicationContext) }
        Result.success()
    } catch (e: Exception) {
        AuthHelper.setLastError(applicationContext, e.message ?: "تعذرت المزامنة، ستتم إعادة المحاولة")
        Result.retry()
    }
}

/**
 * عامل احتياطي على مستوى نظام التشغيل (ContentUriTriggers):
 * يستيقظ تلقائياً عند وصول رسالة أو مكالمة أو جهة اتصال جديدة حتى لو كان التطبيق مغلقاً.
 */
class ContentWatchWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun getForegroundInfo(): ForegroundInfo = buildWatchForegroundInfo(applicationContext)

    override suspend fun doWork(): Result {
        try {
            tryStartWatcherService(applicationContext)
            Sync.captureLocally(applicationContext)
            if (Sync.isNetworkAvailable(applicationContext)) {
                withTimeout(9 * 60_000L) { Sync.run(applicationContext) }
            } else {
                Scheduler.now(applicationContext)
            }
        } catch (e: Exception) {
            AuthHelper.setLastError(applicationContext, e.message ?: "تعذرت المزامنة، ستتم إعادة المحاولة")
            Scheduler.now(applicationContext)
        } finally {
            Scheduler.watchContent(applicationContext, replace = true)
        }
        return Result.success()
    }
}

object Scheduler {
    private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun now(c: Context) {
        val builder = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(net)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
        if (SHOW_WATCH_NOTIFICATION) {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }
        WorkManager.getInstance(c).enqueueUniqueWork("sync_now", ExistingWorkPolicy.REPLACE, builder.build())
    }

    fun watchContent(c: Context, replace: Boolean = false) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(Uri.parse("content://sms"), true)
            .addContentUriTrigger(Uri.parse("content://mms"), true)
            .addContentUriTrigger(Uri.parse("content://mms-sms/"), true)
            .addContentUriTrigger(CallLog.Calls.CONTENT_URI, true)
            .addContentUriTrigger(ContactsContract.Contacts.CONTENT_URI, true)
            .setTriggerContentUpdateDelay(500L, TimeUnit.MILLISECONDS)
            .setTriggerContentMaxDelay(2000L, TimeUnit.MILLISECONDS)
            .build()

        val req = OneTimeWorkRequestBuilder<ContentWatchWorker>()
            .setConstraints(constraints)
            .build()

        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(c).enqueueUniqueWork("content_watch", policy, req)
    }

    /** شبكة أمان: مزامنة دورية تبقى بعد إعادة التشغيل. */
    fun periodic(c: Context) {
        val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(net)
            .build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("sync_periodic", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun cancelAll(c: Context) {
        WorkManager.getInstance(c).cancelAllWork()
    }
}
