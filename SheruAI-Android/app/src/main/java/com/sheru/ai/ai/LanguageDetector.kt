package com.sheru.ai.ai

enum class SheruLang {
    HINDI,
    ENGLISH
}

object LanguageDetector {
    private val hinglishMarkers = setOf(
        "karo", "kholo", "lagao", "batao", "chalu", "band", "baje", "samay",
        "din", "naam", "mera", "mujhe", "kya", "hai", "kaise", "ho", "aaj",
        "kal", "bhejo", "sunao", "bhai", "malik", "sheru", "torch", "namaste"
    )

    fun detect(text: String, autoDetectEnabled: Boolean): SheruLang {
        if (!autoDetectEnabled) return SheruLang.HINDI

        if (text.any { it in '\u0900'..'\u097F' }) {
            return SheruLang.HINDI
        }

        val words = text.lowercase().split(Regex("\\s+"))
        val hindiHits = words.count { it in hinglishMarkers }
        return if (hindiHits >= 1) SheruLang.HINDI else SheruLang.ENGLISH
    }
}
