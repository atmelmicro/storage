package com.davidmenc.storage.scanner

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bridges CameraX [ImageAnalysis] and static gallery images to ML Kit on-device OCR
 * and [CCodeExtractor].
 */
class LabelTextAnalyzer(
    private val onCandidateChanged: (String?) -> Unit,
    private val onCodeConfirmed: (ExtractionResult) -> Unit,
    private val minFrameIntervalMs: Long = 150L,
) : ImageAnalysis.Analyzer, Closeable {

    private val recognizer: TextRecognizer =
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val stabilityTracker = ScanStabilityTracker()
    private val paused = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    @Volatile
    private var lastProcessedMs: Long = 0L

    fun setPaused(isPaused: Boolean) {
        paused.set(isPaused)
        if (!isPaused) {
            synchronized(stabilityTracker) {
                stabilityTracker.reset()
            }
        }
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        if (closed.get() || paused.get()) {
            imageProxy.close()
            return
        }

        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastProcessedMs < minFrameIntervalMs) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        lastProcessedMs = nowMs
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val uprightWidth = if (rotationDegrees == 90 || rotationDegrees == 270) {
            imageProxy.height.toFloat()
        } else {
            imageProxy.width.toFloat()
        }
        val uprightHeight = if (rotationDegrees == 90 || rotationDegrees == 270) {
            imageProxy.width.toFloat()
        } else {
            imageProxy.height.toFloat()
        }

        // Generous region matching the viewfinder overlay to ignore neighboring labels.
        val roi = TextBounds(
            left = uprightWidth * 0.04f,
            top = uprightHeight * 0.14f,
            right = uprightWidth * 0.96f,
            bottom = uprightHeight * 0.76f,
        )

        val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                if (closed.get() || paused.get()) return@addOnSuccessListener

                val lines = visionText.toRecognizedLines()
                val extracted = CCodeExtractor.extract(lines, regionOfInterest = roi)
                onCandidateChanged(extracted?.code)

                val confirmedCode = synchronized(stabilityTracker) {
                    stabilityTracker.record(extracted?.code, SystemClock.elapsedRealtime())
                }

                if (confirmedCode != null && extracted != null) {
                    paused.set(true)
                    onCodeConfirmed(extracted)
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    /**
     * Runs one-shot OCR on a picked image [uri] without ROI cropping or multi-frame stability gating.
     */
    fun recognizeFromUri(
        context: Context,
        uri: Uri,
        onResult: (ExtractionResult?) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        if (closed.get()) return

        val inputImage = try {
            InputImage.fromFilePath(context, uri)
        } catch (e: IOException) {
            onError(e)
            return
        }

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                if (closed.get()) return@addOnSuccessListener
                val lines = visionText.toRecognizedLines()
                onResult(CCodeExtractor.extract(lines))
            }
            .addOnFailureListener { error ->
                if (!closed.get()) {
                    onError(error)
                }
            }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            recognizer.close()
        }
    }

    private fun Text.toRecognizedLines(): List<RecognizedLine> {
        return textBlocks.flatMap { block ->
            block.lines.map { line ->
                val box = line.boundingBox
                RecognizedLine(
                    text = line.text,
                    bounds = box?.let {
                        TextBounds(
                            left = it.left.toFloat(),
                            top = it.top.toFloat(),
                            right = it.right.toFloat(),
                            bottom = it.bottom.toFloat(),
                        )
                    },
                )
            }
        }
    }
}
