package io.github.nabikendo.synand.viewer

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.nabikendo.synand.R
import java.io.File
import kotlin.concurrent.thread

/** Guarda a imagem em Imagens/Synand e avisa. */
fun saveScreenshot(context: Context, bitmap: Bitmap) {
    thread(name = "synand-captura") {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Synand-${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Synand")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }
        Handler(Looper.getMainLooper()).post { Toast.makeText(context, R.string.screenshot_saved, Toast.LENGTH_SHORT).show() }
    }
}

/** Imagem da sessão pronta para arrastar até a outra tela ou outro app. */
fun dragImage(context: Context, bitmap: Bitmap): ClipData? = runCatching {
    val folder = File(context.cacheDir, "drag").apply { mkdirs() }
    // Só interessa a última: as de antes já foram entregues.
    folder.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach(File::delete)
    val file = File(folder, "Synand-${System.currentTimeMillis()}.jpg")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    ClipData.newUri(context.contentResolver, file.name, uri)
}.getOrNull()
