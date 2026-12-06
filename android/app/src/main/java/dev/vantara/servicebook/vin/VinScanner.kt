package dev.vantara.servicebook.vin

import android.annotation.SuppressLint
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Reads VINs from the camera with on-device text recognition (nothing leaves the phone).
 * A VIN is accepted once it has been read the same way twice in a row.
 */
class VinAnalyzer(private val onVin: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var last: String? = null
    private var busy = false
    private var done = false

    @SuppressLint("UnsafeOptInUsageError")
    @androidx.annotation.OptIn(markerClass = [ExperimentalGetImage::class])
    override fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null || busy || done) { proxy.close(); return }
        busy = true
        val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        recognizer.process(image)
            .addOnSuccessListener { text ->
                val found = text.textBlocks.flatMap { it.lines }.firstNotNullOfOrNull { findVin(it.text) }
                if (found != null) {
                    if (found == last && !done) { done = true; onVin(found) }
                    last = found
                }
            }
            .addOnCompleteListener { busy = false; proxy.close() }
    }

    fun close() = recognizer.close()

    companion object {
        private val VIN = Regex("[A-HJ-NPR-Z0-9]{17}")

        /** Pull a VIN out of a line of OCR text, fixing the usual O/0, I/1, Q/0 mix-ups. */
        fun findVin(line: String): String? {
            val squashed = line.uppercase().filter { it.isLetterOrDigit() }
            val fixed = squashed.map { when (it) { 'O', 'Q' -> '0'; 'I' -> '1'; else -> it } }.joinToString("")
            // Prefer something that starts like a Citroën VIN.
            val idx = listOf("VF7", "VR7").map { fixed.indexOf(it) }.filter { it >= 0 }.minOrNull()
            if (idx != null && fixed.length - idx >= 17) return serialDigits(fixed.substring(idx, idx + 17))
            return VIN.find(fixed)?.value
        }

        /**
         * On Citroën VINs the last six characters (the serial number) are always digits,
         * so letters read there are OCR mistakes: Z→2, S→5, B→8, G→6, T→7, D→0, A→4.
         */
        fun serialDigits(vin: String): String {
            if (vin.length != 17) return vin
            val serial = vin.substring(11).map {
                when (it) { 'Z' -> '2'; 'S' -> '5'; 'B' -> '8'; 'G' -> '6'; 'T' -> '7'; 'D' -> '0'; 'A' -> '4'; 'L' -> '1'; else -> it }
            }.joinToString("")
            return vin.substring(0, 11) + serial
        }
    }
}
