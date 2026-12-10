package com.sheru.ai.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.sheru.ai.commands.CommandProcessor
import com.sheru.ai.data.SheruDatabaseHelper
import com.sheru.ai.databinding.ActivityMainBinding
import com.sheru.ai.service.SheruListeningService
import com.sheru.ai.util.OemCompatibilityHelper
import com.sheru.ai.util.SheruPrefs
import com.sheru.ai.voice.SheruOfflineAsrManager
import com.sheru.ai.voice.SheruTtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var db: SheruDatabaseHelper
    private lateinit var tts: SheruTtsManager
    private lateinit var processor: CommandProcessor

    private val logReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshHistory()
        }
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val s = intent?.getStringExtra(SheruListeningService.EXTRA_STATUS)
            if (!s.isNullOrBlank()) {
                binding.tvStatus.text = s
            }
        }
    }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updateStatusUi()
    }

    private val voicePopupLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (SheruListeningService.isRunning) {
            val resume = Intent(this, SheruListeningService::class.java).apply {
                action = SheruListeningService.ACTION_RESUME_VAD
            }
            ContextCompat.startForegroundService(this, resume)
        }
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (spoken.isNotEmpty()) {
            runCommandAndSpeak(spoken)
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = SheruDatabaseHelper(this)
        tts = SheruTtsManager(this)
        processor = CommandProcessor(this, db)

        requestAllPermissions()
        binding.tvDeviceInfo.text = OemCompatibilityHelper.deviceSummary()

        binding.btnToggleService.setOnClickListener {
            if (SheruListeningService.isRunning) {
                stopService(Intent(this, SheruListeningService::class.java))
            } else {
                val svc = Intent(this, SheruListeningService::class.java).apply {
                    action = SheruListeningService.ACTION_START
                }
                ContextCompat.startForegroundService(this, svc)
            }
            binding.root.postDelayed({ updateStatusUi() }, 350)
        }

        binding.btnSpeakNow.setOnClickListener {
            if (SheruListeningService.isRunning) {
                val pause = Intent(this, SheruListeningService::class.java).apply {
                    action = SheruListeningService.ACTION_PAUSE_VAD
                }
                ContextCompat.startForegroundService(this, pause)
            }
            tts.playSiriChime()

            if (SheruPrefs.isOfflineVoskPreferred(this) && SheruOfflineAsrManager.isModelReady(this)) {
                binding.tvStatus.text = "Offline Vosk Mic Listening..."
                SheruOfflineAsrManager.startOfflineListening(
                    this,
                    onFinalText = { spoken ->
                        runOnUiThread {
                            updateStatusUi()
                            runCommandAndSpeak(spoken)
                        }
                    },
                    onError = {
                        runOnUiThread { updateStatusUi() }
                    }
                )
                return@setOnClickListener
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Sheru सुन रही है... बोलिए")
            }
            try {
                binding.root.postDelayed({ voicePopupLauncher.launch(intent) }, 120)
            } catch (_: Exception) {
                binding.tvStatus.text = "Google Voice Search / Speech app missing"
            }
        }

        binding.btnSendText.setOnClickListener {
            val cmd = binding.etCommand.text.toString().trim()
            if (cmd.isNotEmpty()) {
                binding.etCommand.text?.clear()
                runCommandAndSpeak(cmd)
            }
        }

        binding.btnVision.setOnClickListener {
            startActivity(Intent(this, VisionActivity::class.java))
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        refreshHistory()
        updateStatusUi()
    }

    private fun runCommandAndSpeak(cmd: String) {
        db.addChat("You", cmd, "auto")
        refreshHistory()
        CoroutineScope(Dispatchers.Default).launch {
            val (reply, lang) = processor.handleCommand(cmd)
            db.addChat("Sheru", reply, if (lang.name == "HINDI") "hi" else "en")
            withContext(Dispatchers.Main) {
                refreshHistory()
                tts.speak(reply, lang)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val logFilter = IntentFilter(SheruListeningService.BROADCAST_LOG)
        val statusFilter = IntentFilter(SheruListeningService.BROADCAST_STATUS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(logReceiver, logFilter, RECEIVER_NOT_EXPORTED)
            registerReceiver(statusReceiver, statusFilter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(logReceiver, logFilter)
            registerReceiver(statusReceiver, statusFilter)
        }
        updateStatusUi()
        refreshHistory()
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(logReceiver)
        unregisterReceiver(statusReceiver)
    }

    private fun updateStatusUi() {
        val active = SheruListeningService.isRunning
        binding.tvStatus.text = if (active) {
            "SHERU ACTIVE • Say \"Hello Sheru\" (Lock Screen Ready)"
        } else {
            "SHERU PAUSED • Tap Mic or Start Always-Listening"
        }
        binding.btnToggleService.text = if (active) "Stop Background Service" else "Start Always-Listening"
    }

    private fun refreshHistory() {
        val chats = db.getRecentChats(20)
        binding.tvChatLog.text = if (chats.isEmpty()) {
            "Sheru: जी मालिक, बताइए क्या करना है?\n\nTry: \"गुड मॉर्निंग\" or \"10 मिनट में चाय का याद दिलाना\" or \"छोटा भाई को हाय मैसेज भेजो\""
        } else {
            chats.joinToString("\n\n") { "${it.speaker}: ${it.message}" }
        }
    }

    private fun requestAllPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.SEND_SMS,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onDestroy() {
        tts.shutdown()
        super.onDestroy()
    }
}
