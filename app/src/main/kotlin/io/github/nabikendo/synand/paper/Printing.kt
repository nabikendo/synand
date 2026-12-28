package io.github.nabikendo.synand.paper

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.util.Log
import io.github.nabikendo.synand.R
import java.io.FileOutputStream
import kotlin.concurrent.thread

/** Um arquivo recebido para imprimir aqui. */
data class PrintRequest(val uri: Uri, val name: String, val mime: String)

fun isPrintable(mime: String) = mime == "application/pdf" || mime.startsWith("image/")

/** Abre a tela de impressão do Android, com as impressoras deste aparelho. [context] é uma tela aberta. */
fun print(context: Context, request: PrintRequest) {
    context.getSystemService(PrintManager::class.java)
        .print(request.name, FileAdapter(context.applicationContext, request), null)
}

/** PDF vai como está; imagem vira uma página, inteira e centralizada. */
private class FileAdapter(private val context: Context, private val request: PrintRequest) : PrintDocumentAdapter() {
    private var paper: PrintAttributes? = null

    override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
        val isPdf = request.mime == "application/pdf"
        paper = new
        val info = PrintDocumentInfo.Builder(request.name)
            .setContentType(if (isPdf) PrintDocumentInfo.CONTENT_TYPE_DOCUMENT else PrintDocumentInfo.CONTENT_TYPE_PHOTO)
            .setPageCount(if (isPdf) PrintDocumentInfo.PAGE_COUNT_UNKNOWN else 1)
            .build()
        callback.onLayoutFinished(info, old != new)
    }

    override fun onWrite(pages: Array<PageRange>, target: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
        val attributes = paper
        thread(name = "synand-impressao") {
            try {
                FileOutputStream(target.fileDescriptor).use { output ->
                    if (request.mime == "application/pdf") {
                        context.contentResolver.openInputStream(request.uri)!!.use { it.copyTo(output) }
                    } else {
                        writePicture(attributes!!, output)
                    }
                }
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                Log.w("Synand", "Não deu para preparar a impressão", e)
                callback.onWriteFailed(context.getString(R.string.print_failed, request.name))
            }
        }
    }

    private fun writePicture(attributes: PrintAttributes, output: FileOutputStream) {
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, request.uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > MAX_SIDE) decoder.setTargetSampleSize((longest + MAX_SIDE - 1) / MAX_SIDE)
        }
        val document = PrintedPdfDocument(context, attributes)
        try {
            val page = document.startPage(0)
            val area = RectF(page.info.contentRect)
            val scale = minOf(area.width() / picture.width, area.height() / picture.height)
            val width = picture.width * scale
            val height = picture.height * scale
            val left = area.left + (area.width() - width) / 2
            val top = area.top + (area.height() - height) / 2
            page.canvas.drawBitmap(picture, null, RectF(left, top, left + width, top + height), Paint(Paint.FILTER_BITMAP_FLAG))
            document.finishPage(page)
            document.writeTo(output)
        } finally {
            document.close()
        }
    }

    private companion object {
        const val MAX_SIDE = 3_000
    }
}
