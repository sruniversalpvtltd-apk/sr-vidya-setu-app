package com.sruniversal.vidyasetu

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private var isKioskLocked = false
    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    // ऐप का वर्तमान वर्जन कोड (अगली बार अपडेट भेजने पर सर्वर पर इससे बड़ा नंबर रखें)
    private val CURRENT_APP_VERSION = 2
    private val UPDATE_CHECK_URL = "https://sr-universal.com"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC

        // स्मूद UI लेआउट (WebView + ऊपर पतला फास्ट लोडिंग बार)
        val rootLayout = FrameLayout(this)
        webView = WebView(this)
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.setBackgroundColor(Color.parseColor("#0f172a"))

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 8)
            progressDrawable.setColorFilter(Color.parseColor("#22c55e"), android.graphics.PorterDuff.Mode.SRC_IN)
            max = 100
        }

        rootLayout.addView(webView)
        rootLayout.addView(progressBar)
        setContentView(rootLayout)

        // Hindi Voice (TTS) चालू करें
        tts = TextToSpeech(this, this)

        // Camera और Microphone दोनों की परमिशन एक साथ मांगें
        requestCameraAndMicPermissions()

        // WebView की हाई-स्पीड और कैमरा सेटिंग्स
        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

        // Study Lock और Hindi Voice ब्रिज जोड़ें
        webView.addJavascriptInterface(KioskBridge(), "AndroidKiosk")
        webView.addJavascriptInterface(VoiceBridge(), "AndroidVoice")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                progressBar.visibility = View.GONE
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

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    val offlineHtml = """
                        <html><body style='background:#0f172a;color:#fff;font-family:sans-serif;text-align:center;padding-top:40%;'>
                        <h2>📶 इंटरनेट कनेक्शन नहीं है</h2>
                        <p style='color:#94a3b8;'>कृपया मोबाइल डेटा या Wi-Fi चालू करें</p>
                        <button onclick='location.reload()' style='padding:12px 24px;background:#22c55e;color:#fff;border:none;border-radius:10px;font-size:16px;font-weight:bold;'>🔄 फिर से प्रयास करें</button>
                        </body></html>
                    """.trimIndent()
                    webView.loadDataWithBaseURL("https://sr-universal.com", offlineHtml, "text/html", "UTF-8", null)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress < 100) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                runOnUiThread {
                    request?.grant(request.resources)
                }
            }
        }

        // वेबसाइट लोड करें और बैकएंड से Auto-Update चेक करें
        webView.loadUrl("https://sr-universal.com")
        checkForAppUpdate()
    }

    private fun requestCameraAndMicPermissions() {
        val neededPermissions = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            neededPermissions.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            neededPermissions.add(Manifest.permission.RECORD_AUDIO)
        }
        if (neededPermissions.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, neededPermissions.toTypedArray(), 101)
        }
    }

    // बैकएंड से Auto-Update चेक करने वाला सिस्टम
    private fun checkForAppUpdate() {
        thread {
            try {
                val response = URL(UPDATE_CHECK_URL).readText()
                val json = JSONObject(response)
                val latestVersion = json.optInt("version", CURRENT_APP_VERSION)
                val apkUrl = json.optString("apk_url", "")
                val message = json.optString("message", "SR Vidya Setu का नया और तेज़ वर्जन उपलब्ध है। कृपया अभी अपडेट करें!")
                val forceUpdate = json.optBoolean("force", false)

                if (latestVersion > CURRENT_APP_VERSION && apkUrl.startsWith("http")) {
                    runOnUiThread {
                        val builder = AlertDialog.Builder(this)
                            .setTitle("🚀 नया ऐप अपडेट उपलब्ध है!")
                            .setMessage(message)
                            .setCancelable(!forceUpdate)
                            .setPositiveButton("अभी अपडेट करें") { _, _ ->
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl))
                                startActivity(intent)
                            }
                        if (!forceUpdate) {
                            builder.setNegativeButton("बाद में", null)
                        }
                        builder.show()
                    }
                }
            } catch (_: Exception) {
                // इंटरनेट धीमा होने पर ऐप को बिना रोके चलने दें
            }
        }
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
            runOnUiThread { tts?.stop() }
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
                    Toast.makeText(this@MainActivity, "🔒 Study Lock चालू हो गया!", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun stopStudyLock() {
            runOnUiThread {
                try {
                    isKioskLocked = false
                    showSystemBars()
                    
