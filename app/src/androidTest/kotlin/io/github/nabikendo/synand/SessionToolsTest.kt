package io.github.nabikendo.synand

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.host.NotificationRelay
import io.github.nabikendo.synand.viewer.InkPoint
import io.github.nabikendo.synand.viewer.InkStroke
import io.github.nabikendo.synand.viewer.annotated
import io.github.nabikendo.synand.viewer.readScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import synand.core.DeviceInfo
import synand.core.Endpoint
import synand.core.Identity
import synand.core.Link
import synand.core.LinkClient
import synand.core.MediaAction
import synand.core.Message
import synand.core.NotificationSharing
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** O que chegou na 0.4.0: comandos rápidos, cursor, notificações, mídia, leitura da tela, anotação e troca de chaves. */
@RunWith(AndroidJUnit4::class)
class SessionToolsTest {
    private val graph = Device.context.graph
    private val phone = Identity.generate()
    private val links = mutableListOf<Link>()
    private val relay = NotificationRelay.component(Device.context).flattenToString()

    @Before
    fun prepare() {
        Device.shell("input keyevent KEYCODE_WAKEUP")
        Device.shell("wm dismiss-keyguard")
        Device.shell("appops set ${Device.context.packageName} PROJECT_MEDIA allow")
        Device.enableControl()
    }

    @After
    fun cleanUp() {
        links.forEach(Link::close)
        graph.preferences.setShareNotifications(false)
        Device.shell("cmd notification disallow_listener $relay")
        graph.guestTokens.revoke()
        graph.peers.all.value.forEach { graph.peers.remove(it.fingerprint) }
        Device.waitFor("fim da sessão") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
    }

    private fun connect(token: ByteArray?): Pair<Link, TestInbox> {
        val link = LinkClient(phone, { DeviceInfo("Celular de teste", isTablet = false) })
            .connect(listOf(Endpoint("127.0.0.1", graph.server.port)), graph.identity.fingerprint, 1, token)
        links += link
        val inbox = TestInbox()
        link.start(inbox)
        return link to inbox
    }

    private fun mirror(token: ByteArray = graph.pairingTokens.issue()): Pair<Link, TestInbox> {
        val (link, inbox) = connect(token)
        link.send(Message.StartMirror(1280, 720))
        inbox.next<Message.HostState> { !it.awaitingConsent }
        return link to inbox
    }

    private fun allowNotifications() {
        Device.shell("cmd notification allow_listener $relay")
        Device.waitFor("acesso às notificações") { Unit.takeIf { NotificationRelay.hasAccess(Device.context) } }
    }

    @Test
    fun comandosRapidosMudamOVolumeEAbremUmApp() {
        val (link, inbox) = mirror()
        inbox.next<Message.Levels>()
        val audio = Device.context.getSystemService(AudioManager::class.java)
        fun volume() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        link.send(Message.SetVolume(0))
        Device.waitFor("volume zerado") { Unit.takeIf { volume() == audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) } }
        link.send(Message.SetVolume(100))
        Device.waitFor("volume no máximo") { Unit.takeIf { volume() == audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) } }

        link.send(Message.AppListRequest)
        val apps = inbox.next<Message.AppList>().apps
        assertTrue("faltou o app Configurações em $apps", apps.any { it.packageName == SETTINGS })
        link.send(Message.OpenApp(SETTINGS))
        Device.waitFor("Configurações na tela") { Device.automation.rootInActiveWindow?.takeIf { it.packageName == SETTINGS } }
        Device.shell("input keyevent KEYCODE_HOME")
    }

    @Test
    fun cursorApareceNoLugarCertoESome() {
        val (link, _) = mirror()
        Device.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(1_500)
        fun center() = Device.screenshot("cursor-la").let { it.getPixel(it.width / 2, it.height / 4) }
        fun isCursor(color: Int) = abs(Color.red(color) - 0x67) < 20 && abs(Color.green(color) - 0x50) < 20 && abs(Color.blue(color) - 0xA4) < 20
        link.send(Message.Cursor(65535 / 2, 65535 / 4, visible = true))
        Device.waitFor("cursor na tela") { Unit.takeIf { isCursor(center()) } }
        link.send(Message.Cursor(0, 0, visible = false))
        Device.waitFor("cursor sumir") { Unit.takeIf { !isCursor(center()) } }
    }

    @Test
    fun notificacaoSoSaiComAcessoEOpcaoLigada() {
        val (link, inbox) = mirror()
        link.send(Message.NotificationWatch(true))
        assertEquals(NotificationSharing.OFF_THERE, inbox.next<Message.NotificationAccess>().state)
        graph.preferences.setShareNotifications(true)
        link.send(Message.NotificationWatch(true))
        assertEquals(NotificationSharing.NEEDS_PERMISSION, inbox.next<Message.NotificationAccess>().state)

        allowNotifications()
        link.send(Message.NotificationWatch(true))
        assertEquals(NotificationSharing.ON, inbox.next<Message.NotificationAccess>().state)
        // O Android liga o serviço um instante depois de liberar o acesso: repete até chegar.
        var tries = 0
        val posted = Device.waitFor("notificação do outro aparelho", 20_000) {
            Device.shell("cmd notification post -t Recado synand-${tries++} Ola")
            Thread.sleep(1_000)
            generateSequence { inbox.messages.poll() }.filterIsInstance<Message.NotificationPosted>().firstOrNull()
        }
        assertEquals("Recado", posted.title)
        assertEquals("Ola", posted.text)

        graph.preferences.setShareNotifications(false)
        Thread.sleep(500)
        inbox.messages.clear()
        Device.shell("cmd notification post -t Segredo synand-fim Ola")
        Thread.sleep(2_000)
        assertTrue("saiu com a opção desligada", inbox.messages.none { it is Message.NotificationPosted })
    }

    @Test
    fun convidadoNaoUsaOsRecursosNovos() {
        graph.preferences.setShareNotifications(true)
        val (guest, inbox) = mirror(graph.guestTokens.issue())
        listOf(Message.AppListRequest, Message.NotificationWatch(true), Message.MediaWatch(true)).forEach(guest::send)
        guest.send(Message.FileOffer(9, "x.txt", 1, "text/plain"))
        // A recusa do arquivo sai depois de todos os pedidos terem sido tratados.
        val seen = mutableListOf<Message>()
        while (seen.none { it is Message.FileResult }) {
            seen += inbox.messages.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("sem resposta ao convidado")
        }
        Thread.sleep(1_500)
        val leaked = (seen + inbox.messages).filter {
            it is Message.AppList || it is Message.NotificationAccess || it is Message.MediaState || it is Message.Levels
        }
        assertTrue("convidado recebeu $leaked", leaked.isEmpty())
    }

    @Test
    fun midiaMostraOQueTocaEAceitaBotoesDoPlayer() {
        allowNotifications()
        val pressed = LinkedBlockingQueue<String>()
        lateinit var player: MediaSession
        Device.onMain {
            player = MediaSession(Device.context, "teste").apply {
                setMetadata(
                    MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Filme de teste")
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, 60_000).build(),
                )
                setPlaybackState(
                    PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 1_000, 1f)
                        .setActions(PlaybackState.ACTION_SEEK_TO)
                        .addCustomAction("legenda", "Legenda", android.R.drawable.ic_menu_edit).build(),
                )
                setCallback(object : MediaSession.Callback() {
                    override fun onCustomAction(action: String, extras: Bundle?) {
                        pressed += action
                    }

                    override fun onSeekTo(position: Long) {
                        pressed += "ir para $position"
                    }
                })
                isActive = true
            }
        }
        try {
            val (link, inbox) = mirror()
            link.send(Message.MediaWatch(true))
            val state = inbox.next<Message.MediaState> { it.title == "Filme de teste" }
            assertTrue(state.playing && state.canSeek)
            assertEquals(60_000, state.durationMs)
            assertEquals(listOf("Legenda"), state.extras.map { it.label })
            link.send(Message.MediaCommand(MediaAction.EXTRA, extra = "legenda"))
            assertEquals("legenda", pressed.poll(5, TimeUnit.SECONDS))
            link.send(Message.MediaCommand(MediaAction.SEEK, 30_000))
            assertEquals("ir para 30000", pressed.poll(5, TimeUnit.SECONDS))
            link.send(Message.MediaCommand(MediaAction.EXTRA, extra = "inventada"))
            assertNull(pressed.poll(1, TimeUnit.SECONDS))
        } finally {
            Device.onMain { player.release() }
        }
    }

    @Test
    fun leTextoLinkEQrDaImagem() {
        val picture = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture).apply { drawColor(Color.WHITE) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 56f }
        canvas.drawText("Reserva confirmada", 80f, 200f, paint)
        canvas.drawText("www.exemplo.com", 80f, 320f, paint)
        val code = QRCodeWriter().encode("https://exemplo.org/qr?x=1", BarcodeFormat.QR_CODE, 500, 500)
        for (x in 0 until 500) for (y in 0 until 500) if (code[x, y]) picture.setPixel(290 + x, 900 + y, Color.BLACK)

        val reading = runBlocking { readScreen(picture) }
        assertTrue("texto lido: ${reading.text}", "Reserva confirmada" in reading.text)
        assertEquals(listOf("https://exemplo.org/qr?x=1", "https://www.exemplo.com"), reading.links)
        assertTrue(reading.codes.isEmpty())
    }

    @Test
    fun anotacaoSaiNaImagemComAPressaoDaCaneta() {
        val white = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        fun line(y: Float, pressure: Float) =
            InkStroke(listOf(InkPoint(0.1f, y, pressure), InkPoint(0.9f, y, pressure)), Color.RED)
        val picture = annotated(white, listOf(line(0.25f, 1f), line(0.75f, 0.1f)))
        fun thickness(center: Int) = (center - 30..center + 30).count { picture.getPixel(250, it) != Color.WHITE }
        assertTrue("forte ${thickness(125)}, fraco ${thickness(375)}", thickness(125) > thickness(375) && thickness(375) > 0)
        assertEquals("a imagem original não muda", Color.WHITE, white.getPixel(250, 125))
    }

    @Test
    fun trocarAsChavesTiraTodosEAceitaParearDeNovo() {
        val (_, inbox) = mirror()
        val before = graph.identity.fingerprint
        val port = graph.server.port
        runBlocking(Dispatchers.Main) { graph.changeKeys() }
        assertTrue("a sessão deveria terminar", inbox.closed.await(5, TimeUnit.SECONDS))
        assertNotEquals(before, graph.identity.fingerprint)
        assertTrue(graph.peers.all.value.isEmpty())
        try {
            connect(null)
            fail("quem estava pareado ainda entrou")
        } catch (_: IOException) {
            // Era o esperado.
        }
        try {
            LinkClient(phone, { DeviceInfo("Celular de teste", isTablet = false) })
                .connect(listOf(Endpoint("127.0.0.1", port)), before, 1)
            fail("a chave antiga ainda responde")
        } catch (_: IOException) {
            // Era o esperado.
        }
        connect(graph.pairingTokens.issue())
        Device.waitFor("novo pareamento") { graph.peers.find(phone.fingerprint) }
    }

    private companion object {
        val SETTINGS = "com.android.settings"
    }
}
