package com.sheru.ai.commands

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.sheru.ai.ai.LanguageDetector
import com.sheru.ai.ai.LocalAiEngine
import com.sheru.ai.ai.OnlineAiClient
import com.sheru.ai.ai.SheruLang
import com.sheru.ai.data.SheruDatabaseHelper
import com.sheru.ai.service.ReminderReceiver
import com.sheru.ai.service.SheruCallManager
import com.sheru.ai.service.SheruAccessibilityService
import com.sheru.ai.service.SheruNotificationListenerService
import com.sheru.ai.ui.VisionActivity
import com.sheru.ai.util.SheruPrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

class CommandProcessor(
    private val context: Context,
    private val db: SheruDatabaseHelper
) {
    private val localAi = LocalAiEngine(db)
    private var torchOn = false

    private val devConsonants = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n",
        'च' to "ch", 'छ' to "ch", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        'क़' to "k", 'ख़' to "kh", 'ग़' to "g", 'ज़' to "z", 'ड़' to "r", 'ढ़' to "rh", 'फ़' to "f"
    )

    private val devVowels = mapOf(
        'अ' to "a", 'आ' to "a", 'इ' to "i", 'ई' to "i",
        'उ' to "u", 'ऊ' to "u", 'ऋ' to "ri", 'ए' to "e", 'ऐ' to "e",
        'ओ' to "o", 'औ' to "o"
    )

    private val devMatras = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i",
        'ु' to "u", 'ू' to "u", 'ृ' to "ri",
        'े' to "e", 'ै' to "e", 'ो' to "o", 'ौ' to "o",
        'ं' to "n", 'ँ' to "n", 'ः' to "h"
    )

    private val hindiAppAliases = mapOf(
        "व्हाट्सएप" to "whatsapp",
        "वाट्सएप" to "whatsapp",
        "यूट्यूब" to "youtube",
        "इंस्टाग्राम" to "instagram",
        "फेसबुक" to "facebook",
        "क्रोम" to "chrome",
        "गूगल" to "google",
        "कैमरा" to "camera",
        "मैप्स" to "maps",
        "स्पॉटिफाई" to "spotify",
        "पेटीएम" to "paytm",
        "फोनपे" to "phonepe"
    )

    suspend fun handleCommand(rawText: String): Pair<String, SheruLang> {
        val cleaned = stripWakeWord(rawText)
        val lang = LanguageDetector.detect(cleaned, SheruPrefs.isAutoLang(context))
        val q = cleaned.lowercase().trim()

        if (q.isEmpty()) {
            val reply = if (lang == SheruLang.HINDI) {
                "जी मालिक, बताइए क्या करना है?"
            } else {
                "Yes boss, how can I help you?"
            }
            return reply to lang
        }

        // 1. Flashlight / Torch
        if (q.contains("टॉर्च") || q.contains("फ्लैश") || q.contains("torch") ||
            q.contains("flashlight") || q.contains("flash light")
        ) {
            val turnOn = q.contains("चालू") || q.contains("ऑन") || q.contains("on") || q.contains("jalao")
            val turnOff = q.contains("बंद") || q.contains("ऑफ") || q.contains("off")
            val target = when {
                turnOn -> true
                turnOff -> false
                else -> !torchOn
            }
            return setTorch(target, lang) to lang
        }

        // 2. Time
        if (q.contains("समय") || q.contains("टाइम") || q.contains("time") || q.contains("samay")) {
            val locale = if (lang == SheruLang.HINDI) Locale("hi", "IN") else Locale.ENGLISH
            val timeStr = SimpleDateFormat("hh:mm a", locale).format(Date())
            val reply = if (lang == SheruLang.HINDI) "अभी $timeStr हो रहे हैं।" else "The current time is $timeStr."
            return reply to lang
        }

        // 3. Date / Day
        if (q.contains("दिन") || q.contains("तारीख") || q.contains("date") || q.contains("day") || q.contains("din")) {
            val locale = if (lang == SheruLang.HINDI) Locale("hi", "IN") else Locale.ENGLISH
            val dateStr = SimpleDateFormat("EEEE, dd MMMM yyyy", locale).format(Date())
            val reply = if (lang == SheruLang.HINDI) "आज $dateStr है।" else "Today is $dateStr."
            return reply to lang
        }

        // 3b. Read incoming/recent WhatsApp or SMS message ("chota bhai ne kya message bheja hai")
        if (q.contains("क्या मैसेज") || q.contains("kya message") || q.contains("kya msg") ||
            q.contains("मैसेज आया") || q.contains("message aaya") || q.contains("मैसेज पढ़ा") ||
            q.contains("read message") || q.contains("bheja hai") || q.contains("भेजा है")
        ) {
            if (!SheruNotificationListenerService.isConnected) {
                val r = if (lang == SheruLang.HINDI) {
                    "मैसेज पढ़ने के लिए कृपया Settings में Notification & Call Reader ऑन करें।"
                } else {
                    "Please enable Notification & Call Reader in Settings so I can read incoming messages."
                }
                return r to lang
            }
            val senderQuery = cleaned
                .replace(Regex("(व्हाट्सएप|वाट्सएप|whatsapp|पर|पे|par|pe|ने|ne|क्या|kya|मैसेज|message|msg|भेजा है|bheja hai|आया है|aaya hai|वो बताओ|बताओ|batao|और|or|reply do|रिप्लाई दो)", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("\s+"), " ")
                .trim()
            val found = SheruNotificationListenerService.findLastMessageFor(senderQuery)
            val r = if (found != null) {
                if (lang == SheruLang.HINDI) {
                    "${found.first} ने मैसेज भेजा है: \"${found.second}\"। क्या रिप्लाई भेजना है?"
                } else {
                    "${found.first} sent: \"${found.second}\". Would you like to reply?"
                }
            } else {
                if (lang == SheruLang.HINDI) {
                    "अभी कोई नया मैसेज नहीं मिला। नया मैसेज आने पर मैं तुरंत पढ़कर बताऊँगी।"
                } else {
                    "No recent incoming message found yet."
                }
            }
            return r to lang
        }

        // 4. WhatsApp message + prefilled text ("व्हाट्सएप ओपन करो छोटा भाई को हाय मैसेज भेजो")
        if (q.contains("whatsapp") || q.contains("व्हाट्सएप") || q.contains("वाट्सएप") ||
            q.contains("मैसेज") || q.contains("message")
        ) {
            val (targetName, msgText) = extractRecipientAndMessage(cleaned)
            if (targetName.isNotBlank()) {
                val contact = findBestContact(targetName)
                if (contact != null) {
                    val digits = contact.second.replace(Regex("[^0-9+]"), "")
                    val waNumber = if (digits.length == 10) "91$digits" else digits.removePrefix("+")
                    val url = if (msgText.isNotBlank()) {
                        "https://wa.me/$waNumber?text=${Uri.encode(msgText)}"
                    } else {
                        "https://wa.me/$waNumber"
                    }
                    val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val autoSend = msgText.isNotBlank() &&
                        SheruPrefs.isWhatsAppAutoSendEnabled(context) &&
                        SheruAccessibilityService.isReady()
                    if (autoSend) {
                        SheruAccessibilityService.armWhatsAppAutoSend(12000L)
                    }
                    try {
                        context.startActivity(waIntent)
                        val reply = if (lang == SheruLang.HINDI) {
                            if (msgText.isNotBlank()) {
                                "${contact.first} को \"$msgText\" मैसेज के साथ व्हाट्सएप खोल रही हूँ।"
                            } else {
                                "${contact.first} की व्हाट्सएप चैट खोल रही हूँ।"
                            }
                        } else {
                            "Opening WhatsApp chat with ${contact.first}."
                        }
                        return reply to lang
                    } catch (_: Exception) {
                    }
                } else {
                    val reply = if (lang == SheruLang.HINDI) {
                        "$targetName नाम का कोई कॉन्टैक्ट नहीं मिला।"
                    } else {
                        "Could not find a contact named $targetName."
                    }
                    return reply to lang
                }
            }
            if (q.contains("whatsapp") || q.contains("व्हाट्सएप") || q.contains("वाट्सएप")) {
                return openAppByName("whatsapp", lang) to lang
            }
        }

        // 5. Call contact ("राजेंद्र को कॉल लगाओ" / "call choota bhaii")
        if (q.contains("कॉल") || q.contains("फोन") || q.contains("call") || q.contains("phone")) {
            val name = extractTargetName(
                cleaned,
                listOf(
                    "को कॉल लगाओ", "को कॉल करो", "को फोन लगाओ", "को फोन करो",
                    "ko call lagao", "ko call karo", "कॉल लगाओ", "कॉल करो",
                    "फोन लगाओ", "फोन करो", "लगाओ", "करो", "call", "phone"
                )
            )
            if (name.isNotBlank()) {
                return callContact(name, lang) to lang
            }
        }

        // 6. Open Apps
        if (q.contains("खोलो") || q.contains("खोलें") || q.contains("ओपन") ||
            q.contains("kholo") || q.contains("open")
        ) {
            val appName = extractTargetName(
                cleaned,
                listOf("ओपन करके", "ओपन करो", "ओपन", "खोलो", "खोलें", "kholo", "open")
            )
            if (appName.isNotBlank()) {
                val mapped = mapHindiAppAlias(appName)
                return openAppByName(mapped, lang) to lang
            }
        }

        // 6b. Direct app name
        hindiAppAliases.forEach { (hi, en) ->
            if (q == hi || q == en) {
                return openAppByName(en, lang) to lang
            }
        }

        // 7. Alarm & Timer
        if (q.contains("अलार्म") || q.contains("alarm")) {
            return setAlarmFromText(q, lang) to lang
        }
        if (q.contains("टाइमर") || q.contains("timer")) {
            return setTimerFromText(q, lang) to lang
        }

        // 8. Wi-Fi / Bluetooth / Settings
        if (q.contains("wifi") || q.contains("wi-fi") || q.contains("वाईफाई") || q.contains("वाई-फाई")) {
            val enable = q.contains("on") || q.contains("चालू") || q.contains("ऑन")
            val disable = q.contains("off") || q.contains("बंद") || q.contains("ऑफ")
            return handleWifi(enable, disable, lang) to lang
        }

        if (q.contains("bluetooth") || q.contains("ब्लूटूथ")) {
            val enable = q.contains("on") || q.contains("चालू") || q.contains("ऑन")
            val disable = q.contains("off") || q.contains("बंद") || q.contains("ऑफ")
            return handleBluetooth(enable, disable, lang) to lang
        }

        if (q.contains("सेटिंग") || q.contains("settings")) {
            val i = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            val reply = if (lang == SheruLang.HINDI) "फोन की सेटिंग्स खोल रही हूँ।" else "Opening phone settings."
            return reply to lang
        }

        // 8.0 Call Pick / Reject + Speakerphone Reply / Busy Auto-SMS
        if (q.contains("कॉल उठा") || q.contains("call utha") || q.contains("pick call") || q.contains("answer call")) {
            val ok = SheruCallManager.answerCall(context)
            if (!ok) {
                val r = if (lang == SheruLang.HINDI) "कॉल उठाने की परमिशन नहीं है।" else "Call answer permission missing."
                return r to lang
            }
            SheruCallManager.setSpeakerphone(context, true)
            val customMsg = if (q.contains("बोलो") || q.contains("bolo") || q.contains("say")) {
                cleaned.replace(Regex(".*?(?:बोलो कि|बोलो|bolo ki|bolo|say)\\s*", RegexOption.IGNORE_CASE), "").trim()
            } else ""
            val r = if (customMsg.isNotBlank()) {
                "कॉल स्पीकर पर उठा लिया है। $customMsg"
            } else {
                if (lang == SheruLang.HINDI) "कॉल उठा लिया है।" else "Call answered on speaker."
            }
            return r to lang
        }

        if (q.contains("कॉल काट") || q.contains("बिज़ी बोल") || q.contains("reject call") || q.contains("busy bol")) {
            SheruCallManager.rejectCall(context)
            val num = SheruCallManager.lastIncomingNumber
            val customMsg = cleaned.replace(
                Regex(".*?(?:बोलकर|बोल दो|बोलो कि|बोलो|bolo|msg|message)\\s*", RegexOption.IGNORE_CASE),
                ""
            ).trim().ifEmpty { "Main abhi busy hoon, 10 minute baad call karta hoon." }
            val smsSent = if (num.isNotBlank()) SheruCallManager.sendDirectSms(context, num, customMsg) else false
            val r = if (smsSent) {
                if (lang == SheruLang.HINDI) "कॉल काटकर SMS भेज दिया: $customMsg" else "Call rejected and SMS sent: $customMsg"
            } else {
                if (lang == SheruLang.HINDI) "कॉल काट दिया है।" else "Call rejected."
            }
            return r to lang
        }

        // 8.1 Direct SMS ("छोटा भाई को SMS भेजो मैं आ रहा हूँ")
        if (q.contains("sms") || q.contains("एसएमएस")) {
            val (targetName, msgText) = extractRecipientAndMessage(
                cleaned.replace(Regex("(एसएमएस|sms)", RegexOption.IGNORE_CASE), "मैसेज")
            )
            if (targetName.isNotBlank() && msgText.isNotBlank()) {
                val contact = findBestContact(targetName)
                if (contact != null) {
                    val sent = SheruCallManager.sendDirectSms(context, contact.second, msgText)
                    if (sent) {
                        val r = if (lang == SheruLang.HINDI) "${contact.first} को SMS भेज दिया: $msgText" else "Sent SMS to ${contact.first}."
                        return r to lang
                    } else {
                        val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(contact.second)}")).apply {
                            putExtra("sms_body", msgText)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(smsIntent)
                        val r = if (lang == SheruLang.HINDI) "${contact.first} का SMS ऐप खोल रही हूँ।" else "Opening SMS for ${contact.first}."
                        return r to lang
                    }
                }
            }
        }

        // 8.2 Instagram Reels & Hands-Free Swipe / Like
        if (q.contains("इंस्टाग्राम रील") || q.contains("instagram reel") || q.contains("रील्स चलाओ")) {
            val opened = openAppByName("instagram", lang)
            SheruAccessibilityService.instance?.let { svc ->
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    svc.clickByText("reels")
                }, 1500L)
            }
            return opened to lang
        }
        if (q.contains("ऑटो रील बंद") || q.contains("रील ऑटो बंद") || q.contains("stop auto swipe")) {
            SheruAccessibilityService.instance?.stopAutoReelSwipe()
            val r = if (lang == SheruLang.HINDI) "ऑटो रील स्क्रॉल बंद कर दिया।" else "Stopped auto reel swipe."
            return r to lang
        }
        if (q.contains("ऑटो रील") || q.contains("auto swipe") || (q.contains("सेकंड") && q.contains("रील"))) {
            val sec = Regex("(\\d+)").find(q)?.groupValues?.get(1)?.toLongOrNull() ?: 15L
            val svc = SheruAccessibilityService.instance
            if (svc != null) {
                svc.startAutoReelSwipe(sec)
                val r = if (lang == SheruLang.HINDI) "हर $sec सेकंड में अगली रील चलेगी।" else "Auto-swiping reels every $sec seconds."
                return r to lang
            }
            return accessibilityResultReply(false, "", "", lang) to lang
        }
        if (q.contains("अगली रील") || q.contains("next reel")) {
            val ok = SheruAccessibilityService.instance?.swipeVertical(true) ?: false
            return accessibilityResultReply(ok, "अगली रील चला दी।", "Next reel.", lang) to lang
        }
        if (q.contains("पिछली रील") || q.contains("previous reel")) {
            val ok = SheruAccessibilityService.instance?.swipeVertical(false) ?: false
            return accessibilityResultReply(ok, "पिछली रील चला दी।", "Previous reel.", lang) to lang
        }
        if (q.contains("रील लाइक") || q.contains("like reel")) {
            val ok = SheruAccessibilityService.instance?.doubleTapCenter() ?: false
            return accessibilityResultReply(ok, "रील लाइक कर दी।", "Liked the reel.", lang) to lang
        }

        // 8.3 Screen Lock, Brightness, Volume, Find My Phone
        if (q.contains("फोन लॉक") || q.contains("स्क्रीन लॉक") || q.contains("lock screen") || q.contains("lock phone")) {
            val ok = SheruAccessibilityService.instance?.lockScreenAction() ?: false
            return accessibilityResultReply(ok, "फोन लॉक कर रही हूँ।", "Locking screen.", lang) to lang
        }
        if (q.contains("ब्राइटनेस") || q.contains("brightness")) {
            return handleBrightness(q, lang) to lang
        }
        if (q.contains("वॉल्यूम") || q.contains("आवाज़") || q.contains("volume") || q.contains("mute")) {
            return handleVolume(q, lang) to lang
        }
        if (q.contains("कहां हो") || q.contains("कहाँ हो") || q.contains("find my phone") || q.contains("where are you")) {
            setTorch(true, lang)
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
            val r = if (lang == SheruLang.HINDI) "मैं यहाँ हूँ मालिक! आपकी मदद के लिए तैयार।" else "I am right here!"
            return r to lang
        }

        // 8.4 Offline SQLite Expense Tracker
        if (q.contains("खर्चा बताओ") || q.contains("कुल खर्चा") || q.contains("total expense") || q.contains("expenses")) {
            val cal = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.DAY_OF_MONTH, 1)
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
            }
            val total = db.getExpenseTotalSince(cal.timeInMillis).toInt()
            val r = if (lang == SheruLang.HINDI) "इस महीने का कुल खर्चा ₹$total है।" else "Your total expense this month is ₹$total."
            return r to lang
        }
        if (q.contains("खर्च") || q.contains("रुपये") || q.contains("rupees") || q.contains("expense")) {
            val amt = Regex("(\\d+(?:\\.\\d+)?)").find(q)?.groupValues?.get(1)?.toDoubleOrNull()
            if (amt != null && amt > 0) {
                val note = cleaned
                    .replace(Regex("\\d+(?:\\.\\d+)?\\s*(?:रुपये|रुपए|rupees|rs|₹)?", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("(आज|में|का|खर्च हुए|खर्च|add expense|expense)", RegexOption.IGNORE_CASE), "")
                    .trim()
                    .ifEmpty { "General" }
                db.addExpense(amt, note)
                val r = if (lang == SheruLang.HINDI) "₹${amt.toInt()} ($note) खर्चा सेव कर लिया है।" else "Saved ₹${amt.toInt()} expense for $note."
                return r to lang
            }
        }

        // 8a. Quick Notification Reply ("रिप्लाई करो ठीक है" / "reply i am coming")
        if ((q.startsWith("रिप्लाई") || q.startsWith("reply")) &&
            SheruNotificationListenerService.lastReplyAction != null
        ) {
            val replyText = cleaned
                .replace(Regex("^(रिप्लाई करो|रिप्लाई|reply)\\s*", RegexOption.IGNORE_CASE), "")
                .trim()
            if (replyText.isNotBlank()) {
                val sent = SheruNotificationListenerService.sendQuickReply(context, replyText)
                if (sent) {
                    val who = SheruNotificationListenerService.lastSender
                    val r = if (lang == SheruLang.HINDI) "$who को रिप्लाई भेज दिया: $replyText" else "Sent reply to $who: $replyText"
                    return r to lang
                }
            }
        }

        // 8b. Camera / Screenshot Vision
        if (q.contains("फोटो समझो") || q.contains("स्क्रीनशॉट") || q.contains("बिल पढ़ो") ||
            q.contains("कैमरा से देखो") || q.contains("vision") || q.contains("read this bill") ||
            q.contains("explain screenshot")
        ) {
            val vi = Intent(context, VisionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(vi)
            val r = if (lang == SheruLang.HINDI) {
                "Sheru Vision खोल रही हूँ, आप कैमरा फोटो या स्क्रीनशॉट चुनकर पूछ सकते हैं।"
            } else {
                "Opening Sheru Vision. Take a photo or pick a screenshot."
            }
            return r to lang
        }

        // 8c. Smart Routines (Good Morning / Good Night / Driving Mode)
        if (q.contains("गुड मॉर्निंग") || q.contains("सुप्रभात") || q.contains("good morning")) {
            return runGoodMorningRoutine(lang) to lang
        }
        if (q.contains("गुड नाइट") || q.contains("शुभ रात्रि") || q.contains("good night")) {
            val pending = db.getPendingReminders()
            val r = if (lang == SheruLang.HINDI) {
                if (pending.isEmpty()) "शुभ रात्रि! कोई पेंडिंग रिमाइंडर नहीं है। आराम कीजिए।"
                else "शुभ रात्रि! आपके ${pending.size} रिमाइंडर सेव हैं: ${pending.joinToString(", ") { it.title }}।"
            } else {
                "Good night! You have ${pending.size} pending reminders."
            }
            return r to lang
        }
        if (q.contains("ड्राइविंग मोड") || q.contains("driving mode")) {
            val enable = !q.contains("बंद") && !q.contains("ऑफ") && !q.contains("off")
            SheruPrefs.setNotificationReaderEnabled(context, enable)
            val r = if (lang == SheruLang.HINDI) {
                if (enable) "ड्राइविंग मोड ऑन कर दिया है। अब कॉल और WhatsApp मैसेज बोलकर बताऊँगी।"
                else "ड्राइविंग मोड ऑफ कर दिया है।"
            } else {
                if (enable) "Driving mode enabled. I will read incoming messages and calls aloud." else "Driving mode disabled."
            }
            return r to lang
        }

        // 8d. Voice Reminders ("10 मिनट में चाय का याद दिलाना" / "remind me in 5 minutes to ...")
        if (q.contains("याद दिला") || q.contains("yad dila") || q.contains("yaad dila") ||
            q.contains("yad dilna") || q.contains("yaad dilna") || q.contains("रिमाइंडर") || q.contains("remind")
        ) {
            if (q.contains("दिखाओ") || q.contains("बताओ") || q.contains("list") || q.contains("show")) {
                val pending = db.getPendingReminders()
                val r = if (pending.isEmpty()) {
                    if (lang == SheruLang.HINDI) "अभी कोई पेंडिंग रिमाइंडर नहीं है।" else "You have no pending reminders."
                } else {
                    val listText = pending.joinToString("; ") { it.title }
                    if (lang == SheruLang.HINDI) "आपके रिमाइंडर: $listText" else "Your reminders: $listText"
                }
                return r to lang
            }
            return scheduleVoiceReminder(cleaned, lang) to lang
        }

        // 8e. YouTube Play & Media Controls
        if ((q.contains("यूट्यूब") || q.contains("youtube")) &&
            (q.contains("चलाओ") || q.contains("बजाओ") || q.contains("play") || q.contains("search"))
        ) {
            val queryText = cleaned
                .replace(Regex("(यूट्यूब पर|यूट्यूब|youtube par|on youtube|youtube|चलाओ|बजाओ|play|search)", RegexOption.IGNORE_CASE), "")
                .trim()
            if (queryText.isNotBlank()) {
                val ytIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(queryText)}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(ytIntent)
                val r = if (lang == SheruLang.HINDI) "यूट्यूब पर \"$queryText\" खोज रही हूँ।" else "Searching YouTube for $queryText."
                return r to lang
            }
        }
        if (q == "गाना रोको" || q == "वीडियो रोको" || q == "pause" || q == "play" || q == "रोको") {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            val r = if (lang == SheruLang.HINDI) "मीडिया प्ले/पॉज़ कर दिया है।" else "Toggled media play/pause."
            return r to lang
        }
        if (q == "अगला गाना" || q == "next song" || q == "next") {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            val r = if (lang == SheruLang.HINDI) "अगला गाना चला रही हूँ।" else "Skipping to next track."
            return r to lang
        }

        // 8f. Hands-Free Accessibility Screen Control
        if (q.contains("नीचे स्क्रॉल") || q.contains("scroll down")) {
            val svc = SheruAccessibilityService.instance
            val ok = svc?.scrollScreen(true) ?: false
            return accessibilityResultReply(ok, "नीचे स्क्रॉल कर दिया।", "Scrolled down.", lang) to lang
        }
        if (q.contains("ऊपर स्क्रॉल") || q.contains("scroll up")) {
            val svc = SheruAccessibilityService.instance
            val ok = svc?.scrollScreen(false) ?: false
            return accessibilityResultReply(ok, "ऊपर स्क्रॉल कर दिया।", "Scrolled up.", lang) to lang
        }
        if (q == "वापस जाओ" || q == "बैक करो" || q == "go back" || q == "back") {
            val ok = SheruAccessibilityService.instance?.goBackAction() ?: false
            return accessibilityResultReply(ok, "पीछे जा रही हूँ।", "Going back.", lang) to lang
        }
        if (q == "होम स्क्रीन" || q == "go home" || q == "home screen") {
            val ok = SheruAccessibilityService.instance?.goHomeAction() ?: false
            return accessibilityResultReply(ok, "होम स्क्रीन पर जा रही हूँ।", "Going home.", lang) to lang
        }
        if (q.startsWith("क्लिक करो ") || q.startsWith("click ") || q.startsWith("tap ")) {
            val target = cleaned.replace(Regex("^(क्लिक करो|click|tap)\\s+", RegexOption.IGNORE_CASE), "").trim()
            val ok = SheruAccessibilityService.instance?.clickByText(target) ?: false
            return accessibilityResultReply(ok, "\"$target\" पर क्लिक किया।", "Tapped $target.", lang) to lang
        }

        // 9. Local Offline AI
        localAi.answerOffline(cleaned, lang)?.let {
            return it to lang
        }

        // 10. Optional Online AI
        val apiKey = SheruPrefs.getApiKey(context)
        if (apiKey.isNotBlank()) {
            OnlineAiClient.askOnline(apiKey, cleaned, lang)?.let {
                return it to lang
            }
        }

        val fallback = if (lang == SheruLang.HINDI) {
            "माफ़ कीजिए, यह ऑफलाइन कमांड मुझे समझ नहीं आई। आप कॉल, ऐप, टॉर्च, अलार्म या समय पूछ सकते हैं।"
        } else {
            "Sorry, I didn't catch that offline command. You can ask me to call, open apps, toggle torch, set alarms, or tell the time."
        }
        return fallback to lang
    }

    private fun mapHindiAppAlias(raw: String): String {
        val lower = raw.lowercase().trim()
        for ((hi, en) in hindiAppAliases) {
            if (lower.contains(hi)) return en
        }
        return raw
    }

    private fun extractRecipientAndMessage(raw: String): Pair<String, String> {
        val cleanedPrefix = raw
            .replace(Regex("(व्हाट्सएप|वाट्सएप|whatsapp)\\s*(पे|पर|pe|par|में|me|mein|ओपन करके|ओपन करो|ओपन|खोलो|open)?", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(और|दोबारा|mujhe|muje)\\b", RegexOption.IGNORE_CASE), " ")
            .trim()

        // Example: "छोटा भाई को हाय मैसेज भेजो" or "dabaa rajendra ko message kro hii"
        val match = Regex("^(.+?)\\s+(?:को|के|पर|ko|to)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .find(cleanedPrefix)

        if (match != null) {
            val recipient = match.groupValues[1]
                .replace(Regex("(डब्बा|दोबारा)"), "")
                .trim()
            val msg = match.groupValues[2]
                .replace(Regex("^(?:मैसेज भेजो|मैसेज करो|मैसेज|message\\s*karo|message\\s*kro|message\\s*bhejo|message|msg\\s*karo|msg\\s*kro|msg|send\\s*karo|send\\s*kro|send)\\s*", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s*(?:मैसेज भेजो|मैसेज करो|मैसेज|message|msg|send)$", RegexOption.IGNORE_CASE), "")
                .trim()
            return recipient to msg
        }
        return "" to ""
    }

    private fun stripWakeWord(input: String): String {
        return input
            .replace(Regex("(?i)\\b(hello|hi|hey)\\s+(sheru|sher|jarvis)\\b[,\\s]*"), "")
            .replace(Regex("(?i)\\b(sheru|jarvis)\\b[,\\s]*"), "")
            .replace(Regex("(हेलो|हे)\\s*(शेरू|शेर|जार्विस)[,\\s]*"), "")
            .replace(Regex("(शेरू|जार्विस)[,\\s]*"), "")
            .trim()
    }

    private fun extractTargetName(text: String, keywords: List<String>): String {
        var result = text
        for (kw in keywords) {
            result = result.replace(Regex("(?i)\\b${Regex.escape(kw)}\\b"), "")
                .replace(kw, "")
        }
        return result.trim()
    }

    private fun devanagariToLatin(input: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                devVowels.containsKey(ch) -> sb.append(devVowels[ch])
                devConsonants.containsKey(ch) -> {
                    sb.append(devConsonants[ch])
                    val next = if (i + 1 < input.length) input[i + 1] else '\u0000'
                    if (next == '्') {
                        i++
                    } else if (!devMatras.containsKey(next) && next != ' ' && next != '\u0000') {
                        sb.append('a')
                    }
                }
                devMatras.containsKey(ch) -> sb.append(devMatras[ch])
                ch == '़' -> {}
                else -> sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    private fun normalizeForFuzzy(input: String): String {
        val latinized = devanagariToLatin(input)
        val stripped = latinized.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (stripped.isEmpty()) return ""
        val sb = StringBuilder()
        var prev = '\u0000'
        for (ch in stripped) {
            if (ch != prev || ch == ' ') {
                sb.append(ch)
                prev = ch
            }
        }
        return sb.toString()
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = min(min(curr[j] + 1, prev[j + 1] + 1), prev[j] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }

    private fun similarityScore(queryNorm: String, contactNorm: String): Double {
        if (queryNorm.isEmpty() || contactNorm.isEmpty()) return 0.0
        if (contactNorm == queryNorm) return 1.0
        if (contactNorm.contains(queryNorm) || queryNorm.contains(contactNorm)) return 0.92
        val maxLen = maxOf(queryNorm.length, contactNorm.length)
        val fullDist = levenshtein(queryNorm, contactNorm)
        val fullScore = 1.0 - (fullDist.toDouble() / maxLen)

        val qTokens = queryNorm.split(" ")
        val cTokens = contactNorm.split(" ")
        var tokenScoreSum = 0.0
        for (qt in qTokens) {
            val bestToken = cTokens.maxOfOrNull { ct ->
                val m = maxOf(qt.length, ct.length).coerceAtLeast(1)
                1.0 - (levenshtein(qt, ct).toDouble() / m)
            } ?: 0.0
            tokenScoreSum += bestToken
        }
        val avgTokenScore = tokenScoreSum / qTokens.size.coerceAtLeast(1)
        return maxOf(fullScore, avgTokenScore)
    }

    private fun setTorch(enable: Boolean, lang: SheruLang): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull() ?: return if (lang == SheruLang.HINDI) {
                "टॉर्च उपलब्ध नहीं है।"
            } else {
                "Flashlight is not available."
            }
            cm.setTorchMode(cameraId, enable)
            torchOn = enable
            if (lang == SheruLang.HINDI) {
                if (enable) "टॉर्च चालू कर दी है।" else "टॉर्च बंद कर दी है।"
            } else {
                if (enable) "Flashlight turned on." else "Flashlight turned off."
            }
        } catch (_: Exception) {
            if (lang == SheruLang.HINDI) "टॉर्च चालू करने में समस्या आई।" else "Could not toggle flashlight."
        }
    }

    @SuppressLint("Range")
    private fun findBestContact(nameQuery: String): Pair<String, String>? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        val queryNorm = normalizeForFuzzy(nameQuery)
        if (queryNorm.length < 2) return null

        var bestScore = 0.0
        var matchedPhone: String? = null
        var matchedName: String? = null

        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null,
            null,
            null
        )

        cursor?.use {
            val nameIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (it.moveToNext()) {
                val cName = it.getString(nameIdx) ?: continue
                val cPhone = it.getString(numIdx) ?: continue
                val cNorm = normalizeForFuzzy(cName)
                val score = similarityScore(queryNorm, cNorm)
                if (score > bestScore) {
                    bestScore = score
                    matchedName = cName
                    matchedPhone = cPhone
                }
            }
        }

        if (matchedPhone == null || bestScore < 0.62) return null
        return (matchedName ?: nameQuery) to matchedPhone!!
    }

    private fun callContact(nameQuery: String, lang: SheruLang): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return if (lang == SheruLang.HINDI) {
                "कॉल लगाने के लिए Contacts अनुमति दें।"
            } else {
                "Please grant Contacts permission to make calls."
            }
        }

        val contact = findBestContact(nameQuery) ?: return if (lang == SheruLang.HINDI) {
            "$nameQuery नाम का कोई कॉन्टैक्ट नहीं मिला।"
        } else {
            "Could not find a contact named $nameQuery."
        }

        val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${contact.second}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)

        return if (lang == SheruLang.HINDI) {
            "${contact.first} को कॉल लगा रही हूँ।"
        } else {
            "Calling ${contact.first}."
        }
    }

    private fun openAppByName(appQuery: String, lang: SheruLang): String {
        val pm = context.packageManager
        val mappedQuery = mapHindiAppAlias(appQuery)
        val target = normalizeForFuzzy(mappedQuery)
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)

        var bestApp: android.content.pm.ApplicationInfo? = null
        var bestScore = 0.0
        for (app in apps) {
            val label = pm.getApplicationLabel(app).toString()
            val score = similarityScore(target, normalizeForFuzzy(label))
            val pkgHit = app.packageName.lowercase().contains(target)
            if (score > bestScore || pkgHit) {
                val launch = pm.getLaunchIntentForPackage(app.packageName)
                if (launch != null) {
                    val candidateScore = if (pkgHit) maxOf(score, 0.85) else score
                    if (candidateScore > bestScore) {
                        bestScore = candidateScore
                        bestApp = app
                    }
                }
            }
        }

        if (bestApp != null && bestScore >= 0.60) {
            val launch = pm.getLaunchIntentForPackage(bestApp.packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                val label = pm.getApplicationLabel(bestApp).toString()
                return if (lang == SheruLang.HINDI) "$label खोल रही हूँ।" else "Opening $label."
            }
        }

        return if (lang == SheruLang.HINDI) {
            "$appQuery ऐप फोन में नहीं मिला।"
        } else {
            "Could not find $appQuery installed on this device."
        }
    }

    private fun setAlarmFromText(q: String, lang: SheruLang): String {
        val nums = Regex("\\d+").findAll(q).map { it.value.toInt() }.toList()
        val hour = (nums.getOrNull(0) ?: 7).coerceIn(0, 23)
        val minute = (nums.getOrNull(1) ?: 0).coerceIn(0, 59)

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return if (lang == SheruLang.HINDI) {
            "$hour बजकर $minute मिनट का अलार्म सेट कर दिया है।"
        } else {
            "Alarm set for $hour:${minute.toString().padStart(2, '0')}."
        }
    }

    private fun setTimerFromText(q: String, lang: SheruLang): String {
        val mins = Regex("\\d+").find(q)?.value?.toIntOrNull() ?: 5
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, mins * 60)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return if (lang == SheruLang.HINDI) {
            "$mins मिनट का टाइमर शुरू कर दिया है।"
        } else {
            "Timer started for $mins minutes."
        }
    }

    @Suppress("DEPRECATION")
    private fun handleWifi(enable: Boolean, disable: Boolean, lang: SheruLang): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && (enable || disable)) {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wm.isWifiEnabled = enable
            return if (lang == SheruLang.HINDI) {
                if (enable) "वाई-फाई चालू कर दिया है।" else "वाई-फाई बंद कर दिया है।"
            } else {
                if (enable) "Wi-Fi turned on." else "Wi-Fi turned off."
            }
        }
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return if (lang == SheruLang.HINDI) "वाई-फाई सेटिंग्स खोल रही हूँ।" else "Opening Wi-Fi settings."
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun handleBluetooth(enable: Boolean, disable: Boolean, lang: SheruLang): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && (enable || disable)) {
            val canToggle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED
            } else true

            if (canToggle) {
                val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                val adapter = bm.adapter
                if (adapter != null) {
                    if (enable) adapter.enable() else adapter.disable()
                    return if (lang == SheruLang.HINDI) {
                        if (enable) "ब्लूटूथ चालू कर दिया है।" else "ब्लूटूथ बंद कर दिया है।"
                    } else {
                        if (enable) "Bluetooth turned on." else "Bluetooth turned off."
                    }
                }
            }
        }
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return if (lang == SheruLang.HINDI) "ब्लूटूथ सेटिंग्स खोल रही हूँ।" else "Opening Bluetooth settings."
    }

    private fun accessibilityResultReply(ok: Boolean, hiOk: String, enOk: String, lang: SheruLang): String {
        if (ok) return if (lang == SheruLang.HINDI) hiOk else enOk
        return if (lang == SheruLang.HINDI) {
            "कृपया Settings में Sheru Accessibility Service ऑन करें।"
        } else {
            "Please enable Sheru Accessibility Service in Settings first."
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private suspend fun runGoodMorningRoutine(lang: SheruLang): String {
        val locale = if (lang == SheruLang.HINDI) Locale("hi", "IN") else Locale.ENGLISH
        val timeStr = SimpleDateFormat("hh:mm a", locale).format(Date())
        val dateStr = SimpleDateFormat("EEEE, dd MMM", locale).format(Date())
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val bat = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val weather = OnlineAiClient.fetchQuickWeather()
        val pending = db.getPendingReminders()

        return if (lang == SheruLang.HINDI) {
            val wPart = if (weather != null) " मौसम $weather है।" else ""
            val rPart = if (pending.isEmpty()) " कोई पेंडिंग रिमाइंडर नहीं है।"
            else " आपके ${pending.size} रिमाइंडर हैं: ${pending.take(3).joinToString(", ") { it.title }}।"
            "सुप्रभात! आज $dateStr है और समय $timeStr हो रहा है। फोन की बैटरी $bat% है।$wPart$rPart"
        } else {
            val wPart = if (weather != null) " Weather is $weather." else ""
            val rPart = " You have ${pending.size} pending reminders."
            "Good morning! Today is $dateStr, time is $timeStr. Battery is $bat%.$wPart$rPart"
        }
    }

    @SuppressLint("ScheduleExactAlarm")
    private fun scheduleVoiceReminder(cleaned: String, lang: SheruLang): String {
        val minsMatch = Regex("(\\d+)\\s*(?:मिनट|minutes|minute|mint|min)", RegexOption.IGNORE_CASE).find(cleaned)
        val mins = minsMatch?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 1440) ?: 5
        val title = cleaned
            .replace(Regex("\\d+\\s*(?:मिनट|minutes|minute|mint|min)\\s*(?:में|बाद|in|baad)?", RegexOption.IGNORE_CASE), "")
            .replace(Regex("(का|की|के|to|मुझे|muje|mujhe|yaad dilana|yad dilana|yaad dilna|yad dilna|yaad dilao|yad dilao|याद दिलाना|याद दिलाओ|रिमाइंडर लगाओ|रिमाइंडर|remind me)", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifEmpty { if (lang == SheruLang.HINDI) "जरूरी काम" else "Reminder" }

        val triggerAt = System.currentTimeMillis() + mins * 60_000L
        val id = db.addReminder(title, triggerAt)

        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(ReminderReceiver.EXTRA_REMINDER_ID, id)
            putExtra(ReminderReceiver.EXTRA_REMINDER_TITLE, title)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            id.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (_: Exception) {
            am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }

        return if (lang == SheruLang.HINDI) {
            "$mins मिनट बाद \"$title\" का रिमाइंडर सेट कर दिया है।"
        } else {
            "Reminder set for \"$title\" in $mins minutes."
        }
    }

    private fun handleBrightness(q: String, lang: SheruLang): String {
        if (!Settings.System.canWrite(context)) {
            val i = Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            return if (lang == SheruLang.HINDI) "ब्राइटनेस बदलने के लिए कृपया Modify System Settings की अनुमति दें।" else "Please allow Modify System Settings for brightness."
        }
        val pct = Regex("(\\d+)").find(q)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(5, 100)
        val value = when {
            pct != null -> (pct * 255) / 100
            q.contains("फुल") || q.contains("full") || q.contains("ज्यादा") || q.contains("बढ़ा") -> 255
            q.contains("कम") || q.contains("low") || q.contains("dim") -> 45
            else -> 150
        }
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
        return if (lang == SheruLang.HINDI) "ब्राइटनेस सेट कर दी है।" else "Brightness updated."
    }

    private fun handleVolume(q: String, lang: SheruLang): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val pct = Regex("(\\d+)").find(q)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 100)
        val target = when {
            q.contains("म्यूट") || q.contains("mute") || q.contains("चुप") -> 0
            pct != null -> (pct * maxVol) / 100
            q.contains("फुल") || q.contains("full") || q.contains("तेज") -> maxVol
            q.contains("कम") || q.contains("low") -> (maxVol * 0.25).toInt()
            else -> (maxVol * 0.6).toInt()
        }
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
        return if (lang == SheruLang.HINDI) "मीडिया वॉल्यूम सेट कर दिया है।" else "Media volume updated."
    }
}
