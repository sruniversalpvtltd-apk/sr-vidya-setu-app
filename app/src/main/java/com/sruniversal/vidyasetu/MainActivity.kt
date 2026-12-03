package com.sruniversal.vidyasetu

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var webView: WebView
    private var isKioskLocked = false
    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC

        // Android Native Voice (TTS) shuru karna taaki bachchon ko saaf awaaz aaye
        tts = TextToSpeech(this, this)

        webView = WebView(this)
        setContentView(webView)

                val perms = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, perms, 101)
        }
        

        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = true
        settings.cacheMode = WebSettings.LOAD_NO_CACHE

        // Website se judne wale 2 Bridges: Study Lock + Awaaz (Voice)
        webView.addJavascriptInterface(KioskBridge(), "AndroidKiosk")
        webView.addJavascriptInterface(VoiceBridge(), "AndroidVoice")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // Website ke window.speechSynthesis ko bhi Android TTS se jod dena
                val bridgeScript = """
                    (function() {
                        if (window.AndroidVoice) {
                            window.speechSynthesis.speak = function(utterance) {
                                if (utterance && utterance.text) {
                                    window.AndroidVoice.speak(utterance.text);
                                }
                            };
                            window.speechSynthesis.cancel = function() {
                                window.AndroidVoice.stop();
                            };
                        }
                    })();
                """.trimIndent()
                webView.evaluateJavascript(bridgeScript, null)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                runOnUiThread {
                    request?.grant(request.resources)
                }
            }
        }

        // Home page waise hi khulega jaise aap chahte hain
        webView.loadUrl("https://sr-universal.com")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale("hi", "IN"))
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale.US
            }
            tts?.setSpeechRate(0.95f)
            isTtsReady = true
        }
    }

    inner class VoiceBridge {
        @JavascriptInterface
        fun speak(text: String) {
            runOnUiThread {
                if (isTtsReady && text.isNotBlank()) {
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "SR_VIDYA_TTS")
                }
            }
        }

        @JavascriptInterface
        fun stop() {
            runOnUiThread {
                tts?.stop()
            }
        }
    }

    inner class KioskBridge {
        @JavascriptInterface
        fun startStudyLock() {
            runOnUiThread {
                try {
                    isKioskLocked = true
                    hideSystemBars()
                    if (!isAppInLockTaskMode()) {
                        startLockTask()
                    }
                    Toast.makeText(this@MainActivity, "🔒 Study Lock Chalu Ho Gaya!", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Study Lock Active", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun stopStudyLock() {
            runOnUiThread {
                try {
                    isKioskLocked = false
                    showSystemBars()
                    if (isAppInLockTaskMode()) {
                        stopLockTask()
                    }
                    Toast.makeText(this@MainActivity, "🔓 Parent Unlock Ho Gaya!", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    private fun isAppInLockTaskMode(): Boolean {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        } else {
            @Suppress("DEPRECATION")
            am.isInLockTaskMode
        }
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            )
        }
    }

    private fun showSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Agar Study Lock ON hai toh hi block karein, warna normal back chalne dein
        if (isKioskLocked) {
            Toast.makeText(this, "🔒 Study Lock ON! Bahar jaane ke liye Parent PIN daalein.", Toast.LENGTH_SHORT).show()
        } else if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        if (isKioskLocked) {
            hideSystemBars()
            if (!isAppInLockTaskMode()) {
                try { startLockTask() } catch (_: Exception) {}
            }
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
