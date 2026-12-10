package com.sheru.ai.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.sheru.ai.databinding.ActivitySettingsBinding
import com.sheru.ai.util.OemCompatibilityHelper
import com.sheru.ai.util.SheruPrefs
import com.sheru.ai.voice.SheruOfflineAsrManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.switchLockScreen.isChecked = SheruPrefs.isLockScreenListenEnabled(this)
        binding.switchAutoLang.isChecked = SheruPrefs.isAutoLang(this)
        binding.switchWhatsAppAutoSend.isChecked = SheruPrefs.isWhatsAppAutoSendEnabled(this)
        binding.switchNotifReader.isChecked = SheruPrefs.isNotificationReaderEnabled(this)
        binding.switchOfflineVosk.isChecked = SheruPrefs.isOfflineVoskPreferred(this)
        binding.etApiKey.setText(SheruPrefs.getApiKey(this))
        refreshVoskStatus()

        binding.btnSaveSettings.setOnClickListener {
            SheruPrefs.setLockScreenListenEnabled(this, binding.switchLockScreen.isChecked)
            SheruPrefs.setAutoLang(this, binding.switchAutoLang.isChecked)
            SheruPrefs.setWhatsAppAutoSendEnabled(this, binding.switchWhatsAppAutoSend.isChecked)
            SheruPrefs.setNotificationReaderEnabled(this, binding.switchNotifReader.isChecked)
            SheruPrefs.setOfflineVoskPreferred(this, binding.switchOfflineVosk.isChecked)
            SheruPrefs.setApiKey(this, binding.etApiKey.text.toString())
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
            finish()
        }

        binding.btnDownloadVosk.setOnClickListener {
            binding.btnDownloadVosk.isEnabled = false
            CoroutineScope(Dispatchers.Main).launch {
                SheruOfflineAsrManager.downloadHindiModel(this@SettingsActivity) { msg ->
                    runOnUiThread { binding.tvVoskStatus.text = msg }
                }
                binding.btnDownloadVosk.isEnabled = true
                refreshVoskStatus()
            }
        }

        binding.btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnNotifAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        binding.btnOverlayPerm.setOnClickListener {
            OemCompatibilityHelper.requestOverlayPermission(this)
        }

        binding.btnBatteryOpt.setOnClickListener {
            OemCompatibilityHelper.requestIgnoreBatteryOptimization(this)
        }

        binding.btnOemAutostart.setOnClickListener {
            val opened = OemCompatibilityHelper.openOemAutoStartSettings(this)
            if (!opened) {
                Toast.makeText(this, "Open App Info > Battery > Unrestricted manually", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun refreshVoskStatus() {
        val ready = SheruOfflineAsrManager.isModelReady(this)
        binding.tvVoskStatus.text = if (ready) {
            "Offline Hindi Voice Model: READY (100% Offline Supported)"
        } else {
            "Offline Hindi Voice Model: Not Downloaded (~42 MB)"
        }
    }
}
