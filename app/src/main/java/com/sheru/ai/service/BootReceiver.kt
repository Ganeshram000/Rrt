package com.sheru.ai.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.sheru.ai.util.SheruPrefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            if (SheruPrefs.isLockScreenListenEnabled(context)) {
                val svc = Intent(context, SheruListeningService::class.java).apply {
                    action = SheruListeningService.ACTION_START
                }
                ContextCompat.startForegroundService(context, svc)
            }
        }
    }
}
