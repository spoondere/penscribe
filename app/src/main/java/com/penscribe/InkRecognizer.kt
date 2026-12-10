package com.penscribe

import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext

/**
 * Wraps ML Kit Digital Ink Recognition: downloads the model for a language once,
 * then turns strokes into text entirely on the device.
 */
class InkRecognizer {

    private var languageTag: String? = null
    private var recognizer: DigitalInkRecognizer? = null

    var status: String = "Handwriting model not loaded"
        private set

    /** Called on the main thread whenever [status] changes. */
    var onStatusChanged: ((String) -> Unit)? = null

    val isReady: Boolean get() = recognizer != null

    /** Loads (and if needed downloads) the model for [tag]. Safe to call repeatedly. */
    fun prepare(tag: String) {
        if (tag == languageTag && (recognizer != null || status.startsWith("Downloading"))) return

        languageTag = tag
        recognizer?.close()
        recognizer = null

        val identifier = try {
            DigitalInkRecognitionModelIdentifier.fromLanguageTag(tag)
        } catch (e: MlKitException) {
            null
        }
        if (identifier == null) {
            setStatus("No handwriting model for \"$tag\"")
            languageTag = null
            return
        }

        val model = DigitalInkRecognitionModel.builder(identifier).build()
        setStatus("Downloading $tag model…")
        // Returns straight away if the model is already on the device.
        RemoteModelManager.getInstance()
            .download(model, DownloadConditions.Builder().build())
            .addOnSuccessListener {
                if (languageTag != tag) return@addOnSuccessListener
                recognizer = DigitalInkRecognition.getClient(
                    DigitalInkRecognizerOptions.builder(model).build()
                )
                setStatus("Ready · $tag")
            }
            .addOnFailureListener { e ->
                if (languageTag != tag) return@addOnFailureListener
                languageTag = null // allow a retry on the next prepare()
                setStatus("Model download failed: ${e.message ?: "check your connection"}")
            }
    }

    /**
     * Recognises [strokes]. [preContext] is the text just before the cursor, which helps
     * the model choose between look-alike words and decide on spacing.
     * [onResult] receives the best candidate, or null if nothing was recognised.
     */
    fun recognize(strokes: List<InkStroke>, preContext: String, onResult: (String?) -> Unit) {
        val client = recognizer
        if (client == null || strokes.isEmpty()) {
            onResult(null)
            return
        }

        val ink = Ink.builder()
        for (stroke in strokes) {
            val builder = Ink.Stroke.builder()
            for (p in stroke.points) builder.addPoint(Ink.Point.create(p.x, p.y, p.t))
            ink.addStroke(builder.build())
        }

        val context = RecognitionContext.builder()
            .setPreContext(preContext)
            .build()

        client.recognize(ink.build(), context)
            .addOnSuccessListener { result -> onResult(result.candidates.firstOrNull()?.text) }
            .addOnFailureListener { onResult(null) }
    }

    fun close() {
        recognizer?.close()
        recognizer = null
        languageTag = null
    }

    private fun setStatus(value: String) {
        status = value
        onStatusChanged?.invoke(value)
    }
}
