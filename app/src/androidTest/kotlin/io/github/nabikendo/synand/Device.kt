package io.github.nabikendo.synand

import android.app.UiAutomation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.host.screenSize
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import synand.core.Link
import synand.core.Message

/** Comandos usados pelos testes para preparar e observar o emulador. */
object Device {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context: Context = instrumentation.targetContext

    // Sem esta opção, o próprio teste desliga os serviços de Acessibilidade.
    val automation: UiAutomation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    /**
     * Liga a Acessibilidade do app. O fim do teste anterior forçou o encerramento do app, e o Android só religa o
     * serviço se a opção mudar. Num emulador recém-ligado e ocupado ele às vezes ignora a mudança, então repete.
     */
    fun enableControl(): ControlService {
        val service = "${context.packageName}/${ControlService::class.java.name}"
        repeat(4) { attempt ->
            ControlService.current.value?.let { return it }
            if (attempt > 0) Log.w("SynandTest", "A Acessibilidade não ligou; tentativa ${attempt + 1}")
            shell("settings delete secure enabled_accessibility_services")
            waitFor("serviço de Acessibilidade desligar") {
                shell("dumpsys accessibility").takeIf { dump -> dump.lines().none { "Enabled services" in it && service in it } }
            }
            Thread.sleep(500)
            shell("settings put secure enabled_accessibility_services $service")
            shell("settings put secure accessibility_enabled 1")
            poll(10_000) { ControlService.current.value }?.let { return it }
        }
        throw AssertionError("O serviço de Acessibilidade não ligou")
    }

    fun <T : Any> waitFor(what: String, timeoutMs: Long = 15_000, probe: () -> T?): T =
        poll(timeoutMs, probe) ?: throw AssertionError("Tempo esgotado esperando: $what. ${describeScreen()}")

    /** O que estava na tela quando a espera falhou: sem isso, o erro não diz se a culpa é do app ou do teste. */
    private fun describeScreen(): String = runCatching {
        // Telas protegidas não deixam capturar.
        automation.takeScreenshot()?.let { save("falha-${System.currentTimeMillis()}", it) }
        val root = freshRoot() ?: return@runCatching "Nenhuma janela ativa."
        val texts = mutableListOf<String>()
        fun collect(node: AccessibilityNodeInfo) {
            (node.text ?: node.contentDescription)?.let { texts += it.toString() }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::collect)
        }
        collect(root)
        "Na tela de ${root.packageName}: $texts"
    }.getOrElse { "Sem leitura da tela: $it" }

    /** Lê a tela de novo, sem a cópia guardada: ela pode ser de antes de o conteúdo aparecer e não se atualizar. */
    private fun freshRoot(): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
        return automation.rootInActiveWindow
    }

    private fun findOnScreen(label: String): AccessibilityNodeInfo? =
        automation.rootInActiveWindow?.let { find(it, label) } ?: freshRoot()?.let { find(it, label) }

    private fun <T : Any> poll(timeoutMs: Long, probe: () -> T?): T? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            probe()?.let { return it }
            Thread.sleep(50)
        }
        return null
    }

    fun onMain(action: () -> Unit) = instrumentation.runOnMainSync(action)

    /**
     * Toca no controle com este texto ou descrição, como uma pessoa faria. Espera ele ficar parado: uma janela que
     * cresce quando os dados chegam muda os botões de lugar, e o toque na primeira posição vista cairia fora.
     */
    fun tap(label: String) {
        var last: Rect? = null
        var since = 0L
        val bounds = waitFor("\"$label\" parado na tela") {
            val now = SystemClock.uptimeMillis()
            val seen = findOnScreen(label)?.let { node -> Rect().also(node::getBoundsInScreen) }?.takeUnless { it.isEmpty }
            if (seen != last) {
                last = seen
                since = now
            }
            seen?.takeIf { now - since >= 300 }
        }
        shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
        // Espera a animação assentar, para o próximo toque não cair num controle em movimento.
        Thread.sleep(1_000)
    }

    /** Toca só se o controle estiver parado na tela agora. Para janelas que podem estar fechando: não espera por ele. */
    fun tapIfShowing(label: String) {
        fun bounds() = freshRoot()?.let { find(it, label) }?.let { node -> Rect().also(node::getBoundsInScreen) }?.takeUnless { it.isEmpty }
        val seen = bounds() ?: return
        Thread.sleep(300)
        if (bounds() != seen) return
        shell("input tap ${seen.centerX()} ${seen.centerY()}")
        Thread.sleep(1_000)
    }

    /**
     * Rola o painel da sessão até o item ficar parado e longe da borda. Só achar o item não basta: ele já aparece
     * na busca quando ainda está abaixo do painel, e o toque cairia na barra.
     */
    fun scrollTo(label: String) {
        val screen = screenSize(context)
        var last: Rect? = null
        waitFor("\"$label\" ao alcance", timeoutMs = 30_000) {
            val bounds = findOnScreen(label)?.let { node -> Rect().also(node::getBoundsInScreen) }
            val reachable = bounds != null && !bounds.isEmpty && bounds.bottom < screen.height * 8 / 10
            if (reachable && bounds == last) return@waitFor bounds
            last = bounds
            if (!reachable) {
                shell("input swipe ${screen.width / 2} ${screen.height * 7 / 10} ${screen.width / 2} ${screen.height / 2} 300")
            }
            Thread.sleep(500)
            null
        }
    }

    fun isShowing(label: String) = findOnScreen(label) != null

    private fun find(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
        return (0 until node.childCount).firstNotNullOfOrNull { i -> node.getChild(i)?.let { find(it, label) } }
    }

    /** Só a imagem. Gravar o arquivo leva segundos no emulador, tempo demais para o que some sozinho. */
    fun capture(): Bitmap = automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)

    fun screenshot(name: String): Bitmap = capture().also { save(name, it) }

    fun save(name: String, bitmap: Bitmap) {
        val folder = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Cobre a tela com quatro cores conhecidas e anota os toques recebidos. */
class Pattern(context: Context) : View(context) {
    class Touch(val action: Int, val pointers: Int, val x: Float, val y: Float)

    val touches = LinkedBlockingQueue<Touch>()
    private val paint = Paint()

    override fun onDraw(canvas: Canvas) {
        val halfWidth = width / 2f
        val halfHeight = height / 2f
        COLORS.forEachIndexed { i, color ->
            paint.color = color
            val left = i % 2 * halfWidth
            val top = i / 2 * halfHeight
            canvas.drawRect(left, top, left + halfWidth, top + halfHeight, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        touches += Touch(event.actionMasked, event.pointerCount, event.rawX, event.rawY)
        return true
    }

    companion object {
        val COLORS = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE)

        fun show(service: ControlService): Pattern {
            lateinit var view: Pattern
            Device.onMain {
                view = Pattern(service)
                val flags = LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_NOT_FOCUSABLE
                val params = LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                    LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.OPAQUE,
                ).apply {
                    layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    setFitInsetsTypes(0)
                }
                service.getSystemService(WindowManager::class.java).addView(view, params)
            }
            Device.waitFor("padrão na tela") { view.takeIf { it.isLaidOut && it.width > 0 } }
            return view
        }

        fun hide(service: ControlService, view: Pattern) = Device.onMain {
            if (view.isAttachedToWindow) service.getSystemService(WindowManager::class.java).removeView(view)
        }

        /** Confere as quatro cores no centro de cada quadrante, com folga para as perdas do vídeo. */
        fun mismatch(bitmap: Bitmap, left: Int = 0, top: Int = 0, width: Int = bitmap.width, height: Int = bitmap.height): String? {
            COLORS.forEachIndexed { i, expected ->
                val x = left + width / 4 + i % 2 * width / 2
                val y = top + height / 4 + i / 2 * height / 2
                val actual = bitmap.getPixel(x, y)
                val far = listOf(Color.red(actual) - Color.red(expected), Color.green(actual) - Color.green(expected), Color.blue(actual) - Color.blue(expected))
                    .any { it !in -60..60 }
                if (far) return "quadrante $i em ($x,$y): #${Integer.toHexString(actual)}, esperado #${Integer.toHexString(expected)}"
            }
            return null
        }
    }
}

/** Guarda tudo o que chega por uma conexão. */
class TestInbox : Link.Listener {
    val messages = LinkedBlockingQueue<Message>()
    val closed = CountDownLatch(1)

    override fun onMessage(message: Message) {
        messages += message
    }

    override fun onClosed() = closed.countDown()

    /** Descarta mensagens até encontrar a procurada. */
    inline fun <reified T : Message> next(timeoutMs: Long = 15_000, matching: (T) -> Boolean = { true }): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val message = messages.poll(deadline - System.currentTimeMillis(), TimeUnit.MILLISECONDS)
                ?: throw AssertionError("Não chegou ${T::class.java.simpleName}")
            if (message is T && matching(message)) return message
        }
    }
}
