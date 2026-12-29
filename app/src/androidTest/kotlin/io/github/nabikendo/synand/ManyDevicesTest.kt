package io.github.nabikendo.synand

import io.github.nabikendo.synand.host.ControlService
import synand.core.RemoteButton
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.viewer.SideBySideActivity
import io.github.nabikendo.synand.viewer.ViewerActivity
import io.github.nabikendo.synand.viewer.ViewerMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import synand.core.AccessEntry
import synand.core.Caps
import synand.core.DeviceInfo
import synand.core.EcoMode
import synand.core.EndReason
import synand.core.Endpoint
import synand.core.Identity
import synand.core.InviteAnswer
import synand.core.InviteMode
import synand.core.Link
import synand.core.LinkClient
import synand.core.LinkServer
import synand.core.Message
import synand.core.Peer
import synand.core.Route
import synand.core.SessionAction
import synand.core.SessionReport
import synand.core.TrustPolicy
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** O que chegou na 0.5.0: ajuda, só som, convite, passar a sessão, dois aparelhos lado a lado, economia e histórico. */
@RunWith(AndroidJUnit4::class)
class ManyDevicesTest {
    private val graph = Device.context.graph
    private val links = mutableListOf<Link>()
    private val servers = mutableListOf<LinkServer>()

    @Before
    fun prepare() {
        Device.shell("input keyevent KEYCODE_WAKEUP")
        Device.shell("wm dismiss-keyguard")
        Device.shell("appops set ${Device.context.packageName} PROJECT_MEDIA allow")
        Device.shell("settings put secure immersive_mode_confirmations confirmed")
        Device.enableControl()
    }

    @After
    fun cleanUp() {
        links.forEach(Link::close)
        servers.forEach(LinkServer::close)
        graph.preferences.setEco(EcoMode.AUTO)
        graph.preferences.setSessionBar(SessionAction.DEFAULT_BAR)
        graph.guestTokens.revoke()
        graph.peers.all.value.forEach { graph.peers.remove(it.fingerprint) }
        Device.waitFor("fim da sessão") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
        Device.shell("input keyevent KEYCODE_HOME")
    }

    private fun connect(identity: Identity, name: String, token: ByteArray? = graph.pairingTokens.issue()): Pair<Link, TestInbox> {
        val link = LinkClient(identity, { DeviceInfo(name, isTablet = false, capabilities = Caps.ALL) })
            .connect(listOf(Endpoint("127.0.0.1", graph.server.port)), graph.identity.fingerprint, 1, token)
        links += link
        return link to TestInbox().also(link::start)
    }

    /** Um aparelho simulado que este pode abrir. */
    private inner class Fake(name: String) {
        val identity = Identity.generate()
        val inbox = TestInbox()
        val accepted = LinkedBlockingQueue<Link>()

        init {
            val trustAll = object : TrustPolicy {
                override fun isPaired(fingerprint: String) = true
                override fun redeemToken(token: ByteArray) = false
                override fun onAccepted(peer: Peer, justPaired: Boolean) = Unit
            }
            val server = LinkServer(identity, { DeviceInfo(name, isTablet = false, capabilities = Caps.ALL) }, trustAll, 0) {
                links += it
                it.start(inbox)
                accepted += it
            }
            server.start()
            servers += server
            graph.peers.save(Peer(identity.fingerprint, name, "127.0.0.1", server.port, capabilities = Caps.ALL))
        }

        /** A conexão em que chegou a mensagem de abrir a sessão; as de consulta do cartão ficam de fora. */
        fun session(): Link = links.last { it.peer.fingerprint == graph.identity.fingerprint && it in accepted && !it.isClosed }
    }

    private fun openApp() = Device.context.startActivity(
        Device.context.packageManager.getLaunchIntentForPackage(Device.context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )

    @Test
    fun ajudaMostraOndeTocarESome() {
        val (link, inbox) = connect(Identity.generate(), "Celular de teste")
        link.send(Message.StartMirror(1280, 720))
        inbox.next<Message.HostState> { !it.awaitingConsent }
        Device.shell("input keyevent KEYCODE_HOME")
        Thread.sleep(1_500)
        val radius = 26 * Device.context.resources.displayMetrics.density
        fun isRing(image: Bitmap) = image.getPixel(image.width / 2 - radius.toInt(), image.height / 4).let { color -> abs(Color.red(color) - 0xB3) < 20 && abs(Color.green(color) - 0x26) < 20 && abs(Color.blue(color) - 0x1E) < 20 }
        link.send(Message.Highlight(65535 / 2, 65535 / 4))
        Device.save("ajuda-la", Device.waitFor("destaque na tela") { Device.capture().takeIf(::isRing) })
        Device.waitFor("destaque sumir") { Unit.takeIf { !isRing(Device.capture()) } }
    }

    @Test
    fun sessaoSoDeSomNaoMandaImagem() {
        val (link, inbox) = connect(Identity.generate(), "Celular de teste")
        link.send(Message.StartAudio)
        inbox.next<Message.HostState> { !it.awaitingConsent }
        // Sem a permissão de microfone no emulador, a resposta certa é o aviso.
        val state = inbox.next<Message.AudioState>()
        assertTrue("sem som e sem motivo", state.enabled || state.reason.isNotEmpty())
        Thread.sleep(1_500)
        assertTrue("mandou imagem", inbox.messages.none { it is Message.VideoConfig || it is Message.VideoFrame })
    }

    @Test
    fun sessaoPassaParaOutroAparelhoSemPerguntarDeNovo() {
        val second = Identity.generate()
        val stranger = Identity.generate()
        connect(second, "Tablet de teste").first.close()
        val (first, firstInbox) = connect(Identity.generate(), "Celular de teste")
        first.send(Message.StartMirror(1280, 720))
        firstInbox.next<Message.VideoConfig>()

        first.send(Message.HandOver(stranger.fingerprint))
        assertTrue("aceitou um aparelho desconhecido", !firstInbox.next<Message.HandOverReply>().ready)
        val (early, earlyInbox) = connect(second, "Tablet de teste", token = null)
        early.send(Message.StartMirror(1280, 720))
        assertTrue("entrou sem autorização", earlyInbox.next<Message.HostState>().awaitingConsent)
        early.end(EndReason.FINISHED)
        Device.waitFor("desistência") { Unit.takeIf { graph.host.audience.asking.value == null } }

        first.send(Message.HandOver(second.fingerprint))
        assertTrue(firstInbox.next<Message.HandOverReply>().ready)
        val (next, nextInbox) = connect(second, "Tablet de teste", token = null)
        next.send(Message.StartMirror(960, 540))
        assertTrue("perguntou de novo", !nextInbox.next<Message.HostState>().awaitingConsent)
        val config = nextInbox.next<Message.VideoConfig>()
        assertTrue("imagem de ${config.width}x${config.height}", maxOf(config.width, config.height) <= 960)
        nextInbox.next<Message.VideoFrame> { it.key }
        assertEquals(EndReason.FINISHED, firstInbox.next<Message.End>().reason)
        assertEquals("Tablet de teste", (graph.host.state.value as HostController.State.Mirroring).peerName)
    }

    private fun answer(label: String) {
        Device.waitFor("pergunta") { graph.host.audience.asking.value }
        Device.waitFor("resposta aceita", 30_000) {
            if (graph.host.audience.asking.value == null) return@waitFor Unit
            Device.tapIfShowing(label)
            null
        }
    }

    @Test
    fun outrosAssistemComConfirmacaoESemControlar() {
        val control = Device.enableControl()
        val (first, firstInbox) = connect(Identity.generate(), "Celular de teste")
        first.send(Message.StartMirror(1280, 720))
        firstInbox.next<Message.VideoConfig>()
        firstInbox.next<Message.VideoFrame> { it.key }

        val second = Identity.generate()
        val (watcher, watcherInbox) = connect(second, "Tablet de teste")
        watcher.send(Message.StartMirror(960, 540))
        assertTrue("não perguntou", watcherInbox.next<Message.HostState>().awaitingConsent)
        Device.waitFor("pergunta na tela") { Unit.takeIf { Device.isShowing("Permitir") } }
        Device.screenshot("assistir-pergunta")
        assertTrue("mandou imagem antes da resposta", watcherInbox.messages.none { it is Message.VideoConfig || it is Message.VideoFrame })

        // Outro pedido com a pergunta aberta não passa na frente.
        val (third, thirdInbox) = connect(Identity.generate(), "Outro tablet")
        third.send(Message.StartMirror(960, 540))
        assertEquals(EndReason.BUSY, thirdInbox.next<Message.End>().reason)

        answer("Permitir")
        val state = watcherInbox.next<Message.HostState>()
        assertTrue("$state", !state.awaitingConsent && !state.controlEnabled)
        assertEquals("Celular de teste", watcherInbox.next<Message.Feature> { it.kind == "spectator" }.text)
        watcherInbox.next<Message.VideoConfig>()
        watcherInbox.next<Message.VideoFrame> { it.key }
        assertEquals("Tablet de teste", firstInbox.next<Message.Feature> { it.kind == "audience" }.text)

        // Quem assiste não toca nem liga o som; quem controla continua no comando.
        openApp()
        Device.waitFor("app aberto") { Unit.takeIf { Device.isShowing("Tablet de teste também está vendo") } }
        Device.screenshot("assistir-cartao")
        watcher.send(Message.Press(RemoteButton.HOME))
        watcher.send(Message.SetAudio(true))
        assertTrue(!watcherInbox.next<Message.AudioState>().enabled)
        Thread.sleep(1_000)
        assertTrue("obedeceu a quem só assiste", Device.isShowing("Tablet de teste também está vendo"))

        // Uma queda curta não pergunta de novo.
        watcher.close()
        Device.waitFor("queda") { Unit.takeIf { graph.host.audience.members.value.isEmpty() } }
        val (back, backInbox) = connect(second, "Tablet de teste", token = null)
        back.send(Message.Feature("resume", 960, 540))
        assertEquals(1L, backInbox.next<Message.Feature> { it.kind == "resume-result" }.b)
        backInbox.next<Message.VideoFrame> { it.key }

        // Tirado por quem está com o aparelho, não volta sozinho.
        Device.waitFor("cartão") { Unit.takeIf { Device.isShowing("Tirar Tablet de teste") } }
        Device.tap("Tirar Tablet de teste")
        assertEquals(EndReason.FINISHED, backInbox.next<Message.End>().reason)
        val (again, againInbox) = connect(second, "Tablet de teste", token = null)
        again.send(Message.Feature("resume", 960, 540))
        assertEquals(0L, againInbox.next<Message.Feature> { it.kind == "resume-result" }.b)

        // A sessão de quem controla seguiu inteira.
        first.send(Message.Press(RemoteButton.HOME))
        Device.waitFor("início do Android") { Unit.takeIf { !Device.isShowing("Tirar Tablet de teste") } }
        assertTrue(control === ControlService.current.value)
        assertTrue(graph.host.state.value is HostController.State.Mirroring)
    }

    @Test
    fun recusadoNaoAssisteEOFimValeParaTodos() {
        Device.enableControl()
        val (first, firstInbox) = connect(Identity.generate(), "Celular de teste")
        first.send(Message.StartMirror(1280, 720))
        firstInbox.next<Message.VideoFrame> { it.key }
        val identity = Identity.generate()
        val (refused, refusedInbox) = connect(identity, "Tablet de teste")
        refused.send(Message.StartMirror(960, 540))
        answer("Recusar")
        assertEquals(EndReason.CONSENT_DENIED, refusedInbox.next<Message.End>().reason)
        assertTrue("mandou imagem", refusedInbox.messages.none { it is Message.VideoFrame })

        val (watcher, watcherInbox) = connect(identity, "Tablet de teste", token = null)
        watcher.send(Message.StartMirror(960, 540))
        answer("Permitir")
        watcherInbox.next<Message.VideoFrame> { it.key }
        first.end(EndReason.FINISHED)
        assertEquals(EndReason.FINISHED, watcherInbox.next<Message.End>().reason)
        Device.waitFor("fim da sessão") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
        assertTrue(graph.host.audience.members.value.isEmpty())
    }

    @Test
    fun conviteAbreATelaDeQuemPediuENuncaDeConvidado() {
        val fake = Fake("Celular de teste")
        val (link, inbox) = connect(fake.identity, "Celular de teste", token = null)
        // Convite de quem não está pareado aqui para continuar uma sessão.
        link.send(Message.Invite(InviteMode.CONTINUE, Identity.generate().fingerprint))
        assertEquals(InviteAnswer.UNKNOWN_DEVICE, inbox.next<Message.InviteReply>().answer)

        val (guest, guestInbox) = connect(Identity.generate(), "Convidado", graph.guestTokens.issue())
        guest.send(Message.Invite(InviteMode.WATCH))
        Thread.sleep(2_000)
        assertTrue("respondeu ao convidado", guestInbox.messages.none { it is Message.InviteReply })
        assertTrue("abriu para o convidado", !graph.viewing.value)

        link.send(Message.Invite(InviteMode.WATCH))
        assertEquals(InviteAnswer.OPENED, inbox.next<Message.InviteReply>().answer)
        fake.inbox.next<Message.StartMirror>()
        fake.session().end(EndReason.FINISHED)
        Device.waitFor("sair da sessão") { Unit.takeIf { !graph.viewing.value } }
    }

    @Test
    fun ouvirSoOSomDoOutroAparelho() {
        val fake = Fake("Celular de teste")
        Device.context.startActivity(
            ViewerActivity.intent(Device.context, fake.identity.fingerprint, mode = ViewerMode.SPEAKER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        fake.inbox.next<Message.StartAudio>()
        fake.session().send(Message.HostState(awaitingConsent = false, controlEnabled = true))
        fake.session().send(Message.AudioState(true, ""))
        Device.waitFor("tela de som") { Unit.takeIf { Device.isShowing("Tocando aqui o som de Celular de teste") } }
        Device.screenshot("som-daqui")
        Device.tap("Encerrar")
        assertEquals(EndReason.FINISHED, fake.inbox.next<Message.End>().reason)
    }

    @Test
    fun doisAparelhosLadoALadoCadaUmComASuaSessao() {
        val first = Fake("Celular de teste")
        val second = Fake("Tablet de teste")
        Device.context.startActivity(
            SideBySideActivity.intent(Device.context, first.identity.fingerprint, second.identity.fingerprint)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        listOf(first, second).forEach {
            it.inbox.next<Message.StartMirror>()
            it.session().send(Message.HostState(awaitingConsent = true, controlEnabled = true))
        }
        Device.waitFor("os dois na tela") {
            Unit.takeIf { Device.isShowing("Confirme em Celular de teste") && Device.isShowing("Confirme em Tablet de teste") }
        }
        Device.screenshot("lado-a-lado")
        first.session().end(EndReason.FINISHED)
        Device.waitFor("um sair e o outro ficar") {
            Unit.takeIf { !Device.isShowing("Confirme em Celular de teste") && Device.isShowing("Confirme em Tablet de teste") }
        }
        assertTrue("o segundo caiu junto", graph.viewing.value)
        second.session().end(EndReason.FINISHED)
        Device.waitFor("tudo encerrado") { Unit.takeIf { !graph.viewing.value } }
    }

    @Test
    fun economiaReduzQuadrosETamanho() {
        val (link, inbox) = connect(Identity.generate(), "Celular de teste")
        link.send(Message.StartMirror(1920, 1080))
        inbox.next<Message.VideoConfig>()
        link.send(Message.Quality(1_000, 640, 360, maxFps = 10))
        val config = inbox.next<Message.VideoConfig> { maxOf(it.width, it.height) <= 640 }
        assertTrue(config.width > 0)
        inbox.next<Message.VideoFrame> { it.key }
        // Tela em movimento, para o limite de quadros valer. Deslizar no início do Android abriria os painéis dele,
        // que ficariam por cima do teste seguinte.
        val control = Device.enableControl()
        val pattern = Pattern.show(control)
        val frames = try {
            inbox.messages.clear()
            val end = System.currentTimeMillis() + 3_000
            var step = 0
            while (System.currentTimeMillis() < end) {
                Device.onMain { pattern.translationX = (step++ % 20) * 10f }
                Thread.sleep(25)
            }
            inbox.messages.count { it is Message.VideoFrame }
        } finally {
            Pattern.hide(control, pattern)
        }
        assertTrue("$frames quadros em 3 s", frames in 1..45)
    }

    @Test
    fun historicoETelasNovasAparecem() {
        val now = System.currentTimeMillis()
        val wave = List(40) { 35 + it % 7 * 9 + if (it == 28) 140 else 0 }
        graph.accessLog.saveReport(
            SessionReport("Tablet da sala", now - 1_900_000, now - 100_000, Route.WIFI, wave, 65, 210, 734_003_200, 6, 4),
        )
        graph.accessLog.saveReport(SessionReport("Celular", now - 90_000, now, Route.CABLE, List(20) { 9 + it % 3 }, 10, 12, 80_000_000, null, 1))
        val peer = Fake("Tablet da sala")
        openApp()
        Device.waitFor("tela inicial") { Unit.takeIf { Device.isShowing("Tablet da sala") } }
        Thread.sleep(1_500)
        Device.screenshot("inicio-0.5.0")
        // O contato é o mesmo do cartão: só confere que ele aceita consulta sem abrir sessão.
        assertNotNull(graph.peers.find(peer.identity.fingerprint))

        Device.tap("Histórico")
        Device.waitFor("histórico") { Unit.takeIf { Device.isShowing("Pelo cabo") || Device.isShowing("Histórico das conexões") } }
        Device.screenshot("historico")
        Device.shell("input keyevent KEYCODE_BACK")
        Thread.sleep(1_000)
        Device.tap("Parear")
        Device.screenshot("parear")
        Device.tap("Mostrar código")
        // A tela do código bloqueia capturas de propósito: aqui basta ela abrir.
        Device.waitFor("tela do código") {
            Unit.takeIf { Device.isShowing(Device.context.getString(R.string.qr_code)) || Device.isShowing(Device.context.getString(R.string.direct_use)) }
        }
        graph.accessLog.clear()
        assertTrue(graph.accessLog.reports.value.isEmpty())
    }

    /** O cartão mostra só o principal; o resto está a um toque, no aparelho ou na aba Recursos. */
    @Test
    fun recursosFicamForaDaTelaInicial() {
        Fake("Tablet da sala")
        openApp()
        Device.waitFor("cartão") { Unit.takeIf { Device.isShowing("Tablet da sala") && Device.isShowing("Controlar") && Device.isShowing("Só ver") } }
        assertTrue("a tela inicial ainda mostra o touchpad", !Device.isShowing("Touchpad"))
        Device.screenshot("inicio-simples")
        Device.tap("Mais opções")
        Device.waitFor("opções do aparelho") { Unit.takeIf { Device.isShowing("Touchpad") } }
        Device.screenshot("opcoes-do-aparelho")
        Device.scrollTo("Apelido")
        Device.tap("Apelido")
        Device.waitFor("janela do nome") { Unit.takeIf { Device.isShowing("Salvar") } }
        Device.tap("Cancelar")

        Device.tap("Recursos")
        Device.waitFor("aba Recursos") { Unit.takeIf { Device.isShowing("Gaveta da casa") } }
        Device.screenshot("recursos")
        Device.scrollTo("Sua rede")
        Device.tap("Sua rede")
        Device.waitFor("página da rede") { Unit.takeIf { Device.isShowing("Diagnóstico do Wi-Fi") } }
        Device.shell("input keyevent KEYCODE_BACK")
        // Volta para a aba de onde saiu, e não para o início.
        Device.waitFor("volta à aba") { Unit.takeIf { Device.isShowing("Compatibilidade") || Device.isShowing("Diagnóstico") } }
    }

    @Test
    fun perfilMostraUsoETrocaONome() {
        val now = System.currentTimeMillis()
        graph.accessLog.clear()
        graph.accessLog.add(AccessEntry("Tablet da sala", now - 90 * 60_000, now, hosting = false))
        graph.preferences.setDeviceName("Celular da Ana")
        try {
            assertEquals("Celular da Ana", graph.deviceName())
            // O nome escolhido é o que o outro aparelho recebe.
            assertEquals("Celular da Ana", connect(Identity.generate(), "Celular de teste").first.peer.name)
            openApp()
            Device.tap("Perfil")
            Device.waitFor("perfil") { Unit.takeIf { Device.isShowing("Celular da Ana") && Device.isShowing("Sua semana") } }
            Device.screenshot("perfil")
            Device.tap("Trocar o nome deste aparelho")
            Device.waitFor("janela do nome") { Unit.takeIf { Device.isShowing("Salvar") } }
            Device.tap("Cancelar")
            Device.tap("Parear")
            Device.tap("Mostrar código")
            Device.waitFor("tela do código") {
                Unit.takeIf { Device.isShowing(Device.context.getString(R.string.qr_code)) || Device.isShowing(Device.context.getString(R.string.direct_use)) }
            }
            Device.shell("input keyevent KEYCODE_BACK")
            Device.waitFor("volta ao perfil") { Unit.takeIf { Device.isShowing("Sua semana") } }
        } finally {
            graph.preferences.setDeviceName("")
            graph.accessLog.clear()
        }
        assertEquals(graph.androidName(), graph.deviceName())
        assertEquals(0L, graph.accessLog.usage.value.totalMs)
    }

    @Test
    fun aparelhoRemovidoSaiDoDiscoNaHora() {
        val id = Identity.generate().fingerprint
        val file = File(Device.context.dataDir, "shared_prefs/peers.xml")
        graph.peers.save(Peer(id, "Celular", "192.168.1.20", 5000))
        Device.waitFor("aparelho guardado") { Unit.takeIf { file.exists() && id in file.readText() } }
        graph.peers.remove(id)
        // Sem esperar: se o app fechasse agora, é este arquivo que ele leria ao voltar.
        assertFalse("o aparelho removido continua guardado", id in file.readText())
    }

    @Test
    fun caminhosProvisoriosNaoSubstituemOEnderecoDoWifi() {
        val id = Identity.generate().fingerprint
        graph.peers.save(Peer(id, "Celular", "192.168.1.20", 5000))
        graph.peers.refresh(Peer(id, "Celular", "192.168.49.7", 6000))
        assertEquals("192.168.1.20", graph.peers.find(id)!!.host)
        graph.peers.refresh(Peer(id, "Celular", "192.168.1.33", 7000))
        assertEquals("192.168.1.33", graph.peers.find(id)!!.host)
        assertNull(graph.direct.networkOf(id))
        assertNull(runBlocking { graph.invite(Peer(id, "Celular", "127.0.0.1", 9), InviteMode.WATCH) })
    }
}
