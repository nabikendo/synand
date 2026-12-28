package io.github.nabikendo.synand.host

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.view.Display
import android.view.Surface
import synand.core.Size

/** Tamanho da tela inteira na rotação atual: o mesmo sistema de coordenadas da captura e dos gestos. */
@Suppress("DEPRECATION") // As métricas de janela dependem de uma Activity; aqui só há serviços.
fun screenSize(context: Context): Size {
    val point = Point()
    context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(point)
    return Size(point.x, point.y)
}

/**
 * Liga a captura da tela a [surface]. Nasce desligada de propósito: o Android 13 só começa a copiar a tela numa
 * mudança que chegue depois de registrar a captura. Criada já ligada, às vezes nenhuma chega e a imagem nunca vem.
 */
fun MediaProjection.mirrorTo(surface: Surface, name: String, size: Size, density: Int, handler: Handler? = null): VirtualDisplay {
    val display = createVirtualDisplay(
        name, size.width, size.height, density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, handler,
    ) ?: error("Captura recusada")
    display.surface = surface
    return display
}

/** Pergunta do Android em que a pessoa escolhe um app para mostrar. Só existe do Android 14 em diante. */
fun oneAppRequest(context: Context): Intent {
    val manager = context.getSystemService(MediaProjectionManager::class.java)
    return if (Build.VERSION.SDK_INT >= 34) {
        manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice())
    } else {
        manager.createScreenCaptureIntent()
    }
}

/** Pergunta do Android para capturar a tela inteira. No Android 13 não há a opção de compartilhar um app só. */
fun wholeScreenRequest(context: Context): Intent {
    val manager = context.getSystemService(MediaProjectionManager::class.java)
    return if (Build.VERSION.SDK_INT >= 34) {
        manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
    } else {
        manager.createScreenCaptureIntent()
    }
}

/** Há uma tela do Synand à vista. Fora disso o Android não deixa o app abrir outra sozinho. */
fun isAppVisible(): Boolean {
    val info = ActivityManager.RunningAppProcessInfo()
    ActivityManager.getMyMemoryState(info)
    return info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
}
