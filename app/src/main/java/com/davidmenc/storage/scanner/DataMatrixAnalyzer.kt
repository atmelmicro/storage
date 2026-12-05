package com.davidmenc.storage.scanner

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bridges CameraX [ImageAnalysis] and static gallery images to ML Kit on-device
 * 2D Data Matrix scanning and [DataMatrixPartParser].
 */
class DataMatrixAnalyzer(
    private val onPartNumberFound: (DataMatrixParseResult) -> Unit,
    private val onUnrecognizedDataMatrix: (String) -> Unit = {},
    private val minFrameIntervalMs: Long = 100L,
) : ImageAnalysis.Analyzer, Closeable {

    private val scanner: BarcodeScanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_DATA_MATRIX)
            .build(),
    )
    private val paused = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    @Volatile
    private var lastProcessedMs: Long = 0L

    fun setPaused(isPaused: Boolean) {
        paused.set(isPaused)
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
        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

        scanner.process(inputImage)
            .addOnSuccessListener { barcodes ->
                if (closed.get() || paused.get() || barcodes.isEmpty()) return@addOnSuccessListener

                var unrecognizedPayload: String? = null
                for (barcode in barcodes) {
                    val payload = barcode.extractRawPayload() ?: continue
                    val parsed = DataMatrixPartParser.parse(payload)
                    if (parsed != null) {
                        paused.set(true)
                        onPartNumberFound(parsed)
                        return@addOnSuccessListener
                    } else if (unrecognizedPayload == null) {
                        unrecognizedPayload = payload
                    }
                }

                if (unrecognizedPayload != null) {
                    onUnrecognizedDataMatrix(unrecognizedPayload)
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    /**
     * Runs one-shot 2D Data Matrix decoding on a picked image [uri].
     */
    fun recognizeFromUri(
        context: Context,
        uri: Uri,
        onResult: (DataMatrixParseResult?, Boolean) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        if (closed.get()) return

        val inputImage = try {
            InputImage.fromFilePath(context, uri)
        } catch (e: IOException) {
            onError(e)
            return
        }

        scanner.process(inputImage)
            .addOnSuccessListener { barcodes ->
                if (closed.get()) return@addOnSuccessListener
                val sawDataMatrix = barcodes.isNotEmpty()
                val parsed = barcodes.firstNotNullOfOrNull { barcode ->
                    barcode.extractRawPayload()?.let(DataMatrixPartParser::parse)
                }
                onResult(parsed, sawDataMatrix)
            }
            .addOnFailureListener { error ->
                if (!closed.get()) {
                    onError(error)
                }
            }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            scanner.close()
        }
    }

    private fun Barcode.extractRawPayload(): String? {
        val bytes = rawBytes
        if (bytes != null && bytes.isNotEmpty()) {
            return String(bytes, Charsets.ISO_8859_1)
        }
        return rawValue
    }
}
