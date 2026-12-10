package com.sheru.ai.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.sheru.ai.ai.LanguageDetector
import com.sheru.ai.ai.SheruLang
import com.sheru.ai.commands.CommandProcessor
import com.sheru.ai.data.SheruDatabaseHelper
import com.sheru.ai.nativeengine.SheruWakeWordNative
import com.sheru.ai.ui.MainActivity
import com.sheru.ai.util.SheruPrefs
import com.sheru.ai.voice.SheruOfflineAsrManager
import com.sheru.ai.voice.SheruTtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SheruListeningService : Service() {

    companion object {
        const val ACTION_START = "com.sheru.ai.START"
        const val ACTION_STOP = "com.sheru.ai.STOP"
        const val ACTION_PAUSE_VAD = "com.sheru.ai.PAUSE_VAD"
        const val ACTION_RESUME_VAD = "com.sheru.ai.RESUME_VAD"
        const val ACTION_SPEAK = "com.sheru.ai.SPEAK"
        const val CHANNEL_ID = "sheru_always_listen"
        const val NOTIF_ID = 1001
        const val BROADCAST_LOG = "com.sheru.ai.LOG_EVENT"
        const val BROADCAST_STATUS = "com.sheru.ai.STATUS_EVENT"
        const val EXTRA_SPEAKER = "speaker"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_STATUS = "status_text"
        var isRunning = false
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var vadJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var db: SheruDatabaseHelper
    private lateinit var tts: SheruTtsManager
    private lateinit var commandProcessor: CommandProcessor
    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var isRecognizing = false
    @Volatile private var pauseVadForMic = false
    private var preferOffline = true
    private var audioManager: AudioManager? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        db = SheruDatabaseHelper(this)
        tts = SheruTtsManager(this)
        commandProcessor = CommandProcessor(this, db)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createNotificationChannel()

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SheruAI::WakeWordLock").apply {
            acquire(60 * 60 * 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_VAD -> {
                pauseVadForMic = true
                return START_STICKY
            }
            ACTION_RESUME_VAD -> {
                pauseVadForMic = false
                return START_STICKY
            }
            ACTION_SPEAK -> {
                val msg = intent.getStringExtra(EXTRA_MESSAGE).orEmpty()
                if (msg.isNotBlank()) {
                    val lang = LanguageDetector.detect(msg, true)
                    tts.speak(msg, lang)
                }
                return START_STICKY
            }
        }

        startForegroundWithType()
        startNativeVadLoop()
        return START_STICKY
    }

    private fun startForegroundWithType() {
        val notif = buildNotification("Listening on lock screen: \"Hello Sheru\"")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun muteRecognizerBeep(mute: Boolean) {
        try {
            val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            audioManager?.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, dir, 0)
            audioManager?.adjustStreamVolume(AudioManager.STREAM_SYSTEM, dir, 0)
        } catch (_: Exception) {
        }
    }

    private fun startNativeVadLoop() {
        if (vadJob?.isActive == true) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            emitStatus("Mic permission missing")
            return
        }

        vadJob = serviceScope.launch {
            SheruWakeWordNative.resetState()
            val sampleRate = 16000
            val frameSize = 512
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(frameSize * 4)

            while (isActive) {
                if (pauseVadForMic || isRecognizing) {
                    delay(180)
                    continue
                }

                val recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )

                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder.release()
                    delay(500)
                    continue
                }

                recorder.startRecording()
                val buffer = ShortArray(frameSize)
                try {
                    while (isActive && !pauseVadForMic && !isRecognizing) {
                        val read = recorder.read(buffer, 0, frameSize)
                        if (read > 0) {
                            val voiceDetected = SheruWakeWordNative.processAudioFrame(buffer, read, 0.35f)
                            if (voiceDetected == 1) {
                                pauseVadForMic = true
                                break
                            }
                        }
                    }
                } finally {
                    try {
                        recorder.stop()
                    } catch (_: Exception) {
                    }
                    recorder.release()
                }

                if (pauseVadForMic && !isRecognizing && isActive) {
                    val useVosk = (SheruPrefs.isOfflineVoskPreferred(this@SheruListeningService) || !isNetworkAvailable()) &&
                        SheruOfflineAsrManager.isModelReady(this@SheruListeningService)
                    if (useVosk) {
                        mainHandler.post { triggerVoskRecognition() }
                    } else {
                        mainHandler.post { triggerSpeechRecognition(retryOnOfflineErr = true) }
                    }
                }
            }
        }
    }

    private fun triggerVoskRecognition() {
        if (isRecognizing) return
        isRecognizing = true
        emitStatus("Offline Voice (Vosk) listening...")
        val started = SheruOfflineAsrManager.startOfflineListening(
            this,
            onFinalText = { spoken ->
                isRecognizing = false
                pauseVadForMic = false
                processSpokenInput(spoken)
            },
            onError = {
                isRecognizing = false
                mainHandler.postDelayed({ pauseVadForMic = false }, 700)
            }
        )
        if (!started) {
            isRecognizing = false
            triggerSpeechRecognition(retryOnOfflineErr = true)
        }
    }

    private fun triggerSpeechRecognition(retryOnOfflineErr: Boolean) {
        if (isRecognizing) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            if (SheruOfflineAsrManager.isModelReady(this)) {
                triggerVoskRecognition()
            } else {
                pauseVadForMic = false
            }
            return
        }

        isRecognizing = true
        muteRecognizerBeep(true)
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    mainHandler.postDelayed({ muteRecognizerBeep(false) }, 300)
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    muteRecognizerBeep(false)
                    isRecognizing = false
                    if (retryOnOfflineErr && preferOffline &&
                        (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_NETWORK)
                    ) {
                        if (SheruOfflineAsrManager.isModelReady(this@SheruListeningService)) {
                            triggerVoskRecognition()
                            return
                        }
                        preferOffline = false
                        mainHandler.postDelayed({ triggerSpeechRecognition(retryOnOfflineErr = false) }, 200)
                        return
                    }
                    mainHandler.postDelayed({ pauseVadForMic = false }, 800)
                }

                override fun onResults(results: Bundle?) {
                    muteRecognizerBeep(false)
                    isRecognizing = false
                    pauseVadForMic = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isNotEmpty()) {
                        processSpokenInput(spoken)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun processSpokenInput(spoken: String) {
        val lower = spoken.lowercase()
        val hasWakeWord = lower.contains("sheru") ||
            lower.contains("sher") ||
            lower.contains("jarvis") ||
            spoken.contains("शेरू") ||
            spoken.contains("शेर") ||
            spoken.contains("जार्विस")

        if (!hasWakeWord) return

        emitLog("You", spoken, "auto")
        serviceScope.launch {
            val (reply, lang) = commandProcessor.handleCommand(spoken)
            val langTag = if (lang == SheruLang.HINDI) "hi" else "en"
            emitLog("Sheru", reply, langTag)
            tts.speak(reply, lang)
        }
    }

    private fun emitLog(speaker: String, message: String, lang: String) {
        db.addChat(speaker, message, lang)
        sendBroadcast(Intent(BROADCAST_LOG).apply {
            setPackage(packageName)
            putExtra(EXTRA_SPEAKER, speaker)
            putExtra(EXTRA_MESSAGE, message)
        })
    }

    private fun emitStatus(statusText: String) {
        sendBroadcast(Intent(BROADCAST_STATUS).apply {
            setPackage(packageName)
            putExtra(EXTRA_STATUS, statusText)
        })
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SheruListeningService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sheru AI Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sheru AI Always-Listening",
            NotificationManager.IMPORTANCE_LOW
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        muteRecognizerBeep(false)
        SheruOfflineAsrManager.stopListening()
        isRunning = false
        vadJob?.cancel()
        serviceScope.cancel()
        mainHandler.post { speechRecognizer?.destroy() }
        tts.shutdown()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
