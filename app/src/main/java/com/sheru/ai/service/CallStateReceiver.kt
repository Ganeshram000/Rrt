package com.sheru.ai.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import com.sheru.ai.util.SheruPrefs

class CallStateReceiver : BroadcastReceiver() {

    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        if (!SheruPrefs.isNotificationReaderEnabled(context)) return

        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        if (state == TelephonyManager.EXTRA_STATE_RINGING) {
            val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
            val displayName = if (number.isNotBlank()) {
                SheruCallManager.resolveContactName(context, number)
            } else {
                "Unknown Caller"
            }
            if (number.isNotBlank()) {
                SheruCallManager.lastIncomingNumber = number
            }
            SheruCallManager.lastIncomingName = displayName

            if (SheruListeningService.isRunning) {
                val speakIntent = Intent(context, SheruListeningService::class.java).apply {
                    action = SheruListeningService.ACTION_SPEAK
                    putExtra(
                        SheruListeningService.EXTRA_MESSAGE,
                        "$displayName का कॉल आ रहा है। उठाऊँ या बिज़ी बोलकर मैसेज भेज दूँ?"
                    )
                }
                context.startService(speakIntent)
            }
        }
    }
}
