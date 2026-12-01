package com.anishkapaharia.scenedescription

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Scene Description for Visually Impaired Users.
 *
 * Recreation (2026) of an undergraduate project from GTU, 2017-18.
 * The original code is not kept. This follows the original design:
 * the camera looks at the scene, the app works out what is in it,
 * and a clear description is spoken aloud for the listener.
 *
 * In this recreation the description is written by Google's Gemini
 * vision model, which reads the whole scene and writes sentences
 * meant to be heard. If there is no Gemini key or no connection,
 * the app falls back to on-device ML Kit labels.
 *
 * A ranked list of results is built for a screen.
 * A person who is listening needs sentences built for an ear.
 */
class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var previewView: PreviewView
    private lateinit var descriptionText: TextView
    private lateinit var keyInput: EditText
    private lateinit var tts: TextToSpeech

    private var imageCapture: ImageCapture? = null
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        descriptionText = findViewById(R.id.descriptionText)
        keyInput = findViewById(R.id.keyInput)
        tts = TextToSpeech(this, this)

        keyInput.setText(savedKey())
        findViewById<Button>(R.id.saveKeyButton).setOnClickListener {
            getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit().putString(KEY_GEMINI, keyInput.text.toString().trim()).apply()
            Toast.makeText(this, "Gemini key saved.", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.describeButton).setOnClickListener {
            describeScene()
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale.US
        }
    }

    private fun savedKey(): String =
        getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_GEMINI, "") ?: ""

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            imageCapture = ImageCapture.Builder().build()

            provider.unbindAll()
            provider.bindToLifecycle(
                this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture
            )
        }, ContextCompat.getMainExecutor(this))
    }

    /** Take one photo, then describe it. */
    private fun describeScene() {
        val capture = imageCapture ?: return
        previewView.display?.rotation?.let { capture.targetRotation = it }
        descriptionText.text = "Looking at the scene…"
        capture.takePicture(
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bytes = imageToJpeg(image)
                    image.close()
                    if (bytes == null) {
                        say("I could not take a clear photo. Please try again.")
                        return
                    }
                    val key = savedKey()
                    if (key.isEmpty()) {
                        fallbackDescribe(bytes)
                    } else {
                        geminiDescribe(bytes, key)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    say("The camera hit a problem. Please try again.")
                }
            }
        )
    }

    /** Read the photo from the capture buffer and shrink it for upload. */
    private fun imageToJpeg(image: ImageProxy): ByteArray? {
        val buffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val scaled = if (bitmap.width > MAX_WIDTH) {
            val height = bitmap.height * MAX_WIDTH / bitmap.width
            Bitmap.createScaledBitmap(bitmap, MAX_WIDTH, height, true)
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return out.toByteArray()
    }

    /** Ask Gemini to write the spoken description of this photo. */
    private fun geminiDescribe(jpeg: ByteArray, key: String) {
        worker.execute {
            val text = try {
                requestGemini(jpeg, key)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (text.isNullOrBlank()) {
                    fallbackDescribe(jpeg)
                } else {
                    say(text.trim())
                }
            }
        }
    }

    private fun requestGemini(jpeg: ByteArray, key: String): String? {
        val base64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray()
                    .put(JSONObject().put("text", PROMPT))
                    .put(JSONObject().put("inline_data", JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", base64))))
            }))
        }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode != 200) return null
        val response = conn.inputStream.bufferedReader().readText()
        val parts = JSONObject(response)
            .optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            parts.optJSONObject(i)?.optString("text")?.let { sb.append(it) }
        }
        return sb.toString().ifBlank { null }
    }

    /** Offline fallback: ML Kit labels on the same photo, one plain sentence. */
    private fun fallbackDescribe(jpeg: ByteArray) {
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        if (bitmap == null) {
            say("I cannot make out the scene yet. Please try again.")
            return
        }
        val labeler = ImageLabeling.getClient(
            ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build()
        )
        labeler.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { labels ->
                val top = labels.sortedByDescending { it.confidence }
                    .take(3)
                    .map { it.text.lowercase(Locale.US) }
                say(buildSentence(top))
            }
            .addOnFailureListener {
                say("I cannot make out the scene yet. Please try again.")
            }
    }

    private fun buildSentence(labels: List<String>): String {
        return when {
            labels.isEmpty() ->
                "I cannot make out the scene yet. Please hold the camera steady and try again."
            labels.size == 1 ->
                "In front of you, I can see ${article(labels[0])} ${labels[0]}."
            else ->
                "In front of you, I can see ${labels.joinToString(", ")}."
        }
    }

    private fun article(word: String): String =
        if (word.firstOrNull()?.lowercaseChar() in listOf('a', 'e', 'i', 'o', 'u')) "an" else "a"

    private fun say(text: String) {
        descriptionText.text = text
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "scene")
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CAMERA &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else if (requestCode == REQUEST_CAMERA) {
            Toast.makeText(this, "The camera is needed to describe the scene.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        tts.shutdown()
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_CAMERA = 10
        private const val PREFS = "settings"
        private const val KEY_GEMINI = "gemini_key"
        private const val MODEL = "gemini-2.5-flash"
        private const val MAX_WIDTH = 1024
        private const val PROMPT =
            "You are describing a scene out loud to a person who cannot see it. " +
            "In two or three short, plain sentences, say what is in front of them. " +
            "Start with where they seem to be. Name the main things and any people. " +
            "Point out anything in their path. Use words like ahead, left, and right when you can tell. " +
            "Speak directly to them. Do not mention a photo or a camera."
    }
}
