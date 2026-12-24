package com.backup.source

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.firebase.auth.FirebaseAuth

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val action = i.action ?: return
        val allowed = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        if (!allowed) return
        if (FirebaseAuth.getInstance().currentUser == null) return
        Scheduler.periodic(c)
        Scheduler.watchContent(c)
        Scheduler.now(c)
        tryStartWatcherService(c)
    }
}

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (FirebaseAuth.getInstance().currentUser == null) return
        Scheduler.periodic(c)
        Scheduler.watchContent(c)
        Scheduler.now(c)
        tryStartWatcherService(c)
    }
}
