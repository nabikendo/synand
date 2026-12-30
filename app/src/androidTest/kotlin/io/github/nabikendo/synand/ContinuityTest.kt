package io.github.nabikendo.synand

import io.github.nabikendo.synand.viewer.ViewerPhase
import io.github.nabikendo.synand.viewer.Ending
import synand.core.EndReason
import android.app.LocaleManager
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.os.LocaleList
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.nabikendo.synand.host.HostController
import io.github.nabikendo.synand.net.NfcPairing
import io.github.nabikendo.synand.net.PeerStore
import io.github.nabikendo.synand.next.Macro
import io.github.nabikendo.synand.next.NextAction
import io.github.nabikendo.synand.next.NextAutomationRule
import io.github.nabikendo.synand.next.NextBackup
import io.github.nabikendo.synand.next.NextDeviceGroup
import io.github.nabikendo.synand.next.NextPrefs
import io.github.nabikendo.synand.next.NextScheduler
import io.github.nabikendo.synand.next.NextTrigger
import io.github.nabikendo.synand.next.VoiceAction
import io.github.nabikendo.synand.next.VoiceCommands
import io.github.nabikendo.synand.next.paragraphs
import io.github.nabikendo.synand.next.saveAssign
import io.github.nabikendo.synand.next.saveGroupProfiles
import io.github.nabikendo.synand.next.saveGroups
import io.github.nabikendo.synand.viewer.MacroRecorder
import io.github.nabikendo.synand.viewer.ViewerActivity
import io.github.nabikendo.synand.viewer.ViewerModel
import io.github.nabikendo.synand.viewer.toMessage
import io.github.nabikendo.synand.widget.SynandWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import synand.core.Caps
import synand.core.DeviceInfo
import synand.core.Endpoint
import synand.core.Identity
import synand.core.Link
import synand.core.LinkClient
import synand.core.LinkServer
import synand.core.Message
import synand.core.PairingCode
import synand.core.Peer
import synand.core.PeerPermission
import synand.core.RemoteButton
import synand.core.SessionProfile
import synand.core.TouchAction
import synand.core.TrustPolicy
import synand.core.TvKey
import java.util.Calendar
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue

/** Grupos, cinema, macros, teclado, voz, leitura, backup, primeira abertura, widget e idioma. */
@RunWith(AndroidJUnit4::class)
class ContinuityTest {
    private val context = Device.context
    private val graph = context.graph
    private val links = CopyOnWriteArrayList<Link>()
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
        NextBackup.turnOff(context)
        saveGroups(context, emptyList())
        saveAssign(context, emptyMap())
        saveGroupProfiles(context, emptyMap())
        graph.peers.all.value.forEach { graph.peers.remove(it.fingerprint) }
        Device.waitFor("fim da sessão") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
        Device.shell("input keyevent KEYCODE_HOME")
    }

    private fun connect(): Pair<Link, TestInbox> {
        val link = LinkClient(Identity.generate(), { DeviceInfo("Celular de teste", isTablet = false, capabilities = Caps.ALL) })
            .connect(listOf(Endpoint("127.0.0.1", graph.server.port)), graph.identity.fingerprint, 1, graph.pairingTokens.issue())
        links += link
        return link to TestInbox().also(link::start)
    }

    /** Um aparelho simulado que este pode abrir. */
    private inner class Fake(name: String) {
        val identity = Identity.generate()
        val inbox = TestInbox()
        private val accepted = LinkedBlockingQueue<Link>()

        init {
            val trustAll = object : TrustPolicy {
                override fun isPaired(fingerprint: String) = true
                override fun redeemToken(token: ByteArray) = false
                override fun onAccepted(peer: Peer, justPaired: Boolean) = Unit
            }
            servers += LinkServer(identity, { DeviceInfo(name, isTablet = false, capabilities = Caps.ALL) }, trustAll, 0) {
                links += it
                accepted += it
                it.start(inbox)
            }.also {
                it.start()
                graph.peers.save(Peer(identity.fingerprint, name, "127.0.0.1", it.port, capabilities = Caps.ALL))
            }
        }

        val open: List<Link> get() = accepted.filter { !it.isClosed }
    }

    /** Manda a imagem da sessão aberta por [session]. */
    private lateinit var show: (Link) -> Unit

    /** Abre a sessão com um aparelho simulado que manda imagem de verdade, codificada por este mesmo aparelho. */
    private fun session(fake: Fake): ViewerModel {
        val (source, picture) = connect()
        source.send(Message.StartMirror(1280, 720))
        val config = picture.next<Message.VideoConfig>()
        val frame = picture.next<Message.VideoFrame> { it.key }
        source.end(EndReason.FINISHED)
        Device.waitFor("fim da captura") { graph.host.state.value.takeIf { it is HostController.State.Idle } }

        context.startActivity(ViewerActivity.intent(context, fake.identity.fingerprint).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fake.inbox.next<Message.StartMirror>()
        val link = fake.open.last()
        show = { it.send(Message.HostState(awaitingConsent = false, controlEnabled = true)); it.send(config); it.send(frame) }
        show(link)
        Device.waitFor("controles da sessão") { Unit.takeIf { Device.isShowing("Mais opções") } }
        lateinit var model: ViewerModel
        Device.onMain {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<ViewerActivity>().first()
            model = ViewModelProvider(activity)[ViewerModel::class.java]
        }
        return model
    }

    @Test
    fun quedaNaoPerguntaDeNovoAoMesmoAparelho() {
        val identity = Identity.generate()
        fun open(who: Identity, token: ByteArray?) = LinkClient(who, { DeviceInfo("Celular de teste", isTablet = false, capabilities = Caps.ALL) })
            .connect(listOf(Endpoint("127.0.0.1", graph.server.port)), graph.identity.fingerprint, 1, token)
            .let { link -> links += link; link to TestInbox().also(link::start) }

        val (first, firstInbox) = open(identity, graph.pairingTokens.issue())
        first.send(Message.StartMirror(1280, 720))
        firstInbox.next<Message.VideoFrame> { it.key }
        first.close()

        // Outro aparelho pareado não herda a sessão de quem caiu.
        val (other, otherInbox) = open(Identity.generate(), graph.pairingTokens.issue())
        other.send(Message.Feature("resume", 1280, 720))
        assertEquals(0L, otherInbox.next<Message.Feature> { it.kind == "resume-result" }.b)

        val (back, backInbox) = open(identity, null)
        back.send(Message.Feature("resume", 1280, 720))
        assertEquals(1L, backInbox.next<Message.Feature> { it.kind == "resume-result" }.b)
        assertTrue("perguntou de novo", !backInbox.next<Message.HostState>().awaitingConsent)
        backInbox.next<Message.VideoConfig>()
        backInbox.next<Message.VideoFrame> { it.key }
        assertTrue("mandou imagem ao outro", otherInbox.messages.none { it is Message.VideoFrame })

        // Encerrada de propósito, não há o que retomar.
        back.end(EndReason.FINISHED)
        Device.waitFor("fim da sessão") { graph.host.state.value.takeIf { it is HostController.State.Idle } }
        val (late, lateInbox) = open(identity, null)
        late.send(Message.Feature("resume", 1280, 720))
        assertEquals(0L, lateInbox.next<Message.Feature> { it.kind == "resume-result" }.b)
    }

    @Test
    fun sessaoVoltaSozinhaDepoisDaQueda() {
        val fake = Fake("Celular de teste")
        val model = session(fake)
        fake.open.forEach(Link::close)
        fake.inbox.next<Message.Feature> { it.kind == "resume" }
        assertTrue("não avisou", model.state.value.reconnecting)
        val link = fake.open.last()
        link.send(Message.Feature("resume-result", 0, 1))
        show(link)
        Device.waitFor("volta da sessão") { Unit.takeIf { !model.state.value.reconnecting && model.state.value.controlEnabled } }
        assertTrue(model.state.value.phase is ViewerPhase.Showing)
        Device.onMain { model.press(RemoteButton.HOME) }
        assertEquals(RemoteButton.HOME, fake.inbox.next<Message.Press>().button)

        // Desta vez o outro lado diz que a sessão acabou.
        fake.open.forEach(Link::close)
        fake.inbox.next<Message.Feature> { it.kind == "resume" }
        fake.open.last().send(Message.Feature("resume-result", 0, 0))
        Device.waitFor("aviso de queda") { Unit.takeIf { (model.state.value.phase as? ViewerPhase.Ended)?.ending == Ending.CONNECTION_LOST } }
    }

    @Test
    fun quemAssisteNaoVeBotoesDeControle() {
        val fake = Fake("Celular de teste")
        val model = session(fake)
        val link = fake.open.last()
        link.send(Message.HostState(awaitingConsent = false, controlEnabled = false))
        link.send(Message.Feature("spectator", 1, 0, "Tablet de teste"))
        Device.waitFor("aviso") { Unit.takeIf { Device.isShowing("Você está assistindo junto com Tablet de teste: só a imagem, sem som nem toque.") } }
        Device.screenshot("assistindo")
        Device.tap("Mais opções")
        Device.tap("Imagem")
        Device.waitFor("grupo aberto") { Unit.takeIf { Device.isShowing("Zoom") } }
        listOf("Controle", "Som e voz", "Bloquear e sair", "Só ver", "Touchpad", "Controle remoto", "Ponteiro", "Teclado daqui", "Som do outro aparelho").forEach { assertTrue("$it não funcionaria", !Device.isShowing(it)) }
        assertTrue(!model.state.value.canTouch)
    }

    @Test
    fun perfilDoGrupoMudaASessao() {
        val fake = Fake("Celular de teste")
        saveGroups(context, listOf(NextDeviceGroup("sala", "Sala")))
        saveAssign(context, mapOf(fake.identity.fingerprint to "sala"))
        saveGroupProfiles(context, mapOf("sala" to "economia"))
        session(fake)
        val wanted = SessionProfile.builtin("economia")!!
        val asked = fake.inbox.next<Message.Quality>()
        assertTrue("pediu ${asked.maxLong}", asked.maxLong <= wanted.maxLong)
        assertTrue("pediu ${asked.maxFps} quadros", asked.maxFps in 1..wanted.maxFps)
        assertTrue("pediu ${asked.maxBitrateKbps} kbps", asked.maxBitrateKbps in 1..wanted.maxBitrateKbps)
    }

    @Test
    fun cinemaEscondeOsBotoesEVoltaAoTocar() {
        session(Fake("Celular de teste"))
        Device.tap("Mais opções")
        Device.tap("Imagem")
        Device.scrollTo("Modo cinema")
        Device.tap("Modo cinema")
        Device.waitFor("botões escondidos") { Unit.takeIf { !Device.isShowing("Mais opções") && !Device.isShowing("Sair do modo cinema") } }
        Device.shell("input keyevent KEYCODE_BACK")
        Device.waitFor("volta dos botões") { Unit.takeIf { Device.isShowing("Mais opções") } }
        assertTrue("a sessão caiu", graph.viewing.value)
    }

    @Test
    fun macroRepeteOQueFoiFeito() {
        val fake = Fake("Celular de teste")
        val model = session(fake)
        Device.onMain {
            model.startMacro()
            model.press(RemoteButton.HOME)
            model.press(RemoteButton.BACK)
        }
        fake.inbox.next<Message.Press> { it.button == RemoteButton.BACK }
        var steps = emptyList<io.github.nabikendo.synand.next.MacroStep>()
        Device.onMain { steps = model.finishMacro() }
        assertEquals(2, steps.size)
        // Passa pelo mesmo formato em que fica guardada.
        val saved = Macro.listFromJson(Macro.listToJson(listOf(Macro("Teste", steps)))).single()
        Device.onMain { model.replay(saved, 2) }
        repeat(2) {
            assertEquals(RemoteButton.HOME, fake.inbox.next<Message.Press>().button)
            assertEquals(RemoteButton.BACK, fake.inbox.next<Message.Press>().button)
        }
    }

    @Test
    fun gestoGravadoGuardaORitmo() {
        var now = 1_000L
        val recorder = MacroRecorder { now }
        recorder.add(Message.Touch(TouchAction.DOWN, 0, 100, 60_000, 5))
        repeat(20) {
            now += 10
            recorder.add(Message.Touch(TouchAction.MOVE, 0, 100, 60_000 - it, 5))
        }
        now += 10
        recorder.add(Message.Touch(TouchAction.UP, 0, 100, 40_000, 5))
        assertEquals(1, recorder.actions)
        assertTrue("guardou ${recorder.steps.size} pontos", recorder.steps.size < 14)
        assertEquals(210L, recorder.steps.sumOf { it.delayMs })
        assertEquals(Message.Touch(TouchAction.UP, 0, 100, 40_000, 9), recorder.steps.last().toMessage(9))
    }

    @Test
    fun tecladoFisicoEComandoDeVozChegamLa() {
        val fake = Fake("Celular de teste")
        val model = session(fake)
        Device.shell("input keyboard text ola")
        val typed = StringBuilder()
        Device.waitFor("texto digitado") {
            typed.append(fake.inbox.next<Message.TextInput>().text)
            Unit.takeIf { "ola" in typed }
        }
        Device.shell("input keyboard keyevent ${KeyEvent.KEYCODE_ESCAPE}")
        fake.inbox.next<Message.Press> { it.button == RemoteButton.BACK }
        Device.onMain { model.voice(VoiceCommands.parse("aumentar o volume")) }
        fake.inbox.next<Message.RemoteKey> { it.key == TvKey.VOLUME_UP }
        Device.onMain { model.voice(VoiceCommands.parse("abrir YouTube")) }
        assertEquals("YouTube", fake.inbox.next<Message.Feature> { it.kind == "task" }.text)
    }

    @Test
    fun vozEntendePortuguesEIngles() {
        mapOf(
            "Bloquear a tela" to VoiceAction.LOCK, "lock the screen" to VoiceAction.LOCK,
            "voltar" to VoiceAction.BACK, "go back" to VoiceAction.BACK,
            "próxima música" to VoiceAction.MEDIA_NEXT, "next song" to VoiceAction.MEDIA_NEXT,
            "volume up" to VoiceAction.VOLUME_UP, "desligar a lanterna" to VoiceAction.TORCH_OFF,
            "display" to VoiceAction.UNKNOWN,
        ).forEach { (said, action) -> assertEquals(said, action, VoiceCommands.parse(said).action) }
    }

    /** O rádio não existe no emulador; aqui o leitor fala direto com o cartão. */
    @Test
    fun encostarEntregaOCodigoSoComATelaAberta() {
        assertEquals(null, NfcPairing.read(NfcPairing::answer))
        val code = PairingCode("Celular de teste", List(12) { "192.168.100.$it" }, 4_000, graph.identity.fingerprint, ByteArray(16) { it.toByte() })
        try {
            NfcPairing.shown = code.toUri()
            assertEquals(code.toUri(), NfcPairing.read(NfcPairing::answer)?.toUri())
        } finally {
            NfcPairing.shown = null
        }
        assertEquals(null, NfcPairing.read(NfcPairing::answer))
    }

    @Test
    fun leituraJuntaAsLinhasDoParagrafo() {
        assertEquals(
            "Título\n\nO texto continua na linha de baixo.\n\nOutro parágrafo.",
            paragraphs("Título\nO texto con-\ntinua na linha de baixo.\n\nOutro parágrafo."),
        )
    }

    @Test
    fun tarefasERegrasDisparamNaHoraCerta() {
        val monday = Calendar.getInstance().apply { set(2026, Calendar.JANUARY, 5, 8, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val hour = 3_600_000L
        assertEquals(monday + hour, NextScheduler.nextAt(9, 0, emptySet(), monday))
        assertEquals(monday + 7 * 24 * hour, NextScheduler.nextAt(8, 0, setOf(1), monday))
        assertEquals(null, NextScheduler.parseTime("25:00"))
        val rule = NextAutomationRule("r", "Pouca", NextTrigger.BATTERY_LOW, "20", NextAction.ALARM, "Celular")
        fun moment(level: Int) = NextScheduler.Moment(null, false, level)
        assertTrue(NextScheduler.fires(rule, moment(21), moment(20)))
        assertFalse("repetiria a cada leitura", NextScheduler.fires(rule, moment(20), moment(19)))
    }

    @Test
    fun backupMandaSoAsFotosNovas() {
        assertTrue("sem a permissão no emulador", context.checkSelfPermission(NextBackup.PERMISSION) == 0)
        val fake = Fake("Tablet de teste")
        val resolver = context.contentResolver
        val photo = resolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, "synand-backup.jpg") },
        )!!
        try {
            resolver.openOutputStream(photo)!!.use { Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
            assertEquals(tr(R.string.o_backup_de_fotos_esta_desligado), runBlocking { NextBackup.run(context) })
            NextBackup.turnOn(context, graph.peers.find(fake.identity.fingerprint)!!)
            val names = mutableListOf<String>()
            runBlocking {
                val running = async(Dispatchers.IO) { NextBackup.run(context) }
                while ("synand-backup.jpg" !in names) {
                    val sent = fake.inbox.next<Message.Feature> { it.kind == "drawer-add" }
                    assertTrue("foto vazia", sent.data.isNotEmpty())
                    names += sent.text
                    fake.open.forEach { it.send(Message.Feature("drawer-add-result", 0, 1, "")) }
                    if (names.size > 50) break
                }
                // Responde às outras fotos que o emulador tiver.
                while (!running.isCompleted) {
                    runCatching { fake.inbox.next<Message.Feature>(500) { it.kind == "drawer-add" } }
                        .onSuccess { fake.open.forEach { link -> link.send(Message.Feature("drawer-add-result", 0, 1, "")) } }
                }
                assertTrue(running.await(), "Tablet de teste" in running.await())
            }
            assertTrue("a foto não foi: $names", "synand-backup.jpg" in names)
            assertEquals(tr(R.string.nenhuma_foto_nova_para_mandar), runBlocking { NextBackup.run(context) })
        } finally {
            resolver.delete(photo, null, null)
        }
    }

    @Test
    fun recursoDesconhecidoNaoDerrubaASessao() {
        val (link, inbox) = connect()
        link.send(Message.StartMirror(1280, 720))
        inbox.next<Message.HostState> { !it.awaitingConsent }
        link.send(Message.Feature("recurso-do-futuro", 7, 9, "texto", ByteArray(10)))
        link.send(Message.Feature("app-list"))
        val list = inbox.next<Message.Feature> { it.kind == "app-list-result" }
        assertTrue("sem o app Configurações", list.text.lines().any { it.startsWith("com.android.settings|") })
        assertTrue("a sessão caiu", graph.host.state.value is HostController.State.Mirroring)
    }

    @Test
    fun cadaAparelhoSoFazOQueFoiLiberado() {
        val (link, inbox) = connect()
        fun ask(kind: String, a: Long = 0, text: String = ""): Message.Feature {
            link.send(Message.Feature(kind, a, 0, text))
            return inbox.next { it.kind.endsWith("-result") }
        }
        val peer = Device.waitFor("aparelho pareado") { graph.peers.all.value.singleOrNull() }
        fun allow(vararg permissions: PeerPermission) = graph.peers.update(peer.fingerprint) { it.copy(permissions = permissions.toSet()) }

        // Recém-pareado e sem sessão: nem apps, nem gaveta, nem apagar.
        assertEquals("abriu a lista de apps", 0L, ask("app-list").b)
        assertEquals("abriu um app", 0L, ask("task", 1, "com.android.settings").b)
        assertEquals("abriu a gaveta", 0L, ask("drawer-list").b)

        // Cada permissão libera só a sua parte, com o aparelho já conectado.
        allow(PeerPermission.READ_DRAWER)
        assertEquals(1L, ask("drawer-list").b)
        assertEquals(0L, ask("app-list").b)
        allow(PeerPermission.COMMAND)
        assertEquals(1L, ask("app-list").b)
        assertEquals(0L, ask("drawer-list").b)

        // Nem com tudo liberado alguém apaga de longe.
        val name = "synand-permissao-${System.currentTimeMillis()}.txt"
        val item = graph.nextNet.drawer.addBytes(name, "guardado".toByteArray())!!
        try {
            allow(*PeerPermission.entries.toTypedArray())
            assertEquals(0L, ask("drawer-remove", item.id).b)
            assertTrue("o arquivo sumiu", graph.nextNet.drawer.list().any { it.id == item.id })
        } finally {
            graph.nextNet.drawer.remove(item.id)
        }

        // A apresentação do aparelho numa conexão nova não devolve o que foi tirado.
        allow()
        graph.peers.save(Peer(peer.fingerprint, "Nome novo", "127.0.0.1", 1, permissions = PeerPermission.entries.toSet()))
        assertEquals(emptySet<PeerPermission>(), graph.peers.find(peer.fingerprint)!!.permissions)
        assertEquals("a escolha não foi guardada", emptySet<PeerPermission>(), PeerStore(context).find(peer.fingerprint)!!.permissions)
    }

    @Test
    fun permissoesDoAparelhoMudamPeloCartao() {
        val fake = Fake("Tablet da sala")
        openApp()
        Device.tap("Mais opções")
        // Espera a folha abrir de verdade: rolar durante a animação já abriu o seletor de arquivos.
        Device.waitFor("folha do aparelho") { Unit.takeIf { Device.isShowing("Enviar arquivo") } }
        Device.scrollTo("O que ele pode fazer aqui")
        Device.tap("O que ele pode fazer aqui")
        Device.waitFor("permissões") { Unit.takeIf { Device.isShowing("Ver e baixar da gaveta") } }
        Device.screenshot("permissoes-do-aparelho")
        Device.tap("Ver e baixar da gaveta")
        Device.waitFor("permissão guardada") {
            Unit.takeIf { graph.peers.find(fake.identity.fingerprint)?.permissions == setOf(PeerPermission.READ_DRAWER, PeerPermission.ADD_TO_DRAWER) }
        }
    }

    @Test
    fun primeiraAberturaTerminaNoPareamento() {
        NextPrefs.putBoolean(context, "onboarding_done", false)
        openApp()
        Device.waitFor("primeira tela") { Unit.takeIf { Device.isShowing("Use um aparelho pelo outro") } }
        Device.screenshot("abertura-1")
        Device.tap("Continuar")
        Device.waitFor("privacidade") { Unit.takeIf { Device.isShowing("Fica tudo em casa") } }
        Device.screenshot("abertura-2")
        Device.tap("Continuar")
        Device.screenshot("abertura-3")
        Device.tap("Mostrar meu código")
        Device.waitFor("fim da apresentação") { Unit.takeIf { !Device.isShowing("Junte o primeiro par") } }
        assertTrue("mostraria de novo", NextPrefs.getBoolean(context, "onboarding_done"))
    }

    @Test
    fun widgetMostraOAparelhoOuConvidaAParear() {
        fun texts(): List<String> {
            val found = mutableListOf<String>()
            Device.onMain {
                fun collect(view: View) {
                    if (view is TextView) found += view.text.toString()
                    if (view is android.view.ViewGroup) (0 until view.childCount).forEach { collect(view.getChildAt(it)) }
                }
                collect(SynandWidget.views(context).apply(context, FrameLayout(context)))
            }
            return found
        }
        assertTrue("${texts()}", "Parear um aparelho" in texts())
        Fake("Tablet de teste")
        assertTrue("${texts()}", "Tablet de teste" in texts() && "Conectar" in texts())
    }

    @Test
    fun appFicaEmInglesQuandoOIdiomaMuda() {
        val locales = context.getSystemService(LocaleManager::class.java)
        try {
            locales.applicationLocales = LocaleList.forLanguageTags("en-US")
            openApp()
            Device.waitFor("tela em inglês") { Unit.takeIf { Device.isShowing("Connections") && Device.isShowing("Settings") } }
            assertNotNull(Device.screenshot("ingles"))
            Device.waitFor("textos dos avisos em inglês") { Unit.takeIf { tr(R.string.o_backup_de_fotos_esta_desligado) == "Photo backup is off on this device." } }
        } finally {
            locales.applicationLocales = LocaleList.forLanguageTags("pt-BR")
        }
    }

    private fun openApp() = context.startActivity(
        context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )
}
