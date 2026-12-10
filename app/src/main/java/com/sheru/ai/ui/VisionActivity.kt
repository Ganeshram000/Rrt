package com.sheru.ai.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.sheru.ai.ai.LanguageDetector
import com.sheru.ai.ai.OnlineAiClient
import com.sheru.ai.databinding.ActivityVisionBinding
import com.sheru.ai.util.SheruPrefs
import com.sheru.ai.voice.SheruTtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VisionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVisionBinding
    private lateinit var tts: SheruTtsManager
    private var selectedBitmap: Bitmap? = null

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        if (bmp != null) {
            selectedBitmap = bmp
            binding.ivPreview.setImageBitmap(bmp)
        }
    }

    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val bmp = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri))
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Media.getBitmap(contentResolver, uri)
                }
            } catch (_: Exception) {
                null
            }
            if (bmp != null) {
                selectedBitmap = bmp
                binding.ivPreview.setImageBitmap(bmp)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVisionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = SheruTtsManager(this)

        binding.btnCaptureCamera.setOnClickListener {
            cameraLauncher.launch(null)
        }

        binding.btnPickGallery.setOnClickListener {
            galleryLauncher.launch("image/*")
        }

        binding.btnAnalyzeImage.setOnClickListener {
            val bmp = selectedBitmap
            if (bmp == null) {
                binding.tvVisionResult.text = "पहले कैमरा से फोटो लें या स्क्रीनशॉट चुनें।"
                return@setOnClickListener
            }
            val q = binding.etVisionQuestion.text.toString().trim().ifEmpty {
                "इस फोटो या स्क्रीनशॉट में क्या लिखा है? आसान हिंदी में समझाओ।"
            }
            val lang = LanguageDetector.detect(q, SheruPrefs.isAutoLang(this))
            binding.tvVisionResult.text = "Sheru फोटो देख रही है..."
            CoroutineScope(Dispatchers.Default).launch {
                val answer = OnlineAiClient.askGeminiWithImage(
                    SheruPrefs.getApiKey(this@VisionActivity),
                    q,
                    bmp,
                    lang
                )
                withContext(Dispatchers.Main) {
                    binding.tvVisionResult.text = answer
                    tts.speak(answer, lang)
                }
            }
        }
    }

    override fun onDestroy() {
        tts.shutdown()
        super.onDestroy()
    }
}
