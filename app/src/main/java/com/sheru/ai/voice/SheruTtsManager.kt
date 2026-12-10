package com.sheru.ai.voice

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import com.sheru.ai.ai.SheruLang
import java.util.Locale

class SheruTtsManager(private val context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var isReady = false
    private var hindiFemaleVoice: Voice? = null
    private var englishFemaleVoice: Voice? = null

    init {
        tts = try {
            TextToSpeech(context, this, "com.google.android.tts")
        } catch (_: Exception) {
            TextToSpeech(context, this)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isReady = true
            tts?.setSpeechRate(0.97f)
            tts?.setPitch(1.06f)
            selectBestFemaleVoices()
        } else {
            tts = TextToSpeech(context) { s ->
                if (s == TextToSpeech.SUCCESS) {
                    isReady = true
                    tts?.setSpeechRate(0.97f)
                    tts?.setPitch(1.06f)
                    selectBestFemaleVoices()
                }
            }
        }
    }

    private fun selectBestFemaleVoices() {
        val voices = tts?.voices ?: return
        hindiFemaleVoice = pickBestVoice(voices, "hi", listOf("hie", "hia", "hic", "female", "f00"))
        englishFemaleVoice = pickBestVoice(voices, "en", listOf("ene", "ena", "sfg", "female", "f00"))
        hindiFemaleVoice?.let { tts?.voice = it } ?: run { tts?.language = Locale("hi", "IN") }
    }

    private fun pickBestVoice(voices: Set<Voice>, langCode: String, femaleHints: List<String>): Voice? {
        val candidates = voices.filter { v ->
            v.locale.language.equals(langCode, ignoreCase = true)
        }
        if (candidates.isEmpty()) return null

        return candidates.maxByOrNull { v ->
            var score = v.quality
            val nameLower = v.name.lowercase()
            if (femaleHints.any { nameLower.contains(it) }) score += 250
            if (nameLower.contains("male") && !nameLower.contains("female")) score -= 200
            if (v.locale.country.equals("IN", ignoreCase = true)) score += 100
            score
        }
    }

    fun playSiriChime() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 65)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 140)
        } catch (_: Exception) {
        }
    }

    fun speak(text: String, lang: SheruLang, onDone: (() -> Unit)? = null) {
        if (!isReady) {
            onDone?.invoke()
            return
        }
        if (lang == SheruLang.HINDI) {
            hindiFemaleVoice?.let { tts?.voice = it } ?: run { tts?.language = Locale("hi", "IN") }
        } else {
            englishFemaleVoice?.let { tts?.voice = it } ?: run { tts?.language = Locale("en", "IN") }
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sheru_utt_${System.currentTimeMillis()}")
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
