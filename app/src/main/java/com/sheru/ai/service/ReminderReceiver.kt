package com.sheru.ai.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.sheru.ai.data.SheruDatabaseHelper
import com.sheru.ai.ui.MainActivity

class ReminderReceiver : BroadcastReceiver() {

    companion object {
        const val EXTRA_REMINDER_ID = "reminder_id"
        const val EXTRA_REMINDER_TITLE = "reminder_title"
        private const val CHANNEL_ID = "sheru_reminders"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
        val title = intent.getStringExtra(EXTRA_REMINDER_TITLE) ?: "Reminder"

        if (id > 0) {
            SheruDatabaseHelper(context).markReminderDone(id)
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "Sheru Reminders", NotificationManager.IMPORTANCE_HIGH)
        nm.createNotificationChannel(ch)

        val openIntent = PendingIntent.getActivity(
            context,
            id.toInt(),
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Sheru AI Reminder")
            .setContentText(title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        nm.notify(2000 + id.toInt(), notif)

        if (SheruListeningService.isRunning) {
            val speakIntent = Intent(context, SheruListeningService::class.java).apply {
                action = SheruListeningService.ACTION_SPEAK
                putExtra(SheruListeningService.EXTRA_MESSAGE, "याद दिलाना था: $title")
            }
            context.startService(speakIntent)
        }
    }
}
