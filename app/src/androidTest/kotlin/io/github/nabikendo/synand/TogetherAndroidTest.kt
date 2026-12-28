package io.github.nabikendo.synand

import android.app.NotificationManager
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.media.AudioManager
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.viewer.ViewerActivity
import io.github.nabikendo.synand.viewer.ViewerMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import synand.core.CameraAction
import synand.core.Caps
import synand.core.DeviceInfo
import synand.core.EndReason
import synand.core.Endpoint
import synand.core.FileState
import synand.core.Identity
import synand.core.InviteAnswer
import synand.core.InviteMode
import synand.core.Link
import synand.core.LinkClient
import synand.core.LinkServer
import synand.core.LookSchedule
import synand.core.Message
import synand.core.Peer
import synand.core.RemoteButton
import synand.core.TouchAction
import synand.core.TrustPolicy
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.Socket

/** O que chegou na 0.7.0: câmera, comandos, um só app, navegador, papel, Não Perturbe, papel de parede e protetor de tela. */
@RunWith(AndroidJUnit4::class)
class TogetherAndroidTest {
    private val context = Device.context
    private val graph = context.graph
    private val links = mutableListOf<Link>()
    private val servers = mutableListOf<LinkServer>()

    @Before
    fun prepare() {
        Device.shell("input keyevent KEYCODE_WAKEUP")
        Device.shell("wm dismiss-keyguard")
        Device.shell("appops set ${context.packageName} PROJECT_MEDIA allow")
        Device.shell("settings put secure immersive_mode_confirmations confirmed")
        Device.enableControl()
    }

    @After
    fun cleanUp() {
        links.forEach(Link::close)
        servers.forEach(LinkServer::close)
        Device.onMain { graph.web.stop() }
        graph.web.control.value = false
        graph.preferences.setFocusSync(false)
        graph.preferences.setLookSync(false)
        graph.look.setOn(false)
        graph.guestTokens.revoke()
        graph.peers.all.value.forEach { graph.peers.remove(it.fingerprint) }
        Device.waitFor("fim da sessão") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
        Device.shell("input keyevent KEYCODE_HOME")
    }

    private fun connect(identity: Identity = Identity.generate(), token: ByteArray? = graph.pairingTokens.issue()): Pair<Link, TestInbox> {
        val link = LinkClient(identity, { DeviceInfo(NAME, isTablet = false, capabilities = Caps.ALL) })
            .connect(listOf(Endpoint("127.0.0.1", graph.server.port)), graph.identity.fingerprint, 1, token)
        links += link
        return link to TestInbox().also(link::start)
    }

    /** Um aparelho simulado que este pode abrir. */
    private inner class Fake {
        val identity = Identity.generate()
        val inbox = TestInbox()

        init {
            val trustAll = object : TrustPolicy {
                override fun isPaired(fingerprint: String) = true
                override fun redeemToken(token: ByteArray) = false
                override fun onAccepted(peer: Peer, justPaired: Boolean) = Unit
            }
            val server = LinkServer(identity, { DeviceInfo(NAME, isTablet = false, capabilities = Caps.ALL) }, trustAll, 0) {
                links += it
                it.start(inbox)
            }
            server.start()
            servers += server
            graph.peers.save(Peer(identity.fingerprint, NAME, "127.0.0.1", server.port, capabilities = Caps.ALL))
        }

        fun reply(message: Message) = links.last { !it.isClosed }.send(message)
    }

    /**
     * Os botões já estão na leitura da tela antes de a janela aceitar toques, e um emulador ocupado leva segundos
     * nisso. Como uma pessoa faria, toca de novo se a pergunta continuar aberta.
     */
    private fun answer(label: String) {
        fun asking() = Device.shell("dumpsys window").lines().any { "mCurrentFocus" in it && "AskActivity" in it }
        Device.waitFor("janela da pergunta") { Unit.takeIf { asking() } }
        Device.waitFor("resposta aceita", 30_000) {
            if (!asking()) return@waitFor Unit
            if (Device.isShowing(label)) Device.tap(label)
            null
        }
    }

    private fun openApp() = context.startActivity(
        context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )

    @Test
    fun cameraSoAbreComPermissaoESoMostra() {
        val (link, inbox) = connect()
        link.send(Message.StartCamera(front = false))
        assertTrue(inbox.next<Message.HostState>().awaitingConsent)
        Device.waitFor("pergunta") { Unit.takeIf { Device.isShowing("$NAME quer usar a câmera deste aparelho") } }
        Device.screenshot("camera-pergunta")
        answer("Permitir")
        val state = inbox.next<Message.HostState> { !it.awaitingConsent }
        assertFalse("a câmera não aceita toques", state.controlEnabled)
        inbox.next<Message.VideoConfig>(30_000)
        inbox.next<Message.VideoFrame>(30_000) { it.key }
        link.send(Message.CameraControl(CameraAction.SWITCH))
        Thread.sleep(3_000)
        inbox.messages.clear()
        inbox.next<Message.VideoFrame>(30_000)
        link.end(EndReason.FINISHED)
        Device.waitFor("câmera desligada") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
    }

    @Test
    fun recusarACameraEncerraOPedido() {
        val (link, inbox) = connect()
        link.send(Message.StartCamera(front = false))
        answer("Recusar")
        assertEquals(EndReason.CONSENT_DENIED, inbox.next<Message.End>().reason)
        assertTrue(inbox.messages.none { it is Message.VideoConfig })
    }

    @Test
    fun convidadoNaoUsaOsRecursosNovos() {
        val (guest, inbox) = connect(token = graph.guestTokens.issue())
        graph.preferences.setLookSync(true)
        val version = graph.look.state.value.version
        guest.send(Message.StartCamera(front = false))
        guest.send(Message.StartRemote)
        guest.send(Message.Invite(InviteMode.SCAN))
        guest.send(Message.Look(LookSchedule.DEFAULT, picture(Color.RED), picture(Color.BLUE)))
        guest.send(Message.FileOffer(1, "x.pdf", 10, "application/pdf", print = true))
        assertEquals(FileState.REJECTED, inbox.next<Message.FileResult>().state)
        Thread.sleep(2_000)
        assertTrue("abriu para o convidado", graph.host.state.value is HostController.State.Idle)
        assertEquals("trocou o papel de parede", version, graph.look.state.value.version)
        assertNull(graph.inbox.incomingOffer.value)
        assertTrue(inbox.messages.none { it is Message.InviteReply || it is Message.HostState })
    }

    @Test
    fun soComandosFuncionaSemImagem() {
        val (link, inbox) = connect()
        link.send(Message.StartRemote)
        answer("Permitir")
        assertTrue(inbox.next<Message.HostState> { !it.awaitingConsent }.controlEnabled)
        val audio = context.getSystemService(AudioManager::class.java)
        link.send(Message.SetVolume(0))
        Device.waitFor("volume no mínimo") { Unit.takeIf { audio.getStreamVolume(AudioManager.STREAM_MUSIC) == audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) } }
        link.send(Message.SetVolume(100))
        Device.waitFor("volume no máximo") { Unit.takeIf { audio.getStreamVolume(AudioManager.STREAM_MUSIC) == audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) } }
        assertTrue("mandou imagem", inbox.messages.none { it is Message.VideoConfig || it is Message.VideoFrame })
    }

    @Test
    fun telaDeComandosMandaBotoes() {
        val fake = Fake()
        context.startActivity(
            ViewerActivity.intent(context, fake.identity.fingerprint, mode = ViewerMode.COMMANDS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        fake.inbox.next<Message.StartRemote>()
        fake.reply(Message.HostState(awaitingConsent = false, controlEnabled = true))
        Device.waitFor("tela de comandos") { Unit.takeIf { Device.isShowing("Comandos para $NAME") } }
        Device.screenshot("comandos")
        Device.tap(context.getString(R.string.home))
        assertEquals(RemoteButton.HOME, fake.inbox.next<Message.Press>().button)
        fake.reply(Message.End(EndReason.FINISHED))
        Device.waitFor("sair") { Unit.takeIf { !graph.viewing.value } }
    }

    @Test
    fun soUmAppNaoAceitaToques() {
        val (link, inbox) = connect()
        link.send(Message.StartMirror(1280, 720, singleApp = true))
        // Com a captura liberada, o Android pode pular a escolha; senão, a pergunta continua aberta e nada é mostrado.
        assertFalse("ofereceu toques", inbox.next<Message.HostState>().controlEnabled)
        val control = Device.enableControl()
        val pattern = Pattern.show(control)
        try {
            link.send(Message.Touch(TouchAction.DOWN, 0, 30_000, 30_000, 1))
            link.send(Message.Touch(TouchAction.UP, 0, 30_000, 30_000, 60))
            Thread.sleep(2_000)
            assertTrue("tocou na tela", pattern.touches.isEmpty())
        } finally {
            Pattern.hide(control, pattern)
        }
    }

    /** Pedido HTTP escrito à mão: o Android não deixa o app usar o cliente comum sem criptografia. */
    private fun http(socket: Socket, method: String, path: String, cookie: String = "", body: String = ""): Pair<Int, String> {
        val port = socket.port
        socket.getOutputStream().write(
            ("$method $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nCookie: $cookie\r\nContent-Length: ${body.length}\r\n\r\n$body").toByteArray(),
        )
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(socket.getInputStream().read().also { check(it >= 0) { "Fechou: $head" } }.toChar())
        return head.substring(9, 12).toInt() to head.toString()
    }

    @Test
    fun navegadorVeETocaSoComCodigo() {
        openApp()
        Device.tap(context.getString(R.string.settings))
        // A opção fica bem abaixo; os primeiros gestos são largos para não gastar o tempo da busca.
        repeat(3) { Device.shell("input swipe 500 1800 500 600 200") }
        Device.scrollTo("Ver pelo navegador")
        Device.tap("Ver pelo navegador")
        Device.scrollTo("Mostrar esta tela")
        Device.tap("Mostrar esta tela")
        val state = Device.waitFor("acesso aberto") { graph.web.state.value?.takeIf { it.address.isNotEmpty() } }
        Device.screenshot("navegador-aberto")
        val port = state.address.substringAfterLast(':').toInt()
        fun open() = Socket("127.0.0.1", port).apply { soTimeout = 15_000 }

        assertEquals(401, open().use { http(it, "GET", "/tela").first })
        val wrong = if (state.code == "000000") "111111" else "000000"
        assertEquals(403, open().use { http(it, "POST", "/entrar", body = wrong).first })
        val (status, head) = open().use { http(it, "POST", "/entrar", body = state.code) }
        assertEquals(204, status)
        val cookie = head.substringAfter("Set-Cookie: ").substringBefore(';')

        val control = Device.enableControl()
        val pattern = Pattern.show(control)
        try {
            open().use { socket ->
                assertEquals(200, http(socket, "GET", "/tela", cookie).first)
                val input = DataInputStream(socket.getInputStream())
                var last: Bitmap? = null
                Device.waitFor("padrão no navegador", 30_000) {
                    var size = 0
                    while (true) {
                        val line = buildString { while (true) { val c = input.read().toChar(); if (c == '\n') break; if (c != '\r') append(c) } }
                        if (line.startsWith("Content-Length: ")) size = line.substringAfter(": ").toInt()
                        if (line.isEmpty() && size > 0) break
                    }
                    val jpeg = ByteArray(size).also(input::readFully)
                    val image = BitmapFactory.decodeByteArray(jpeg, 0, size)
                    last = image
                    Unit.takeIf { Pattern.mismatch(image) == null }
                }
                Device.save("navegador", last!!)
            }
            fun click() = open().use { http(it, "POST", "/comando", cookie, "d 0 16384 16384 1\nu 0 16384 16384 60").first }
            assertEquals(204, click())
            Thread.sleep(1_000)
            assertTrue("tocou sem permissão", pattern.touches.isEmpty())
            graph.web.control.value = true
            assertEquals(204, click())
            val touch = Device.waitFor("toque do navegador") { pattern.touches.poll() }
            assertTrue("caiu em ${touch.x},${touch.y}", touch.x < pattern.width / 2f && touch.y < pattern.height / 2f)
        } finally {
            Pattern.hide(control, pattern)
        }
        Device.onMain { graph.web.stop() }
        assertTrue("continua aberto", runCatching { open().use { http(it, "GET", "/") } }.isFailure)
    }

    @Test
    fun arquivoParaImprimirAbreAImpressao() {
        val pdf = ByteArrayOutputStream().also { out ->
            PdfDocument().apply {
                finishPage(startPage(PdfDocument.PageInfo.Builder(200, 200, 1).create()))
                writeTo(out)
                close()
            }
        }.toByteArray()
        openApp()
        val (link, inbox) = connect()
        val name = "synand-impressao-${System.currentTimeMillis()}.pdf"
        link.send(Message.FileOffer(1, name, pdf.size.toLong(), "application/pdf", print = true))
        Device.waitFor("pergunta") { Unit.takeIf { Device.isShowing("$NAME quer imprimir por aqui") } }
        Device.tap("Aceitar")
        inbox.next<Message.FileResult> { it.state == FileState.ACCEPTED }
        link.send(Message.FileChunk(1, 0, pdf))
        assertEquals(FileState.DONE, inbox.next<Message.FileResult>().state)
        try {
            Device.waitFor("tela de impressão", 30_000) {
                Unit.takeIf { Device.automation.rootInActiveWindow?.packageName?.contains("printspooler") == true }
            }
            Device.screenshot("impressao")
        } finally {
            Device.shell("input keyevent KEYCODE_BACK")
            context.contentResolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(name))
        }
    }

    @Test
    fun escanearDevolveUmPdf() {
        val fake = Fake()
        val (link, inbox) = connect(fake.identity, token = null)
        link.send(Message.Invite(InviteMode.SCAN))
        assertEquals(InviteAnswer.OPENED, inbox.next<Message.InviteReply>().answer)
        // Quem pediu agora é o servidor simulado; a conexão do convite não recebe o arquivo.
        link.close()
        Device.scrollTo("Fotografar página")
        Device.waitFor("primeira página", 45_000) {
            if (Device.isShowing("Página 1")) return@waitFor Unit
            Device.tap("Fotografar página")
            Thread.sleep(3_000)
            null
        }
        // É o último item da página: rola até o fim, sem esperar que ele suba mais.
        repeat(3) { Device.shell("input swipe 500 1700 500 600 300") }
        Device.screenshot("escanear")
        Device.tap("Enviar PDF")
        val offer = fake.inbox.next<Message.FileOffer>(30_000)
        assertEquals("application/pdf", offer.mime)
        assertTrue(offer.name, offer.name.startsWith("Digitalizado") && offer.name.endsWith(".pdf"))
        fake.reply(Message.FileResult(offer.id, FileState.ACCEPTED, ""))
        assertEquals("%PDF", fake.inbox.next<Message.FileChunk>().data.decodeToString(0, 4))
        fake.reply(Message.FileAck(offer.id, offer.size))
        fake.reply(Message.FileResult(offer.id, FileState.DONE, ""))
        Device.waitFor("tela fechar") { Unit.takeIf { !Device.isShowing("Escanear") } }
    }

    @Test
    fun naoPerturbeAndaNosDoisSentidos() {
        val manager = context.getSystemService(NotificationManager::class.java)
        fun isOn() = manager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        Device.shell("cmd notification allow_dnd ${context.packageName}")
        Device.shell("cmd notification set_dnd off")
        try {
            Device.waitFor("acesso ao Não Perturbe") { Unit.takeIf { graph.focus.allowed && !isOn() } }
            val fake = Fake()
            val (link, _) = connect(fake.identity, token = null)
            link.send(Message.Focus(true))
            Thread.sleep(1_500)
            assertFalse("mudou com a opção desligada", isOn())

            graph.preferences.setFocusSync(true)
            link.send(Message.Focus(true))
            Device.waitFor("ligar") { Unit.takeIf { isOn() } }
            link.send(Message.Focus(false))
            Device.waitFor("desligar") { Unit.takeIf { !isOn() } }
            Thread.sleep(1_500)
            assertTrue("devolveu a mudança que recebeu", fake.inbox.messages.none { it is Message.Focus })

            Device.shell("cmd notification set_dnd priority")
            assertTrue(fake.inbox.next<Message.Focus>().on)
        } finally {
            Device.shell("cmd notification set_dnd off")
        }
    }

    private fun picture(color: Int): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.JPEG, 90, it)
    }.toByteArray()

    @Test
    fun papelDeParedeRecebidoSoComAOpcaoLigada() {
        val wallpapers = WallpaperManager.getInstance(context)
        val before = wallpapers.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
        val (link, _) = connect()
        val look = Message.Look(LookSchedule(6 * 60, 18 * 60), picture(Color.RED), picture(Color.BLUE))
        link.send(look)
        Thread.sleep(2_000)
        assertFalse("aceitou com a opção desligada", graph.look.state.value.on)

        graph.preferences.setLookSync(true)
        link.send(look)
        Device.waitFor("papel de parede novo", 30_000) { Unit.takeIf { wallpapers.getWallpaperId(WallpaperManager.FLAG_SYSTEM) != before } }
        val state = graph.look.state.value
        assertTrue(state.on)
        assertEquals(6 * 60, state.schedule.dayStart)
        Device.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(2_000)
        Device.screenshot("papel-de-parede")
    }

    @Test
    fun protetorDeTelaMostraORelogio() {
        val component = "${context.packageName}/${ClockDream::class.java.name}"
        val stayOn = Device.shell("settings get global stay_on_while_plugged_in").trim().toIntOrNull() ?: 0
        val timeout = Device.shell("settings get system screen_off_timeout").trim().toIntOrNull() ?: 60_000
        Device.shell("settings put secure screensaver_enabled 1")
        Device.shell("settings put secure screensaver_components $component")
        try {
            // Como na vida real: na tomada e sem uso até a tela dar o tempo. Sem carregador, o Android só apaga a tela.
            Device.shell("settings put secure screensaver_activate_on_sleep 1")
            Device.shell("dumpsys battery set ac 1")
            // O emulador vem configurado para nunca apagar a tela na tomada.
            Device.shell("settings put global stay_on_while_plugged_in 0")
            Device.shell("settings put system screen_off_timeout 10000")
            fun started() = "ClockDream" in Device.shell("dumpsys dreams").substringAfter("mCurrentDream", "")
            val opened = runCatching { Device.waitFor("protetor de tela", 40_000) { Unit.takeIf { started() } } }.isSuccess
            assertTrue("não abriu (tela ligada na tomada: $stayOn): ${Device.shell("dumpsys dreams")} ${Device.shell("dumpsys power").take(12_000)}", opened)
            // O fundo é preto; só há pixels claros se o relógio foi desenhado.
            val drawn = runCatching {
                Device.waitFor("relógio desenhado") {
                    val image = Device.capture()
                    val lit = (0 until image.width step 6).sumOf { x -> (0 until image.height step 6).count { y -> Color.luminance(image.getPixel(x, y)) > 0.3f } }
                    val black = Color.luminance(image.getPixel(image.width / 2, image.height / 10)) < 0.05f
                    Device.save("protetor", image)
                    Unit.takeIf { black && lit > 100 && started() }
                }
            }.isSuccess
            // O emulador simula um lugar escuro, e nele o Android 17 troca qualquer protetor pelo relógio de pouca luz dele.
            val replaced = "LowLightClock" in Device.shell("dumpsys dreams")
            if (!drawn && replaced) Log.w("SynandTest", "O Android trocou o protetor pelo relógio de pouca luz")
            assertTrue("o relógio não foi desenhado", drawn || replaced)
        } finally {
            Device.shell("settings put system screen_off_timeout $timeout")
            Device.shell("settings put global stay_on_while_plugged_in $stayOn")
            Device.shell("dumpsys battery reset")
            Device.shell("input keyevent KEYCODE_WAKEUP")
            Device.shell("input keyevent KEYCODE_HOME")
        }
    }

    private companion object {
        const val NAME = "Celular de teste"
    }
}
