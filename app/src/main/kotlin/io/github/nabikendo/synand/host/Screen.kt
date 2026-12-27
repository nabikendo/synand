package io.github.nabikendo.synand.host

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.view.Display
import synand.core.Size

/** Tamanho da tela inteira na rotação atual: o mesmo sistema de coordenadas da captura e dos gestos. */
@Suppress("DEPRECATION") // As métricas de janela dependem de uma Activity; aqui só há serviços.
fun screenSize(context: Context): Size {
    val point = Point()
    context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(point)
    return Size(point.x, point.y)
}
