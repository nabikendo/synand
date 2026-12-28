package io.github.nabikendo.synand.viewer

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import synand.core.findLinks
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** O que foi lido numa imagem da tela remota. [codes] são os QR Codes que não levam a um link. */
data class ScreenReading(val text: String, val links: List<String>, val codes: List<String>)

/** Lê textos, links e QR Codes. Tudo acontece neste aparelho: o modelo de leitura vem dentro do app. */
suspend fun readScreen(bitmap: Bitmap): ScreenReading {
    val codes = withContext(Dispatchers.Default) { readCodes(bitmap) }
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    val text = try {
        recognizer.process(InputImage.fromBitmap(bitmap, 0)).await().text
    } finally {
        recognizer.close()
    }
    val (links, others) = codes.partition { it.startsWith("http://", true) || it.startsWith("https://", true) }
    return ScreenReading(text, (links + findLinks(text)).distinct(), others)
}

private fun readCodes(bitmap: Bitmap): List<String> {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
    // Em tema escuro o código pode aparecer claro sobre escuro.
    return decode(source).ifEmpty { decode(source.invert()) }
}

private fun decode(source: LuminanceSource): List<String> =
    try {
        QRCodeMultiReader().decodeMultiple(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true))
            .mapNotNull { it.text?.takeIf(String::isNotBlank) }.distinct()
    } catch (_: NotFoundException) {
        emptyList()
    }

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { waiting ->
    addOnSuccessListener { waiting.resume(it) }
    addOnFailureListener { waiting.resumeWithException(it) }
    addOnCanceledListener { waiting.cancel() }
}
