package com.sheru.ai.service

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.sheru.ai.ai.LanguageDetector
import com.sheru.ai.util.SheruPrefs
import com.sheru.ai.voice.SheruTtsManager

class SheruNotificationListenerService : NotificationListenerService() {

    companion object {
        @Volatile
        var isConnected = false
        @Volatile
        var lastSender: String = ""
        @Volatile
        var lastMessage: String = ""
        @Volatile
        var lastReplyAction: Notification.Action? = null

        private val recentMessages = java.util.concurrent.ConcurrentHashMap<String, Triple<String, String, Long>>()
        private val recentReplies = java.util.concurrent.ConcurrentHashMap<String, Notification.Action>()

        fun findLastMessageFor(queryName: String): Triple<String, String, Long>? {
            val cleanQuery = queryName.lowercase().replace(Regex("[^a-z0-9\u0900-\u097f ]"), "").trim()
            if (cleanQuery.isBlank()) {
                return recentMessages.values.maxByOrNull { it.third }
            }
            var best: Triple<String, String, Long>? = null
            for ((key, value) in recentMessages) {
                val cleanKey = key.lowercase().replace(Regex("[^a-z0-9\u0900-\u097f ]"), "").trim()
                if (cleanKey.contains(cleanQuery) || cleanQuery.contains(cleanKey)) {
                    if (best == null || value.third > best.third) {
                        best = value
                    }
                }
            }
            if (best != null) {
                lastSender = best.first
                lastMessage = best.second
                recentReplies[best.first.lowercase()]?.let { lastReplyAction = it }
            }
            return best
        }

        fun sendQuickReply(context: Context, replyText: String): Boolean {
            val action = lastReplyAction ?: return false
            val remoteInputs = action.remoteInputs ?: return false
            if (remoteInputs.isEmpty()) return false
            return try {
                val intent = Intent()
                val bundle = Bundle()
                for (ri in remoteInputs) {
                    bundle.putCharSequence(ri.resultKey, replyText)
                }
                RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
                action.actionIntent.send(context, 0, intent)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private var tts: SheruTtsManager? = null
    private var lastSignature = ""
    private var lastSpokenTime = 0L

    private val watchedPackages = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.google.android.dialer",
        "com.android.incallui",
        "com.android.server.telecom"
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        tts = SheruTtsManager(this)
    }

    override fun onListenerDisconnected() {
        isConnected = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!SheruPrefs.isNotificationReaderEnabled(this)) return

        val pkg = sbn.packageName ?: return
        if (!watchedPackages.contains(pkg)) return

        val notif = sbn.notification ?: return
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notif.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isBlank() || text.isBlank()) return

        val sig = "$pkg|$title|$text"
        val now = System.currentTimeMillis()
        if (sig == lastSignature && now - lastSpokenTime < 5000L) return
        lastSignature = sig
        lastSpokenTime = now

        lastSender = title
        lastMessage = text
        val replyAct = notif.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
        lastReplyAction = replyAct
        recentMessages[title.lowercase()] = Triple(title, text, now)
        if (replyAct != null) {
            recentReplies[title.lowercase()] = replyAct
        }

        val sourceLabel = when (pkg) {
            "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
            "com.google.android.dialer", "com.android.incallui", "com.android.server.telecom" -> "Call"
            else -> "SMS"
        }

        val announcement = if (sourceLabel == "Call") {
            "$title का कॉल या नोटिफिकेशन आया है: $text"
        } else {
            "$sourceLabel पर $title का मैसेज आया है: $text। क्या रिप्लाई भेजना है?"
        }

        val lang = LanguageDetector.detect(announcement, true)
        tts?.speak(announcement, lang)
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}
