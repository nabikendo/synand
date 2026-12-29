package io.github.nabikendo.synand

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.host.screenSize
import io.github.nabikendo.synand.viewer.VideoDecoder
import io.github.nabikendo.synand.viewer.ViewerActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import synand.core.AppEntry
import synand.core.Caps
import synand.core.DeviceInfo
import synand.core.EndReason
import synand.core.Endpoint
import synand.core.Identity
import synand.core.Link
import synand.core.LinkClient
import synand.core.LinkServer
import synand.core.Message
import synand.core.Peer
import synand.core.RemoteButton
import synand.core.SessionAction
import synand.core.TouchAction
import synand.core.TrustPolicy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Testa os dois lados do app num Android de verdade, com um "outro aparelho" simulado pelo próprio teste. */
@RunWith(AndroidJUnit4::class)
class MirrorTest {
    private val graph = Device.context.graph
    private lateinit var control: ControlService
    private lateinit var pattern: Pattern
    private val links = mutableListOf<Link>()

    @Before
    fun prepare() {
        Device.shell("input keyevent KEYCODE_WAKEUP")
        Device.shell("wm dismiss-keyguard")
        // Equivale a tocar em "Iniciar" na pergunta do Android.
        Device.shell("appops set ${Device.context.packageName} PROJECT_MEDIA allow")
        // Aviso que o Android mostra na primeira vez que um app ocupa a tela inteira.
        Device.shell("settings put secure immersive_mode_confirmations confirmed")
        control = Device.enableControl()
        pattern = Pattern.show(control)
    }

    @After
    fun cleanUp() {
        links.forEach(Link::close)
        graph.preferences.setStyle(AppStyle.EXPRESSIVE)
        graph.peers.all.value.forEach { graph.peers.remove(it.fingerprint) }
        Device.waitFor("fim da sessão") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
        Device.automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
        if (::pattern.isInitialized) Pattern.hide(control, pattern)
    }

    private fun startMirror(): Pair<Link, TestInbox> {
        val phone = LinkClient(Identity.generate(), { DeviceInfo("Celular de teste", isTablet = false) })
        val link = phone.connect(
            listOf(Endpoint("127.0.0.1", graph.server.port)), graph.identity.fingerprint, 1, graph.pairingTokens.issue(),
        )
        links += link
        val inbox = TestInbox()
        link.start(inbox)
        link.send(Message.StartMirror(1280, 720))
        val state = inbox.next<Message.HostState> { !it.awaitingConsent }
        assertTrue("o controle deveria estar ligado", state.controlEnabled)
        return link to inbox
    }

    /** Um quadro completo e os que vierem logo depois: há decodificadores que só mostram um após receber outros. */
    private fun TestInbox.nextFrames(): List<Message.VideoFrame> {
        val frames = mutableListOf(next<Message.VideoFrame> { it.key })
        while (frames.size < 10) {
            val message = messages.poll(1, TimeUnit.SECONDS) ?: break
            if (message is Message.VideoFrame) frames += message
        }
        return frames
    }

    private fun decode(config: Message.VideoConfig, frames: List<Message.VideoFrame>): Bitmap {
        val thread = HandlerThread("teste").apply { start() }
        val handler = Handler(thread.looper)
        val shown = CountDownLatch(1)
        val texture = SurfaceTexture(false).apply {
            setDefaultBufferSize(config.width, config.height)
            setOnFrameAvailableListener({ shown.countDown() }, handler)
        }
        val surface = Surface(texture)
        val decoder = VideoDecoder(requestKeyFrame = {}, onFailure = { Log.e("SynandTest", "decodificador falhou") })
        try {
            decoder.configure(config)
            decoder.attach(surface)
            frames.forEach(decoder::submit)
            assertTrue("nenhuma imagem decodificada", shown.await(10, TimeUnit.SECONDS))
            val bitmap = Bitmap.createBitmap(config.width, config.height, Bitmap.Config.ARGB_8888)
            val copied = LinkedBlockingQueue<Int>()
            PixelCopy.request(surface, bitmap, { copied += it }, handler)
            assertEquals(PixelCopy.SUCCESS, copied.poll(10, TimeUnit.SECONDS))
            return bitmap
        } finally {
            decoder.release()
            thread.quitSafely()
        }
    }

    private fun openApp() {
        val intent = Device.context.packageManager.getLaunchIntentForPackage(Device.context.packageName)!!
        Device.context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(3_000)
    }

    private fun Link.touch(action: TouchAction, x: Double, y: Double, time: Long, pointer: Int = 0) =
        send(Message.Touch(action, pointer, (x * 65535).toInt(), (y * 65535).toInt(), time))

    private fun nextTouch(action: Int): Pattern.Touch {
        while (true) {
            val touch = pattern.touches.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("Toque $action não chegou")
            if (touch.action == action) return touch
        }
    }

    private fun assertAt(touch: Pattern.Touch, x: Double, y: Double) {
        val screen = screenSize(Device.context)
        val offX = abs(touch.x - x * screen.width)
        val offY = abs(touch.y - y * screen.height)
        assertTrue("toque em (${touch.x}, ${touch.y}), esperado (${x * screen.width}, ${y * screen.height})", offX <= 2 && offY <= 2)
    }

    @Test
    fun imagemChegaComAsCoresCertas() {
        val (_, inbox) = startMirror()
        val config = inbox.next<Message.VideoConfig>()
        assertNull(Pattern.mismatch(decode(config, inbox.nextFrames())))
    }

    @Test
    fun toqueArrastoEPincaCaemNoLugarCerto() {
        val (link, inbox) = startMirror()
        inbox.next<Message.VideoFrame>()

        link.touch(TouchAction.DOWN, 0.25, 0.75, 0)
        link.touch(TouchAction.UP, 0.25, 0.75, 60)
        assertAt(nextTouch(MotionEvent.ACTION_DOWN), 0.25, 0.75)
        nextTouch(MotionEvent.ACTION_UP)

        link.touch(TouchAction.DOWN, 0.2, 0.5, 1_000)
        for (step in 1..20) {
            Thread.sleep(10)
            link.touch(TouchAction.MOVE, 0.2 + step * 0.03, 0.5, 1_000L + step * 10)
        }
        link.touch(TouchAction.UP, 0.8, 0.5, 1_210)
        assertAt(nextTouch(MotionEvent.ACTION_DOWN), 0.2, 0.5)
        nextTouch(MotionEvent.ACTION_MOVE)
        assertAt(nextTouch(MotionEvent.ACTION_UP), 0.8, 0.5)

        link.touch(TouchAction.DOWN, 0.4, 0.5, 2_000, pointer = 0)
        link.touch(TouchAction.DOWN, 0.6, 0.5, 2_010, pointer = 1)
        link.touch(TouchAction.MOVE, 0.3, 0.5, 2_030, pointer = 0)
        link.touch(TouchAction.MOVE, 0.7, 0.5, 2_030, pointer = 1)
        link.touch(TouchAction.UP, 0.3, 0.5, 2_060, pointer = 0)
        link.touch(TouchAction.UP, 0.7, 0.5, 2_070, pointer = 1)
        assertEquals(2, nextTouch(MotionEvent.ACTION_POINTER_DOWN).pointers)
        nextTouch(MotionEvent.ACTION_POINTER_UP)
        nextTouch(MotionEvent.ACTION_UP)
    }

    @Test
    fun girarATelaRefazOVideoEOsToquesAcompanham() {
        // A tela inicial do Android não gira, e segura a rotação enquanto estiver por cima.
        openApp()
        val (link, inbox) = startMirror()
        val before = inbox.next<Message.VideoConfig>()
        inbox.next<Message.VideoFrame> { it.key }
        Device.automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
        val after = inbox.next<Message.VideoConfig>()
        assertTrue("a imagem deveria ter deitado", before.height > before.width && after.width > after.height)
        inbox.next<Message.VideoFrame> { it.key }
        Device.waitFor("padrão girado") { pattern.takeIf { it.width > it.height } }
        // Enquanto anima a rotação, o Android cobre a tela e descarta qualquer toque, até o de um dedo de verdade.
        Thread.sleep(3_000)

        link.touch(TouchAction.DOWN, 0.9, 0.1, 0)
        link.touch(TouchAction.UP, 0.9, 0.1, 50)
        assertAt(nextTouch(MotionEvent.ACTION_DOWN), 0.9, 0.1)
    }

    @Test
    fun telaParadaEntregaImagemNovaQuandoPedida() {
        val (link, inbox) = startMirror()
        inbox.nextFrames()
        inbox.messages.clear()
        link.send(Message.RequestKeyFrame)
        // Bem antes do quadro completo automático, que só vem a cada 10 segundos.
        inbox.next<Message.VideoFrame>(4_000) { it.key }
    }

    @Test
    fun encerrarLiberaTudoEPermiteOutraSessao() {
        val (link, _) = startMirror()
        link.end(EndReason.FINISHED)
        Device.waitFor("fim") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
        val (_, second) = startMirror()
        second.next<Message.VideoFrame> { it.key }
        Device.onMain { graph.host.stop() }
        assertEquals(EndReason.FINISHED, second.next<Message.End>().reason)
        assertTrue(second.closed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun escurecerNaoAfetaAImagemTransmitida() {
        val (link, inbox) = startMirror()
        val config = inbox.next<Message.VideoConfig>()
        inbox.nextFrames()
        fun brightness() = Device.shell("dumpsys display").lines().filter { "rightness" in it && "verride" in it }.joinToString("\n") { it.trim() }
        Log.i("SynandTest", "BRILHO ANTES\n" + brightness())
        link.send(Message.Dim(true))
        Thread.sleep(1_500)
        Log.i("SynandTest", "BRILHO REDUZIDO\n" + brightness())
        link.send(Message.RequestKeyFrame)
        assertNull(Pattern.mismatch(decode(config, inbox.nextFrames())))
        link.send(Message.Dim(false))
        Thread.sleep(500)
        Log.i("SynandTest", "BRILHO DEPOIS\n" + brightness())
    }

    @Test
    fun bloquearApagaATela() {
        val (link, inbox) = startMirror()
        inbox.next<Message.VideoFrame>()
        val power = Device.context.getSystemService(PowerManager::class.java)
        assertTrue("a tela deveria estar acesa", power.isInteractive)
        link.send(Message.Lock)
        Device.waitFor("tela apagada") { Unit.takeIf { !power.isInteractive } }
    }

    /** Tela de quem controla, ligada a um "tablet" falso que transmite o vídeo gravado do lado espelhado. */
    private class Viewer(val link: Link, val inbox: TestInbox, val picture: Rect) {
        fun tapPicture() = Device.shell("input tap ${picture.left + picture.width() / 4} ${picture.top + picture.height() / 4}")
    }

    private fun withViewer(shots: String, watchOnly: Boolean = false, block: Viewer.() -> Unit) {
        val (recording, recorded) = startMirror()
        val config = recorded.next<Message.VideoConfig>()
        val frames = recorded.nextFrames()
        recording.end(EndReason.FINISHED)
        Device.waitFor("fim") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
        Pattern.hide(control, pattern)

        val identity = Identity.generate()
        val inbox = TestInbox()
        val accepted = LinkedBlockingQueue<Link>()
        val trustAll = object : TrustPolicy {
            override fun isPaired(fingerprint: String) = fingerprint == graph.identity.fingerprint
            override fun redeemToken(token: ByteArray) = false
            override fun onAccepted(peer: Peer, justPaired: Boolean) = Unit
        }
        val server = LinkServer(identity, { DeviceInfo("Tablet de teste", isTablet = true, capabilities = Caps.ALL) }, trustAll, 0) { link ->
            link.start(inbox)
            accepted += link
        }
        server.start()
        graph.peers.save(Peer(identity.fingerprint, "Tablet de teste", "127.0.0.1", server.port))
        graph.peers.all.value.forEach { if (it.fingerprint != identity.fingerprint) graph.peers.remove(it.fingerprint) }
        openApp()
        Device.screenshot("$shots-1-inicio")

        Device.context.startActivity(
            ViewerActivity.intent(Device.context, identity.fingerprint, watchOnly)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val link = accepted.poll(15, TimeUnit.SECONDS) ?: throw AssertionError("a tela de controle não conectou")
        links += link
        inbox.next<Message.StartMirror>()
        link.send(Message.HostState(awaitingConsent = true, controlEnabled = true))
        Thread.sleep(1_000)
        Device.screenshot("$shots-2-aguardando-confirmacao")

        link.send(config)
        inbox.next<Message.RequestKeyFrame>()
        frames.forEach(link::send)
        val screen = screenSize(Device.context)
        val height = minOf(screen.height, screen.width * config.height / config.width)
        val width = height * config.width / config.height
        val left = (screen.width - width) / 2
        val top = (screen.height - height) / 2
        var problem: String? = null
        try {
            Device.waitFor("imagem na tela de controle", timeoutMs = 10_000) {
                problem = Pattern.mismatch(Device.screenshot("$shots-3-controlando"), left, top, width, height)
                Unit.takeIf { problem == null }
            }
        } catch (e: AssertionError) {
            throw AssertionError("${e.message} ($problem)")
        }

        Viewer(link, inbox, Rect(left, top, left + width, top + height)).block()

        Device.waitFor("sair da tela de controle") { Unit.takeIf { !graph.viewing.value } }
        assertTrue("o tipo do aparelho deveria vir da conexão", graph.peers.find(identity.fingerprint)!!.isTablet)
        graph.peers.remove(identity.fingerprint)
        server.close()
        pattern = Pattern.show(control)
    }

    @Test
    fun telaDeControleMostraAImagemEEnviaOsToques() = withViewer("expressivo") {
        tapPicture()
        val down = inbox.next<Message.Touch> { it.action == TouchAction.DOWN }
        assertTrue("toque enviado em ${down.x}, ${down.y}", abs(down.x - 16384) < 400 && abs(down.y - 16384) < 400)
        inbox.next<Message.Touch> { it.action == TouchAction.UP }
        Device.shell("input keyevent KEYCODE_BACK")
        assertEquals(RemoteButton.BACK, inbox.next<Message.Press>().button)

        link.end(EndReason.SCREEN_CAPTURE_STOPPED)
        Thread.sleep(1_000)
        Device.screenshot("expressivo-4-encerrado")
        Device.shell("input keyevent KEYCODE_BACK")
    }

    @Test
    fun cinemaMostraAImagemSemBotoesEOToqueTrazOsControles() = withViewer("cinema-video") {
        Device.tap("Mais opções")
        Device.tap("Imagem")
        Device.scrollTo("Modo cinema")
        Device.tap("Modo cinema")
        var problem: String? = "ainda não conferida"
        Device.waitFor("imagem livre no cinema") {
            problem = Pattern.mismatch(Device.capture(), picture.left, picture.top, picture.width(), picture.height())
            Unit.takeIf { problem == null && !Device.isShowing("Mais opções") && !Device.isShowing("Sair do modo cinema") }
        }
        Device.screenshot("cinema-video-4-livre")
        tapPicture()
        Device.waitFor("controles do cinema") { Unit.takeIf { Device.isShowing("Sair do modo cinema") } }
        Thread.sleep(800) // Os controles aparecem aos poucos.
        Device.screenshot("cinema-video-5-controles")
        assertTrue("o toque no cinema não pode ir para o outro aparelho", inbox.messages.none { it is Message.Touch })
        Device.shell("input keyevent KEYCODE_BACK")
        Device.waitFor("volta dos botões") { Unit.takeIf { Device.isShowing("Mais opções") } }
        link.end(EndReason.FINISHED)
    }

    @Test
    fun barraEscolhidaAbreAnotacaoAppsEMidia() {
        graph.preferences.setSessionBar(listOf(SessionAction.ANNOTATE, SessionAction.APPS, SessionAction.MEDIA, SessionAction.HOME))
        try {
            withViewer("ferramentas") {
                Device.tap("Anotar na imagem")
                Device.shell("input swipe ${picture.centerX() - 200} ${picture.centerY()} ${picture.centerX() + 200} ${picture.centerY()} 400")
                Device.screenshot("ferramentas-4-anotar")
                Device.tap("Cancelar")
                assertTrue("riscar não pode tocar no outro aparelho", inbox.messages.none { it is Message.Touch })

                Device.tap("Abrir app")
                inbox.next<Message.AppListRequest>()
                link.send(Message.AppList(listOf(AppEntry("com.exemplo.camera", "Câmera de teste"))))
                Device.screenshot("ferramentas-5-apps")
                Device.tap("Câmera de teste")
                assertEquals("com.exemplo.camera", inbox.next<Message.OpenApp>().packageName)

                Device.tap("Controles de mídia")
                assertTrue(inbox.next<Message.MediaWatch>().on)
                link.send(Message.MediaState(true, "Player", "Filme de teste", "", true, 5_000, 60_000, true))
                Device.tap("Pausar")
                inbox.next<Message.MediaCommand>()
                Device.screenshot("ferramentas-6-midia")
                Device.tap("Fechar")
                assertTrue(!inbox.next<Message.MediaWatch>().on)

                link.send(Message.Levels(40, 60))
                Device.tap("Mais opções")
                Device.screenshot("ferramentas-7-painel")
                Device.shell("input keyevent KEYCODE_BACK")
                Thread.sleep(1_000)
                assertTrue("voltar só fecha o painel", inbox.messages.none { it is Message.Press })
                Device.tap("Início")
                assertEquals(RemoteButton.HOME, inbox.next<Message.Press>().button)
                link.end(EndReason.FINISHED)
            }
        } finally {
            graph.preferences.setSessionBar(SessionAction.DEFAULT_BAR)
        }
    }

    @Test
    fun soVerSeguraOsToquesAteAPessoaVoltarATocar() {
        graph.preferences.setStyle(AppStyle.GLASS)
        withViewer("vidro", watchOnly = true) {
            tapPicture()
            Thread.sleep(1_000)
            val leaked = inbox.messages.filter { it is Message.Touch && it.action == TouchAction.DOWN }
            assertTrue("nenhum toque deveria chegar: $leaked", leaked.isEmpty())

            Device.tap("Voltar a tocar")
            tapPicture()
            inbox.next<Message.Touch> { it.action == TouchAction.DOWN }

            Device.tap("Mais opções")
            Device.screenshot("vidro-4-mais")
            Device.tap("Bloquear e sair")
            inbox.next<Message.Lock>()
            assertEquals(EndReason.FINISHED, inbox.next<Message.End>().reason)
        }
    }

    @Test
    fun gravarASessaoSalvaUmVideo() = withViewer("gravacao") {
        val started = System.currentTimeMillis() / 1000 - 1
        Device.tap("Mais opções")
        Device.tap("Guardar e enviar")
        Device.scrollTo("Gravar sessão")
        Device.tap("Gravar sessão")
        inbox.next<Message.Recording> { it.on }
        // Com a imagem parada, o vídeo ainda precisa durar o tempo da sessão.
        Thread.sleep(4_000)
        link.end(EndReason.SCREEN_CAPTURE_STOPPED)
        val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val resolver = Device.context.contentResolver
        val video = Device.waitFor("vídeo salvo") {
            resolver.query(
                videos, arrayOf(MediaStore.Video.Media._ID),
                "${MediaStore.Video.Media.DATE_ADDED} >= ? AND ${MediaStore.Video.Media.IS_PENDING} = 0", arrayOf("$started"), null,
            )?.use { if (it.moveToFirst()) ContentUris.withAppendedId(videos, it.getLong(0)) else null }
        }
        val duration = MediaMetadataRetriever().use {
            it.setDataSource(Device.context, video)
            it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        }
        resolver.delete(video, null, null)
        assertTrue("o vídeo tem $duration ms", duration > 2_500)
        Device.shell("input keyevent KEYCODE_BACK")
    }

    @Test
    fun trocarDeAparenciaValeNaHora() {
        Pattern.hide(control, pattern)
        openApp()
        Device.tap("Configurações")
        Device.screenshot("configuracoes-expressivo")
        Device.tap("Vidro")
        assertEquals(AppStyle.GLASS, graph.preferences.style.value)
        // No emulador o Vidro cai para o estilo opaco; em nenhum caso a tela pode ficar preta.
        assertNotBlack(Device.screenshot("configuracoes-vidro"), "configurações no Vidro")
        Device.shell("input keyevent KEYCODE_BACK")
        Device.waitFor("tela inicial") { Unit.takeIf { Device.isShowing("Conexões") } }
        Thread.sleep(1_000)
        assertNotBlack(Device.screenshot("inicio-vidro"), "tela inicial no Vidro")
        pattern = Pattern.show(control)
    }

    /** Quase tudo preto é o sintoma do desfoque sem GPU; tema escuro de verdade não é preto puro. */
    private fun assertNotBlack(bitmap: Bitmap, what: String) {
        var sampled = 0
        var black = 0
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                sampled++
                if (android.graphics.Color.red(pixel) < 12 &&
                    android.graphics.Color.green(pixel) < 12 &&
                    android.graphics.Color.blue(pixel) < 12
                ) {
                    black++
                }
                x += 16
            }
            y += 16
        }
        assertTrue("$what ficou preta: $black de $sampled pontos", black < sampled * 9 / 10)
    }

    @Test
    fun atualizacaoOfereceAtualizarOuMaisTardeSemInstalarSozinha() {
        Pattern.hide(control, pattern)
        // Semeia uma oferta guardada, como se a consulta ao GitHub já tivesse acontecido.
        val prefs = Device.context.getSharedPreferences("updates", android.content.Context.MODE_PRIVATE)
        prefs.edit()
            .putLong("last_check", System.currentTimeMillis())
            .putString("cached_version", "99.0.0")
            .putString("cached_notes", "Synand 99.0.0\n\nVersão de teste.\n\n## Também novo\n\n- **Perfil**: deste aparelho.")
            .putString(
                "cached_url",
                "https://github.com/nabikendo/synand/releases/download/v99.0.0/Synand-99.0.0.apk",
            )
            .putLong("cached_size", 123)
            .remove("dismissed_version")
            .commit()
        try {
            Device.onMain { graph.updater.check() }
            openApp()
            Device.waitFor("cartão de atualização") {
                Unit.takeIf { Device.isShowing("Synand 99.0.0 disponível") }
            }
            Device.screenshot("atualizacao-disponivel")
            Device.tap("Ver novidades")
            Device.waitFor("tela de novidades") {
                Unit.takeIf { Device.isShowing("Novidades da 99.0.0") && Device.isShowing("Também novo") && Device.isShowing("Atualizar") }
            }
            assertFalse("abrir as novidades não pode baixar nada", graph.updater.updates.value.downloading)
            Device.screenshot("novidades")
            Device.tap("Mais tarde")
            Device.waitFor("cartão some") {
                Unit.takeIf { !Device.isShowing("Synand 99.0.0 disponível") && !Device.isShowing("Novidades da 99.0.0") }
            }
            assertTrue(
                "o Mais tarde deveria ficar guardado",
                prefs.getString("dismissed_version", null) == "99.0.0",
            )
        } finally {
            prefs.edit().clear().commit()
            pattern = Pattern.show(control)
        }
    }
}
