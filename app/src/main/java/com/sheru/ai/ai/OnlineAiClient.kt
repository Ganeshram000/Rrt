package com.sheru.ai.ai

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object OnlineAiClient {

    suspend fun askOnline(apiKey: String, prompt: String, lang: SheruLang): String? =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (cleanKey.isBlank()) return@withContext null

            val systemHint = if (lang == SheruLang.HINDI) {
                "You are Sheru AI, a helpful female voice assistant. Reply concisely in Hindi (1-2 sentences)."
            } else {
                "You are Sheru AI, a helpful female voice assistant. Reply concisely in English (1-2 sentences)."
            }

            if (cleanKey.startsWith("sk-")) {
                return@withContext callOpenAi(cleanKey, systemHint, prompt)
            }

            val models = listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash")
            var lastErr: String? = null
            for (model in models) {
                val (reply, err) = callGeminiModel(cleanKey, model, "$systemHint\nUser: $prompt", null)
                if (reply != null) return@withContext reply
                lastErr = err
            }
            if (lastErr != null) {
                return@withContext if (lang == SheruLang.HINDI) {
                    "Online AI एरर: $lastErr (कृपया Settings में सही Gemini API Key चेक करें)"
                } else {
                    "Online AI error: $lastErr (Please check your API Key in Settings)"
                }
            }
            null
        }

    suspend fun askGeminiWithImage(
        apiKey: String,
        prompt: String,
        bitmap: Bitmap,
        lang: SheruLang
    ): String = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return@withContext if (lang == SheruLang.HINDI) {
                "फोटो/स्क्रीनशॉट समझने के लिए कृपया Settings में Gemini API Key डालें।"
            } else {
                "Please add your Gemini API Key in Settings to use Camera/Screenshot Vision."
            }
        }
        val scaled = scaleBitmap(bitmap, 1024)
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
        val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

        val systemHint = if (lang == SheruLang.HINDI) {
            "You are Sheru AI. Explain this image/screenshot clearly in simple Hindi/Hinglish."
        } else {
            "You are Sheru AI. Explain this image/screenshot clearly in concise English."
        }
        val models = listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash")
        var lastErr = "Unknown error"
        for (model in models) {
            val (reply, err) = callGeminiModel(cleanKey, model, "$systemHint\nQuestion: $prompt", b64)
            if (reply != null) return@withContext reply
            if (err != null) lastErr = err
        }
        if (lang == SheruLang.HINDI) "Vision एरर: $lastErr" else "Vision error: $lastErr"
    }

    suspend fun fetchQuickWeather(lat: Double = 26.9124, lon: Double = 75.7873): String? =
        withContext(Dispatchers.IO) {
            try {
                val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 3000
                    readTimeout = 3000
                }
                if (conn.responseCode in 200..299) {
                    val json = JSONObject(conn.inputStream.bufferedReader().readText())
                    val cw = json.optJSONObject("current_weather")
                    val temp = cw?.optDouble("temperature", Double.NaN) ?: Double.NaN
                    if (!temp.isNaN()) "${temp.toInt()}°C" else null
                } else null
            } catch (_: Exception) {
                null
            }
        }

    private fun scaleBitmap(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h)
        return Bitmap.createScaledBitmap(src, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
    }

    private fun callGeminiModel(
        apiKey: String,
        model: String,
        fullPrompt: String,
        imageBase64: String?
    ): Pair<String?, String?> {
        return try {
            val endpoint =
                "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }

            val partsArray = JSONArray().apply {
                put(JSONObject().put("text", fullPrompt))
                if (imageBase64 != null) {
                    put(JSONObject().put("inline_data", JSONObject().apply {
                        put("mime_type", "image/jpeg")
                        put("data", imageBase64)
                    }))
                }
            }

            val body = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", partsArray)
                    })
                })
            }

            OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }

            if (conn.responseCode in 200..299) {
                val raw = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(raw)
                val text = json.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                text?.trim() to null
            } else {
                val errBody = conn.errorStream?.bufferedReader()?.readText().orEmpty()
                val msg = try {
                    JSONObject(errBody).optJSONObject("error")?.optString("message")
                } catch (_: Exception) {
                    null
                }
                null to (msg ?: "HTTP ${conn.responseCode}")
            }
        } catch (e: Exception) {
            null to (e.localizedMessage ?: "No Internet")
        }
    }

    private fun callOpenAi(apiKey: String, systemHint: String, prompt: String): String? {
        return try {
            val conn = (URL("https://api.openai.com/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 12000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            val body = JSONObject().apply {
                put("model", "gpt-4o-mini")
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemHint))
                    put(JSONObject().put("role", "user").put("content", prompt))
                })
            }
            OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
            if (conn.responseCode in 200..299) {
                val raw = conn.inputStream.bufferedReader().readText()
                JSONObject(raw).optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?.trim()
            } else null
        } catch (_: Exception) {
            null
        }
    }
}
