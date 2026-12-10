package com.sheru.ai.ai

import com.sheru.ai.data.SheruDatabaseHelper

class LocalAiEngine(private val db: SheruDatabaseHelper) {

    fun answerOffline(query: String, lang: SheruLang): String? {
        val q = query.lowercase().trim()

        if (q == "hi" || q == "hello" || q == "hey" || q == "namaste" ||
            q == "नमस्ते" || q == "हेलो" || q == "हाय"
        ) {
            return if (lang == SheruLang.HINDI) {
                "नमस्ते मालिक! बताइए मैं आपकी क्या मदद कर सकती हूँ?"
            } else {
                "Hello! How can I help you today?"
            }
        }

        val hindiNameMatch = Regex("(?:मेरा नाम|mera naam)\\s+([\\p{L}a-zA-Z]+)").find(query)
        val engNameMatch = Regex("(?:my name is|call me)\\s+([a-zA-Z]+)", RegexOption.IGNORE_CASE).find(query)
        val capturedName = hindiNameMatch?.groupValues?.getOrNull(1)
            ?: engNameMatch?.groupValues?.getOrNull(1)

        if (!capturedName.isNullOrBlank()) {
            db.saveMemory("user_name", capturedName)
            return if (lang == SheruLang.HINDI) {
                "ठीक है $capturedName जी, मैंने आपका नाम याद रख लिया है।"
            } else {
                "Got it, $capturedName. I'll remember your name."
            }
        }

        if (q.contains("मेरा नाम क्या") || q.contains("mera naam kya") || q.contains("what is my name")) {
            val saved = db.getMemory("user_name")
            return if (saved != null) {
                if (lang == SheruLang.HINDI) "आपका नाम $saved है।" else "Your name is $saved."
            } else {
                if (lang == SheruLang.HINDI) "आपने अभी अपना नाम नहीं बताया है।" else "You haven't told me your name yet."
            }
        }

        if (q.contains("कैसे हो") || q.contains("kaise ho") || q.contains("how are you")) {
            return if (lang == SheruLang.HINDI) {
                "मैं बिल्कुल बढ़िया हूँ मालिक! बताइए आज क्या मदद करूँ?"
            } else {
                "I'm doing great! How can I help you today?"
            }
        }

        if (q.contains("तुम कौन हो") || q.contains("who are you") || q.contains("tum kaun ho")) {
            return if (lang == SheruLang.HINDI) {
                "मैं शेरू हूँ, आपकी पर्सनल ऑफलाइन AI असिस्टेंट।"
            } else {
                "I am Sheru, your personal offline AI assistant."
            }
        }

        val mathMatch = Regex("(\\d+)\\s*([+\\-*/x×])\\s*(\\d+)").find(q)
        if (mathMatch != null) {
            val a = mathMatch.groupValues[1].toDoubleOrNull()
            val op = mathMatch.groupValues[2]
            val b = mathMatch.groupValues[3].toDoubleOrNull()
            if (a != null && b != null) {
                val res = when (op) {
                    "+" -> a + b
                    "-" -> a - b
                    "*", "x", "×" -> a * b
                    "/" -> if (b != 0.0) a / b else Double.NaN
                    else -> Double.NaN
                }
                if (!res.isNaN()) {
                    val formatted = if (res % 1.0 == 0.0) res.toLong().toString() else String.format("%.2f", res)
                    return if (lang == SheruLang.HINDI) "इसका जवाब $formatted है।" else "The answer is $formatted."
                }
            }
        }

        return null
    }
}
