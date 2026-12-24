package com.backup.source

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class WatcherService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val h = Handler(Looper.getMainLooper())
    private val trigger = Runnable { captureAndSyncNow() }
    private val followUpTrigger = Runnable { captureAndSyncNow() }

    private val obs = object : ContentObserver(h) {
        override fun onChange(selfChange: Boolean) {
            onChange(selfChange, null)
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            h.removeCallbacks(trigger)
            h.removeCallbacks(followUpTrigger)
            h.postDelayed(trigger, 700L)
            h.postDelayed(followUpTrigger, 3500L)
        }
    }

    private var netCallbackRegistered = false
    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            h.removeCallbacks(trigger)
            h.post(trigger)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                h.removeCallbacks(trigger)
                h.postDelayed(trigger, 400L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (SHOW_WATCH_NOTIFICATION) {
            ensureWatchChannel(this)
            val n: Notification = NotificationCompat.Builder(this, "watch")
                .setContentTitle("النسخ الاحتياطي يعمل")
                .setContentText("مراقبة الرسائل والمكالمات وجهات الاتصال")
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .build()
            val type = when {
                Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
                else -> 0
            }
            ServiceCompat.startForeground(this, 1, n, type)
        } else {
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(1)
        }

        reg(Uri.parse("content://sms"), SMS)
        reg(Uri.parse("content://mms"), SMS)
        reg(Uri.parse("content://mms-sms/"), SMS)
        reg(CallLog.Calls.CONTENT_URI, CALLS)
        reg(ContactsContract.Contacts.CONTENT_URI, CONTACTS)
        registerNetworkWatcher()
        Scheduler.watchContent(applicationContext)
        captureAndSyncNow()
    }

    private fun captureAndSyncNow() {
        val ctx = applicationContext
        if (FirebaseAuth.getInstance().currentUser == null) return
        scope.launch {
            try {
                Sync.captureLocally(ctx)
                if (Sync.isNetworkAvailable(ctx)) {
                    Sync.run(ctx)
                } else {
                    Scheduler.now(ctx)
                }
            } catch (e: Exception) {
                AuthHelper.setLastError(ctx, e.message ?: "تعذرت المزامنة، ستتم إعادة المحاولة")
                Scheduler.now(ctx)
            }
        }
    }

    private fun registerNetworkWatcher() {
        if (netCallbackRegistered) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, netCallback)
            netCallbackRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterNetworkWatcher() {
        if (!netCallbackRegistered) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.unregisterNetworkCallback(netCallback)
        } catch (_: Exception) {
        } finally {
            netCallbackRegistered = false
        }
    }

    private fun reg(u: Uri, s: String) {
        if (!DeviceReader.hasPerm(this, s)) return
        try {
            contentResolver.registerContentObserver(u, true, obs)
        } catch (_: SecurityException) {
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        captureAndSyncNow()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val ctx = applicationContext
        if (FirebaseAuth.getInstance().currentUser != null) {
            Scheduler.watchContent(ctx)
            Scheduler.now(ctx)
            try {
                val restartIntent = Intent(ctx, WatchdogReceiver::class.java)
                val pi = PendingIntent.getBroadcast(
                    ctx,
                    1001,
                    restartIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                am?.set(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 1000L,
                    pi
                )
            } catch (_: Exception) {
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        h.removeCallbacks(trigger)
        h.removeCallbacks(followUpTrigger)
        unregisterNetworkWatcher()
        try {
            contentResolver.unregisterContentObserver(obs)
        } catch (_: Exception) {
        }
        scope.cancel()
        super.onDestroy()
    }
}
