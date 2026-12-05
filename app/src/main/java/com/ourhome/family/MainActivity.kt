package com.ourhome.family

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import android.util.Base64
import android.view.View
import android.view.Window
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.webkit.WebViewAssetLoader
import android.print.PrintAttributes
import android.print.PrintManager
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var assetLoader: WebViewAssetLoader
    private var speechRecognizer: SpeechRecognizer? = null
    private var pendingSpeech = false
    private val audioPermissionRequest = 7402
    private val receiptPickerRequest = 7403

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(245, 244, 239)
        window.navigationBarColor = Color.rgb(245, 244, 239)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }

        webView = WebView(this)
        webView.setBackgroundColor(Color.rgb(245, 244, 239))
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.databaseEnabled = true
        webView.settings.allowFileAccess = true
        webView.settings.allowContentAccess = false
        webView.settings.javaScriptCanOpenWindowsAutomatically = false
        webView.settings.setSupportMultipleWindows(false)
        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val requestUrl = request?.url ?: return null
                return assetLoader.shouldInterceptRequest(requestUrl)
                    ?: super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                if (uri.scheme == "https" && uri.host == "appassets.androidplatform.net") return false
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                } catch (_: Exception) {
                    true
                }
            }
        }
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(AppBridge(), "OurHomeBridge")
        setContentView(webView)
        webView.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    inner class AppBridge {
        @JavascriptInterface
        fun startUrduSpeech() {
            runOnUiThread {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    pendingSpeech = true
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), audioPermissionRequest)
                } else {
                    beginUrduSpeech()
                }
            }
        }

        @JavascriptInterface
        fun pickReceiptImage() {
            runOnUiThread {
                try {
                    val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = "image/*"
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                    startActivityForResult(Intent.createChooser(intent, "Choose grocery receipt photo"), receiptPickerRequest)
                } catch (_: Exception) {
                    sendReceiptError("Could not open photos on this phone.")
                }
            }
        }

        @JavascriptInterface
        fun saveFile(fileName: String, mimeType: String, base64Data: String) {
            runOnUiThread {
                try {
                    val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "OurHome-export.dat" }
                    val bytes = Base64.decode(base64Data, Base64.DEFAULT)
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Our Home")
                    }
                    val target = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("Could not create the download file")
                    contentResolver.openOutputStream(target)?.use { it.write(bytes) }
                        ?: throw IllegalStateException("Could not write the download file")
                    Toast.makeText(this@MainActivity, "Saved in Downloads / Our Home", Toast.LENGTH_LONG).show()
                } catch (error: Exception) {
                    Toast.makeText(this@MainActivity, "Export failed: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun printHtml(html: String) {
            runOnUiThread {
                try {
                    val printView = WebView(this@MainActivity)
                    printView.settings.javaScriptEnabled = false
                    printView.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            val manager = getSystemService(PRINT_SERVICE) as PrintManager
                            val adapter = printView.createPrintDocumentAdapter("Our_Home_Report")
                            manager.print("Our Home report", adapter, PrintAttributes.Builder().build())
                            printView.postDelayed({ printView.destroy() }, 30000)
                        }
                    }
                    printView.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null)
                } catch (error: Exception) {
                    Toast.makeText(this@MainActivity, "Could not open PDF print: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun beginUrduSpeech() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            sendSpeechError("Speech service is not available on this phone. Type the sentence instead.")
            return
        }
        try {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ur-PK")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ur-PK")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Apni khareedari boliye")
            }
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) {
                    sendSpeechError("Could not recognise speech. Please try again or type it.")
                    speechRecognizer?.destroy()
                    speechRecognizer = null
                }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (text.isNullOrBlank()) sendSpeechError("No speech was detected. Please try again.")
                    else sendSpeechResult(text)
                    speechRecognizer?.destroy()
                    speechRecognizer = null
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            sendSpeechError("Microphone could not start. Type the sentence instead.")
            speechRecognizer?.destroy()
            speechRecognizer = null
        }
    }

    private fun sendSpeechResult(value: String) {
        val quoted = JSONObject.quote(value)
        webView.post { webView.evaluateJavascript("window.setNativeVoiceResult($quoted)", null) }
    }

    private fun sendSpeechError(message: String) {
        val quoted = JSONObject.quote(message)
        webView.post { webView.evaluateJavascript("window.setNativeVoiceError($quoted)", null) }
    }

    @Deprecated("Deprecated in Android but retained for compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != receiptPickerRequest) return
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: run {
            sendReceiptError("No photo was selected.")
            return
        }
        try {
            val image = InputImage.fromFilePath(this, uri)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    recognizer.close()
                    if (result.text.isBlank()) sendReceiptError("No readable printed text found. Try a clearer photo.")
                    else sendReceiptText(result.text)
                }
                .addOnFailureListener { error ->
                    recognizer.close()
                    sendReceiptError("Could not read this photo. Try a clearer image. ${error.localizedMessage ?: ""}")
                }
        } catch (error: Exception) {
            sendReceiptError("Could not open this photo. ${error.localizedMessage ?: ""}")
        }
    }

    private fun sendReceiptText(value: String) {
        val quoted = JSONObject.quote(value)
        webView.post { webView.evaluateJavascript("window.setNativeReceiptText($quoted)", null) }
    }

    private fun sendReceiptError(message: String) {
        val quoted = JSONObject.quote(message)
        webView.post { webView.evaluateJavascript("window.setNativeReceiptError($quoted)", null) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == audioPermissionRequest) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED && pendingSpeech) {
                pendingSpeech = false
                beginUrduSpeech()
            } else {
                pendingSpeech = false
                sendSpeechError("Microphone permission was not granted. You can type instead.")
            }
        }
    }

    @Deprecated("Deprecated in Android but retained for compatibility")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        speechRecognizer = null
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("OurHomeBridge")
            webView.destroy()
        }
        super.onDestroy()
    }
}
