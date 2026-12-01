package com.anishkapaharia.scenedescription

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Scene Description for Visually Impaired Users.
 *
 * Recreation (2026) of an undergraduate project from GTU, 2017-18.
 * The original code is not kept. This follows the original design:
 * the camera looks at the scene, the app recognizes what is in it,
 * and one clear sentence is spoken aloud for the listener.
 *
 * A ranked list of results is built for a screen.
 * A person who is listening needs one sentence built for an ear.
 */
class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var previewView: PreviewView
    private lateinit var descriptionText: TextView
    private lateinit var tts: TextToSpeech

    @Volatile
    private var latestLabels: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        descriptionText = findViewById(R.id.descriptionText)
        tts = TextToSpeech(this, this)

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

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val labeler = ImageLabeling.getClient(
                ImageLabelerOptions.Builder()
                    .setConfidenceThreshold(0.6f)
                    .build()
            )

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(Executors.newSingleThreadExecutor()) { proxy ->
                labelFrame(labeler, proxy)
            }

            provider.unbindAll()
            provider.bindToLifecycle(
                this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
            )
        }, ContextCompat.getMainExecutor(this))
    }

    private fun labelFrame(
        labeler: com.google.mlkit.vision.label.ImageLabeler,
        proxy: ImageProxy
    ) {
        val mediaImage = proxy.image
        if (mediaImage == null) {
            proxy.close()
            return
        }
        val image = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
        labeler.process(image)
            .addOnSuccessListener { labels ->
                latestLabels = labels
                    .sortedByDescending { it.confidence }
                    .take(3)
                    .map { it.text.lowercase(Locale.US) }
            }
            .addOnCompleteListener { proxy.close() }
    }

    /** Build one spoken sentence from the top labels and say it aloud. */
    private fun describeScene() {
        val sentence = buildSentence(latestLabels)
        descriptionText.text = sentence
        tts.speak(sentence, TextToSpeech.QUEUE_FLUSH, null, "scene")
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
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_CAMERA = 10
    }
}
