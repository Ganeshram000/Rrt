package com.sheru.ai.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

object SheruOfflineAsrManager {

    private const val MODEL_DIR_NAME = "vosk-model-hi"
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip"

    private var model: Model? = null
    private var speechService: SpeechService? = null

    fun isModelReady(context: Context): Boolean {
        val dir = File(context.filesDir, MODEL_DIR_NAME)
        return dir.exists() && File(dir, "am").exists()
    }

    suspend fun downloadHindiModel(
        context: Context,
        onProgress: (String) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val targetDir = File(context.filesDir, MODEL_DIR_NAME)
        val tempZip = File(context.cacheDir, "vosk-hi.zip")
        try {
            onProgress("Connecting to Vosk server...")
            val conn = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20000
                readTimeout = 120000
            }
            if (conn.responseCode !in 200..299) {
                onProgress("Download failed: HTTP ${conn.responseCode}")
                return@withContext false
            }
            val totalBytes = conn.contentLengthLong.coerceAtLeast(1L)
            conn.inputStream.use { input ->
                FileOutputStream(tempZip).use { out ->
                    val buf = ByteArray(16384)
                    var downloaded = 0L
                    var lastReport = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 600L) {
                            lastReport = now
                            val mb = downloaded / (1024 * 1024)
                            val totalMb = totalBytes / (1024 * 1024)
                            onProgress("Downloading: $mb MB / $totalMb MB...")
                        }
                    }
                }
            }

            onProgress("Extracting offline voice model...")
            if (targetDir.exists()) targetDir.deleteRecursively()
            targetDir.mkdirs()

            ZipInputStream(BufferedInputStream(tempZip.inputStream())).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val cleanName = entry.name.substringAfter("/", "")
                    if (cleanName.isNotEmpty()) {
                        val outFile = File(targetDir, cleanName)
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            tempZip.delete()
            val ok = isModelReady(context)
            onProgress(if (ok) "Offline Hindi Voice Ready!" else "Extraction failed")
            ok
        } catch (e: Exception) {
            onProgress("Error: ${e.localizedMessage ?: "Download failed"}")
            false
        }
    }

    fun startOfflineListening(
        context: Context,
        onFinalText: (String) -> Unit,
        onError: () -> Unit
    ): Boolean {
        return try {
            val dir = File(context.filesDir, MODEL_DIR_NAME)
            if (!isModelReady(context)) return false
            if (model == null) {
                model = Model(dir.absolutePath)
            }
            val rec = Recognizer(model, 16000.0f)
            speechService?.stop()
            speechService?.shutdown()
            speechService = SpeechService(rec, 16000.0f)
            speechService?.startListening(object : RecognitionListener {
                override fun onPartialResult(hypothesis: String?) {}
                override fun onResult(hypothesis: String?) {
                    val text = extractText(hypothesis)
                    if (text.isNotBlank()) {
                        stopListening()
                        onFinalText(text)
                    }
                }
                override fun onFinalResult(hypothesis: String?) {
                    val text = extractText(hypothesis)
                    stopListening()
                    if (text.isNotBlank()) onFinalText(text) else onError()
                }
                override fun onError(exception: Exception?) {
                    stopListening()
                    onError()
                }
                override fun onTimeout() {
                    stopListening()
                    onError()
                }
            })
            true
        } catch (_: Exception) {
            onError()
            false
        }
    }

    fun stopListening() {
        try {
            speechService?.stop()
            speechService?.shutdown()
            speechService = null
        } catch (_: Exception) {
        }
    }

    private fun extractText(jsonStr: String?): String {
        if (jsonStr.isNullOrBlank()) return ""
        return try {
            JSONObject(jsonStr).optString("text", "").trim()
        } catch (_: Exception) {
            ""
        }
    }
}
