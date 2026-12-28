package io.github.nabikendo.synand.paper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.tr
import java.io.File
import java.util.UUID

/** Páginas fotografadas, guardadas no cache só até virarem um PDF. */
class ScannedPages(context: Context) {
    private val folder = File(context.cacheDir, "scan")

    /** Joga fora o que sobrou de antes. */
    fun clear() {
        folder.deleteRecursively()
    }

    fun add(photo: Bitmap, degrees: Int): File {
        folder.mkdirs()
        val scale = minOf(1f, MAX_SIDE / maxOf(photo.width, photo.height))
        val turn = Matrix().apply {
            postScale(scale, scale)
            postRotate(degrees.toFloat())
        }
        val upright = Bitmap.createBitmap(photo, 0, 0, photo.width, photo.height, turn, true)
        return File(folder, "${UUID.randomUUID()}.jpg").also { file ->
            file.outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
    }

    /** Uma folha A4 por página, em pé ou deitada como a foto. */
    fun toPdf(pages: List<File>, name: String, blackAndWhite: Boolean): File {
        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, file ->
                val picture = BitmapFactory.decodeFile(file.path) ?: error(tr(R.string.pagina_ilegivel))
                val upright = picture.height >= picture.width
                val width = if (upright) A4_SHORT else A4_LONG
                val height = if (upright) A4_LONG else A4_SHORT
                val page = document.startPage(PdfDocument.PageInfo.Builder(width, height, index + 1).create())
                val scale = minOf(width.toFloat() / picture.width, height.toFloat() / picture.height)
                val left = (width - picture.width * scale) / 2
                val top = (height - picture.height * scale) / 2
                // O filtro entra na imagem: o PDF nem sempre o guarda quando vai junto do desenho.
                page.canvas.drawBitmap(
                    if (blackAndWhite) picture.toPaper() else picture, null,
                    RectF(left, top, left + picture.width * scale, top + picture.height * scale), Paint(Paint.FILTER_BITMAP_FLAG),
                )
                document.finishPage(page)
            }
            return File(folder, name).also { file -> file.outputStream().use(document::writeTo) }
        } finally {
            document.close()
        }
    }

    /** Tons de cinza com mais contraste: o papel clareia e a letra escurece. */
    private fun Bitmap.toPaper(): Bitmap {
        val contrast = 1.6f
        val shift = 128f * (1 - contrast) + 30f
        val filter = ColorMatrix().apply {
            setSaturation(0f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, shift,
                        0f, contrast, 0f, 0f, shift,
                        0f, 0f, contrast, 0f, shift,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
        }
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(result).drawBitmap(this, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(filter) })
        return result
    }

    private companion object {
        const val MAX_SIDE = 2_200f
        const val A4_SHORT = 595
        const val A4_LONG = 842
    }
}
