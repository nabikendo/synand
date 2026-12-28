package io.github.nabikendo.synand.next

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.FaceDetector
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.view.KeyEvent
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.host.installedApps
import io.github.nabikendo.synand.host.launchIntent
import io.github.nabikendo.synand.host.setMusicVolume
import io.github.nabikendo.synand.host.isAppVisible
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import synand.core.Message
import synand.core.RemoteButton
import synand.core.TvKey
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Voz e acessibilidade da versão nova: comandos por voz em pt-BR (29), legendas e
 * tradução falada (38), interfone (12) e acessibilidade por câmera/sopro (148).
 *
 * Kinds de [Message.Feature] tratados em [NextVoice.handle]:
 * - "voice-listen" a=1 começar a ouvir neste aparelho, a=0 parar.
 * - "voice-cmd" text=comando já reconhecido no outro aparelho (executa aqui).
 * - "tts" text=texto para falar aqui; a=1 interrompe o que estiver falando.
 * - "caption" text=legenda para mostrar aqui (callback [onCaption]).
 * - "translate-speak" text="en:..." ou "es:..." traduz frase comum e fala; sem
 *   prefixo, fala como veio.
 * - "intercom" a=1 abrir o alto-falante, a=2 fechar, a=3 pedir para falar,
 *   a=4 trecho de áudio PCM 16 kHz mono em data para tocar aqui (ver Intercom.PHASE_*).
 * - "a11y-cam" a=1 ligar a câmera de acessibilidade, a=0 desligar.
 *
 * Opt-ins locais (desligados por padrão, ligados na tela deste aparelho):
 * "voice-listen" a=1 e "voice-cmd" só com `voice_listen_opt_in`; "a11y-cam"
 * a=1 só com `a11y_cam_opt_in`; "intercom" (abrir, pedir para falar e trechos
 * de áudio) só com `intercom_opt_in`, e trecho só toca com o interfone já
 * aberto aqui — trecho sem abertura é descartado, nunca abre sozinho.
 * Desligar (a=0, fechar) é sempre aceito.
 *
 * Permissões: RECORD_AUDIO e CAMERA já estão no manifesto. Para o reconhecedor de
 * voz aparecer no Android 11+, o coordenador precisa declarar no manifesto:
 * `<queries><intent><action android:name="android.speech.RecognitionService"/></intent></queries>`
 * e, para o TTS, a ação `android.intent.action.TTS_SERVICE`. Sem isso,
 * SpeechRecognizer.isRecognitionAvailable pode devolver false mesmo havendo serviço.
 */
class NextVoice(context: Context) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    val voice = VoiceCommands(context)

    /** Quem está usando o rosto agora. Sem ninguém, o gesto vale neste aparelho. */
    var onGesture: ((CameraGesture) -> Unit)? = null

    val tts = NextTts(context)
    val intercom = Intercom(context)
    val cameraAccess = CameraAccessibility(context, ::gesture)
    val blow = BlowDetector(context) { gesture(CameraGesture.BLOW) }

    private val captionState = MutableStateFlow("")
    /** Última legenda recebida ou falada, para a tela observar. */
    val caption: StateFlow<String> = captionState

    // Anti-repetição das falas/legendas remotas; só thread principal.
    private var lastTtsMs = -TTS_MIN_INTERVAL_MS
    private var lastCaptionText = ""
    private var lastCaptionMs = -TTS_MIN_INTERVAL_MS

    private fun gesture(gesture: CameraGesture) {
        onGesture?.let { return it(gesture) }
        val control = ControlService.current.value ?: return
        gesture.key?.let(control::tvKey) ?: control.press(gesture.button ?: return)
    }

    /** Liga ou desliga os gestos do rosto feitos na frente deste aparelho. */
    fun setFaceControl(on: Boolean, onGesture: ((CameraGesture) -> Unit)? = null): Boolean {
        this.onGesture = onGesture.takeIf { on }
        if (!on) {
            cameraAccess.stop()
            blow.stop()
            return true
        }
        val ok = cameraAccess.start()
        if (ok) blow.start()
        return ok
    }

    private fun optIn(key: String): Boolean = NextPrefs.getBoolean(context, key, false)

    /** Devolve true se o kind era desta frente. Pode ser chamado de qualquer thread. */
    fun handle(feature: Message.Feature, reply: (Message) -> Unit): Boolean {
        when (feature.kind) {
            "voice-listen" -> main.post {
                if (feature.a == 1L && !optIn(KEY_VOICE_LISTEN_OPT_IN)) {
                    voice.stopListening()
                    reply(
                        Message.Feature(
                            "voice-result", feature.a, 0,
                            "A opção \"Legendas ouvindo aqui\" está desligada neste aparelho. " +
                                "Quem está com ele precisa ligá-la nas configurações do Synand " +
                                "para o outro aparelho poder ouvir.",
                        ),
                    )
                } else {
                    val ok = if (feature.a == 1L) {
                        voice.startCaptions { reply(Message.Feature("caption", 0, 0, it)) }
                    } else {
                        voice.stopListening()
                        true
                    }
                    reply(
                        Message.Feature(
                            "voice-result", feature.a, if (ok) 1 else 0,
                            when {
                                feature.a != 1L -> "Parei de ouvir."
                                ok -> "Ouvindo o que se fala perto deste aparelho."
                                !VoiceCommands.available(context) ->
                                    "Este aparelho não tem reconhecimento de voz instalado."
                                else -> "Sem permissão de microfone neste aparelho."
                            },
                        ),
                    )
                }
            }
            "voice-cmd" -> main.post {
                if (!optIn(KEY_VOICE_LISTEN_OPT_IN)) {
                    // Comando por voz à distância é ouvir à distância: mesmo opt-in.
                    reply(
                        Message.Feature(
                            "voice-result", 0, 0,
                            "Comando de voz à distância está desligado neste aparelho. " +
                                "Quem está com ele precisa ligar \"Legendas ouvindo aqui\" " +
                                "nas configurações do Synand.",
                        ),
                    )
                } else {
                    val command = VoiceCommands.parse(feature.text)
                    val detail = execute(command)
                    reply(
                        Message.Feature(
                            "voice-result", command.action.ordinal.toLong(),
                            if (command.action == VoiceAction.UNKNOWN) 0 else 1, detail,
                        ),
                    )
                }
            }
            "tts" -> main.post {
                showCaption(feature.text)
                val result = speakRemote(feature.text, flush = feature.a == 1L)
                reply(
                    Message.Feature(
                        "tts-result", feature.a, if (result == SpeakResult.SPOKEN) 1 else 0,
                        when (result) {
                            SpeakResult.SPOKEN -> "Falando aqui."
                            SpeakResult.RATE_LIMITED ->
                                "Muitas falas seguidas; espere um instante e tente de novo."
                            SpeakResult.UNAVAILABLE ->
                                "A voz do Android ainda não está pronta aqui."
                        },
                    ),
                )
            }
            "caption" -> main.post {
                showCaption(feature.text)
                reply(Message.Feature("caption-result", 0, 1, "Legenda mostrada."))
            }
            "translate-speak" -> main.post {
                val (language, phrase) = Phrasebook.splitPrefix(feature.text)
                val translated = Phrasebook.translate(phrase, language)
                showCaption(translated)
                val result = speakRemote(translated, flush = true, language = language)
                reply(
                    Message.Feature(
                        "tts-result", 0, if (result == SpeakResult.SPOKEN) 1 else 0,
                        when {
                            result == SpeakResult.RATE_LIMITED ->
                                "Muitas falas seguidas; espere um instante e tente de novo."
                            result == SpeakResult.UNAVAILABLE ->
                                "A voz do Android ainda não está pronta aqui."
                            translated == phrase && language != "pt" ->
                                "Frase fora do caderno de frases; falei como veio. Tradução livre pede a biblioteca de tradução."
                            else -> "Falando: $translated"
                        },
                    ),
                )
            }
            "intercom" -> when (feature.a) {
                Intercom.PHASE_OPEN -> {
                    if (!optIn(KEY_INTERCOM_OPT_IN)) {
                        intercom.stopPlayer()
                        reply(
                            Message.Feature(
                                "intercom-result", feature.a, 0,
                                "A opção \"Interfone\" está desligada neste aparelho. " +
                                    "Quem está com ele precisa ligá-la nas configurações " +
                                    "do Synand para o outro aparelho poder falar aqui.",
                            ),
                        )
                    } else {
                        val ok = intercom.startPlayer()
                        reply(
                            Message.Feature(
                                "intercom-result", feature.a, if (ok) 1 else 0,
                                if (ok) "Alto-falante aberto."
                                else "Não consegui abrir o alto-falante aqui.",
                            ),
                        )
                    }
                }
                Intercom.PHASE_CLOSE -> {
                    intercom.stopPlayer()
                    intercom.stopRecording()
                    reply(Message.Feature("intercom-result", feature.a, 1, "Interfone fechado."))
                }
                Intercom.PHASE_TALK_REQUEST -> {
                    if (!optIn(KEY_INTERCOM_OPT_IN)) {
                        reply(
                            Message.Feature(
                                "intercom-result", feature.a, 0,
                                "A opção \"Interfone\" está desligada neste aparelho.",
                            ),
                        )
                    } else {
                        main.post {
                            context.graph.inbox.events.tryEmit("Querem falar com você pelo interfone.")
                            reply(Message.Feature("intercom-result", feature.a, 1, "Pedido mostrado aqui."))
                        }
                    }
                }
                Intercom.PHASE_AUDIO -> {
                    // Trecho só toca com o opt-in ligado e o interfone já aberto
                    // aqui; sem abertura, é descartado (nunca abre sozinho).
                    if (!optIn(KEY_INTERCOM_OPT_IN)) {
                        intercom.stopPlayer()
                    } else if (intercom.isPlaying) {
                        intercom.play(feature.data)
                    }
                    // Sem resposta por trecho: seria uma mensagem para cada 20 ms.
                }
                else -> return false
            }
            "a11y-cam" -> main.post {
                if (feature.a == 1L && !optIn(KEY_A11Y_CAM_OPT_IN)) {
                    cameraAccess.stop()
                    blow.stop()
                    reply(
                        Message.Feature(
                            "a11y-result", feature.a, 0,
                            "A opção \"Acessibilidade por câmera\" está desligada neste " +
                                "aparelho. Quem está com ele precisa ligá-la nas " +
                                "configurações do Synand para o outro aparelho poder " +
                                "ligar a câmera de acessibilidade.",
                        ),
                    )
                } else {
                    val ok = setFaceControl(feature.a == 1L)
                    reply(
                        Message.Feature(
                            "a11y-result", feature.a, if (ok) 1 else 0,
                            when {
                                feature.a != 1L -> "Acessibilidade por câmera desligada."
                                ok -> "Câmera de acessibilidade ligada."
                                else -> "Sem permissão de câmera neste aparelho."
                            },
                        ),
                    )
                }
            }
            else -> return false
        }
        return true
    }

    /**
     * Para tudo de verdade: reconhecedor, TTS (para de falar, sem desligar o
     * motor), interfone (alto-falante e microfone), câmera e sopro. O que pode
     * parar já, para já; reconhecedor e câmera exigem a thread principal.
     */
    fun stopAll() {
        intercom.stopPlayer()
        intercom.stopRecording()
        tts.stop()
        captionState.value = ""
        val stopOnMain = {
            voice.stopListening()
            tts.stop()
            cameraAccess.stop()
            blow.stop()
            lastCaptionText = ""
            lastCaptionMs = -TTS_MIN_INTERVAL_MS
        }
        if (Looper.myLooper() == Looper.getMainLooper()) stopOnMain() else main.post(stopOnMain)
    }

    private fun showCaption(text: String) {
        val now = android.os.SystemClock.uptimeMillis()
        // Legenda repetida em seguida não mostra de novo.
        if (text == lastCaptionText && now - lastCaptionMs < TTS_MIN_INTERVAL_MS) return
        lastCaptionText = text
        lastCaptionMs = now
        captionState.value = text
    }

    private enum class SpeakResult { SPOKEN, RATE_LIMITED, UNAVAILABLE }

    /** Fala remota com teto de 1 a cada 2 s, para não virar enxurrada. */
    private fun speakRemote(
        text: String,
        flush: Boolean,
        language: String = "pt",
    ): SpeakResult {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastTtsMs < TTS_MIN_INTERVAL_MS) return SpeakResult.RATE_LIMITED
        if (!tts.speak(text, flush = flush, language = language)) {
            return SpeakResult.UNAVAILABLE
        }
        lastTtsMs = now
        return SpeakResult.SPOKEN
    }

    /**
     * Executa um comando entendido, neste aparelho. Devolve o que aconteceu em pt-BR.
     * Thread principal.
     */
    fun execute(command: VoiceCommand): String {
        val control = ControlService.current.value
        return when (command.action) {
            VoiceAction.BACK -> press(control, RemoteButton.BACK)
            VoiceAction.HOME -> press(control, RemoteButton.HOME)
            VoiceAction.RECENTS -> press(control, RemoteButton.RECENTS)
            VoiceAction.NOTIFICATIONS -> press(control, RemoteButton.NOTIFICATIONS)
            VoiceAction.LOCK -> if (control == null) {
                "Acessibilidade do Synand desligada neste aparelho."
            } else {
                control.lock()
                "Tela bloqueada."
            }
            VoiceAction.OPEN_APP -> openAppByName(command.argument)
            VoiceAction.TORCH_ON -> torch(true)
            VoiceAction.TORCH_OFF -> torch(false)
            VoiceAction.VOLUME_UP -> volumeBy(+15)
            VoiceAction.VOLUME_DOWN -> volumeBy(-15)
            VoiceAction.MUTE -> {
                setMusicVolume(context, 0)
                "Som desligado."
            }
            VoiceAction.MEDIA_PLAY_PAUSE -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            VoiceAction.MEDIA_NEXT -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            VoiceAction.MEDIA_PREVIOUS -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            VoiceAction.SCROLL_DOWN -> scroll(control, down = true)
            VoiceAction.SCROLL_UP -> scroll(control, down = false)
            VoiceAction.TAP_CENTER -> tapCenter(control)
            VoiceAction.HELP -> {
                context.graph.nextHost.handle(Message.Feature("help", 1, 60, "Comando de voz")) {}
                "Tocando o pedido de ajuda."
            }
            VoiceAction.END_SESSION -> if (context.graph.endSessions()) "Sessão encerrada." else "Nenhuma sessão aberta aqui."
            VoiceAction.UNMUTE -> {
                setMusicVolume(context, 50)
                "Volume em 50%."
            }
            VoiceAction.CONNECT, VoiceAction.VIBRATE, VoiceAction.ALARM, VoiceAction.BACKUP, VoiceAction.BATTERY ->
                "Este comando só funciona no aparelho em que você fala."
            VoiceAction.UNKNOWN -> "Não entendi: \"${command.raw}\""
        }
    }

    private fun press(control: ControlService?, button: RemoteButton): String {
        if (control == null) return "Acessibilidade do Synand desligada neste aparelho."
        control.press(button)
        return "Feito."
    }

    private fun openAppByName(name: String): String {
        if (name.isBlank()) return "Abrir qual app?"
        val wanted = VoiceCommands.normalize(name)
        // installedApps lê do disco; a lista é curta e o comando é raro, mas mesmo
        // assim roda fora da principal e abre quando achar.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val app = installedApps(context).firstOrNull {
                VoiceCommands.normalize(it.label).contains(wanted) ||
                    wanted.contains(VoiceCommands.normalize(it.label))
            } ?: return@launch
            val intent = launchIntent(context, app.packageName) ?: return@launch
            Handler(Looper.getMainLooper()).post {
                val control = ControlService.current.value
                when {
                    control != null -> runCatching { control.startActivity(intent) }
                    isAppVisible() -> runCatching { context.startActivity(intent) }
                }
            }
        }
        return "Procurando $name…"
    }

    private fun torch(on: Boolean): String {
        val cameras = context.getSystemService(android.hardware.camera2.CameraManager::class.java)
        val flashId = runCatching {
            cameras.cameraIdList.firstOrNull { id ->
                cameras.getCameraCharacteristics(id)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull() ?: return "Este aparelho não tem lanterna."
        return runCatching {
            cameras.setTorchMode(flashId, on)
            if (on) "Lanterna ligada." else "Lanterna desligada."
        }.getOrElse { "A lanterna está ocupada pela câmera." }
    }

    private fun volumeBy(deltaPercent: Int): String {
        val audio = context.getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        val target = (now + deltaPercent).coerceIn(0, 100)
        setMusicVolume(context, target)
        return "Volume em $target%."
    }

    private fun mediaKey(keyCode: Int): String {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return "Feito."
    }

    private fun scroll(control: ControlService?, down: Boolean): String {
        if (control == null) return "Acessibilidade do Synand desligada neste aparelho."
        // Toque arrastado pelo meio da tela, nas coordenadas proporcionais do protocolo.
        val fromY = if (down) 45_000 else 20_000
        val toY = if (down) 20_000 else 45_000
        val now = android.os.SystemClock.uptimeMillis()
        control.touch(Message.Touch(synand.core.TouchAction.DOWN, 0, 32_768, fromY, now))
        control.touch(Message.Touch(synand.core.TouchAction.MOVE, 0, 32_768, (fromY + toY) / 2, now + 120))
        control.touch(Message.Touch(synand.core.TouchAction.MOVE, 0, 32_768, toY, now + 240))
        control.touch(Message.Touch(synand.core.TouchAction.UP, 0, 32_768, toY, now + 260))
        return if (down) "Rolando para baixo." else "Rolando para cima."
    }

    private fun tapCenter(control: ControlService?): String {
        if (control == null) return "Acessibilidade do Synand desligada neste aparelho."
        val now = android.os.SystemClock.uptimeMillis()
        control.touch(Message.Touch(synand.core.TouchAction.DOWN, 0, 32_768, 32_768, now))
        control.touch(Message.Touch(synand.core.TouchAction.UP, 0, 32_768, 32_768, now + 90))
        return "Toque no centro."
    }

    private companion object {
        // Opt-ins locais, desligados por padrão; quem liga é a tela deste aparelho.
        const val KEY_VOICE_LISTEN_OPT_IN = "voice_listen_opt_in"
        const val KEY_A11Y_CAM_OPT_IN = "a11y_cam_opt_in"
        const val KEY_INTERCOM_OPT_IN = "intercom_opt_in"
        const val TTS_MIN_INTERVAL_MS = 2_000L
    }
}

// ---------------------------------------------------------------------- 29: voz pt-BR

/**
 * O que um comando faz. [label] é o nome na tela, e null deixa a ação fora da lista de escolha;
 * [oldLabel] é o nome que a 0.8.0 guardava.
 */
enum class VoiceAction(val oldLabel: String? = null) {
    BACK, HOME, RECENTS, NOTIFICATIONS, LOCK("Bloquear a tela"), OPEN_APP("Abrir a câmera"),
    TORCH_ON, TORCH_OFF, VOLUME_UP, VOLUME_DOWN, MUTE("Silenciar"),
    MEDIA_PLAY_PAUSE, MEDIA_NEXT, MEDIA_PREVIOUS,
    SCROLL_DOWN, SCROLL_UP, TAP_CENTER, HELP("Pedir ajuda"), END_SESSION("Desconectar"), UNKNOWN,
    CONNECT("Conectar"), UNMUTE("Tirar do silencioso"), VIBRATE("Acordar a tela"), ALARM("Tocar alarme"),
    BACKUP("Começar o backup de fotos"), BATTERY("Mostrar a bateria");

    val label: String?
        get() = when (this) {
            BACK -> "Voltar"
            HOME -> "Ir para o início"
            RECENTS -> "Mostrar os apps recentes"
            NOTIFICATIONS -> "Mostrar as notificações"
            LOCK -> "Bloquear a tela"
            OPEN_APP -> "Abrir um app"
            TORCH_ON -> "Ligar a lanterna"
            TORCH_OFF -> "Desligar a lanterna"
            VOLUME_UP -> "Aumentar o volume"
            VOLUME_DOWN -> "Diminuir o volume"
            MUTE -> "Silenciar"
            UNMUTE -> "Tirar do silencioso"
            MEDIA_PLAY_PAUSE -> "Tocar ou pausar"
            MEDIA_NEXT -> "Próxima música"
            MEDIA_PREVIOUS -> "Música anterior"
            HELP -> "Pedir ajuda"
            END_SESSION -> "Encerrar a sessão"
            CONNECT -> "Conectar"
            VIBRATE -> "Vibrar o aparelho"
            ALARM -> "Tocar alarme"
            BACKUP -> "Começar o backup de fotos"
            BATTERY -> "Mostrar a bateria"
            SCROLL_DOWN, SCROLL_UP, TAP_CENTER, UNKNOWN -> null
        }
}

data class VoiceCommand(
    val action: VoiceAction,
    val argument: String = "",
    val raw: String = "",
)

/**
 * Comandos por voz em pt-BR com o reconhecedor do próprio Android. O reconhecimento
 * pode usar a internet do serviço instalado (Google) ou funcionar no aparelho,
 * conforme o aparelho — isso é do serviço, não do Synand, e vale dizer na tela.
 * Só thread principal (exigência do SpeechRecognizer).
 */
class VoiceCommands(context: Context) {
    private val context = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private val listeningState = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = listeningState

    /** Último texto ouvido (parcial ou final), para a tela mostrar. */
    private val heardState = MutableStateFlow("")
    val heard: StateFlow<String> = heardState

    /** O que deu errado na última escuta; null quando correu bem. */
    private val problemState = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = problemState

    /** Ouve uma frase e devolve o texto inteiro em [onText]. */
    fun startListening(onText: (String) -> Unit): Boolean = listen(continuous = false, onText)

    /** Ouve sem parar, até [stopListening]: cada frase sai em [onText]. */
    fun startCaptions(onText: (String) -> Unit): Boolean = listen(continuous = true, onText)

    private fun listen(continuous: Boolean, onText: (String) -> Unit): Boolean {
        problemState.value = null
        heardState.value = ""
        if (!available(context)) {
            problemState.value = "Este aparelho não tem reconhecimento de voz instalado."
            return false
        }
        if (!hasPermission(context, Manifest.permission.RECORD_AUDIO)) {
            problemState.value = "Sem permissão de microfone neste aparelho."
            return false
        }
        stopListening()
        val speech = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = speech
        val language = if (Locale.getDefault().language == "en") Locale.getDefault().toLanguageTag() else "pt-BR"
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)

        fun again() {
            // Um respiro entre as escutas: reabrir na mesma hora devolve "ocupado".
            Handler(Looper.getMainLooper()).postDelayed({
                if (recognizer === speech) runCatching { speech.startListening(intent) }
            }, 400)
        }
        speech.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    heardState.value = text
                    onText(text)
                }
                if (continuous) again() else listeningState.value = false
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { heardState.value = it }
            }

            override fun onError(error: Int) {
                val silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                if (continuous && (silence || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY)) return again()
                listeningState.value = false
                Log.w(TAG, "Reconhecimento de voz falhou: $error")
                problemState.value = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Não ouvi nada. Tente de novo."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                        "O reconhecimento de voz deste aparelho precisa de internet."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Sem permissão de microfone neste aparelho."
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                        "O reconhecimento de voz deste aparelho não tem este idioma."
                    else -> "O reconhecimento de voz falhou (erro $error)."
                }
            }

            override fun onReadyForSpeech(params: Bundle?) {
                listeningState.value = true
            }

            override fun onEndOfSpeech() = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        listeningState.value = true
        return runCatching { speech.startListening(intent) }.onFailure { stopListening() }.isSuccess
    }

    fun stopListening() {
        val old = recognizer
        recognizer = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
        listeningState.value = false
    }

    companion object {
        private const val TAG = "SynandVoice"

        fun available(context: Context): Boolean =
            runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

        /** Sem acento, minúsculo, sem pontuação: "Início!" vira "inicio". */
        fun normalize(text: String): String =
            Normalizer.normalize(text.lowercase(Locale("pt", "BR")), Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
                .replace(Regex("[^a-z0-9 ]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()

        /** Primeiro os comandos da pessoa, depois os prontos. */
        fun understand(raw: String, own: List<NextVoiceCommand>): VoiceCommand {
            val said = " ${normalize(raw)} "
            val mine = own.filter { it.enabled && normalize(it.phrase).isNotEmpty() }
                .sortedByDescending { it.phrase.length }
                .firstOrNull { " ${normalize(it.phrase)} " in said } ?: return parse(raw)
            // "Abrir um app" criado pela pessoa não tem nome de app; a câmera era a única opção na 0.8.0.
            return VoiceCommand(mine.action, if (mine.action == VoiceAction.OPEN_APP) mine.argument else "", raw)
        }

        /** Entende o comando falado, em português ou inglês. A ordem importa: frases longas antes das curtas. */
        fun parse(raw: String): VoiceCommand {
            val text = normalize(raw)
            fun command(action: VoiceAction, argument: String = "") = VoiceCommand(action, argument, raw)
            fun has(vararg parts: String) = parts.any { it in text }
            // A palavra inteira, para "play" não aparecer dentro de "display".
            fun word(vararg words: String) = words.any { " $it " in " $text " }
            return when {
                text.isEmpty() -> command(VoiceAction.UNKNOWN)
                listOf("abrir ", "abre ", "abra ", "open ").any(text::startsWith) ->
                    command(VoiceAction.OPEN_APP, raw.trim().substringAfter(' ').trim())
                has("encerrar", "terminar sessao", "fechar sessao", "desconect", "end session", "disconnect") -> command(VoiceAction.END_SESSION)
                word("conectar", "conecte", "connect") -> command(VoiceAction.CONNECT)
                has("backup") -> command(VoiceAction.BACKUP)
                word("bateria", "battery") -> command(VoiceAction.BATTERY)
                word("alarme", "alarm") -> command(VoiceAction.ALARM)
                word("vibrar", "vibre", "vibrate") -> command(VoiceAction.VIBRATE)
                word("ajuda", "socorro", "help") -> command(VoiceAction.HELP)
                has("lanterna", "flashlight") && has("deslig", "apag", " off") -> command(VoiceAction.TORCH_OFF)
                has("lanterna", "flashlight") -> command(VoiceAction.TORCH_ON)
                has("volume") && has("aument", "mais", "sobe", "subir", "up") -> command(VoiceAction.VOLUME_UP)
                has("volume") && has("diminu", "menos", "baixa", "down") -> command(VoiceAction.VOLUME_DOWN)
                has("tirar do silencioso", "tirar do mudo", "ligar o som", "unmute") -> command(VoiceAction.UNMUTE)
                word("mudo", "silencio", "silenciar", "mute") || has("sem som") -> command(VoiceAction.MUTE)
                word("proxima", "proximo", "avancar", "next") -> command(VoiceAction.MEDIA_NEXT)
                word("anterior", "previous") || has("voltar musica") -> command(VoiceAction.MEDIA_PREVIOUS)
                has("tocar no centro") || word("clicar", "confirmar", "tap", "click") -> command(VoiceAction.TAP_CENTER)
                word("pausar", "pausa", "pause", "tocar", "play", "continuar") -> command(VoiceAction.MEDIA_PLAY_PAUSE)
                has("para baixo", "scroll down") || word("descer") -> command(VoiceAction.SCROLL_DOWN)
                has("para cima", "subir a tela", "scroll up") -> command(VoiceAction.SCROLL_UP)
                word("bloquear", "lock") || has("travar a tela") -> command(VoiceAction.LOCK)
                word("notificacoes", "avisos", "notifications") -> command(VoiceAction.NOTIFICATIONS)
                word("recentes", "recents") || has("aplicativos abertos") -> command(VoiceAction.RECENTS)
                word("inicio", "home") || has("tela inicial") -> command(VoiceAction.HOME)
                word("voltar", "back") -> command(VoiceAction.BACK)
                else -> command(VoiceAction.UNKNOWN)
            }
        }
    }
}

// ---------------------------------------------------------------------- 38: TTS / legendas / tradução

/** Voz do Android (TTS) em pt-BR, com legenda do que foi falado. */
class NextTts(context: Context) {
    private val context = context.applicationContext
    private var engine: TextToSpeech? = null
    private val readyState = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = readyState
    private var utterance = 0

    init {
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = Locale("pt", "BR")
                engine?.setSpeechRate(1.0f)
                readyState.value = true
            } else {
                Log.w("SynandVoice", "TTS não iniciou: $status")
            }
        }
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = Unit
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = Unit
        })
    }

    /** Fala [text]; [language] "pt", "en" ou "es" troca a voz quando houver. */
    fun speak(text: String, flush: Boolean = true, language: String = "pt"): Boolean {
        val tts = engine ?: return false
        if (!readyState.value || text.isBlank()) return false
        val locale = when (language) {
            "en" -> Locale.US
            "es" -> Locale("es", "ES")
            else -> Locale("pt", "BR")
        }
        // Se a voz do idioma não estiver instalada, o Android usa a padrão e soa
        // estranho; melhor avisar no retorno do que fingir que traduziu a voz.
        val supported = tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE
        if (supported) tts.language = locale
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val result = tts.speak(text.take(1_000), mode, null, "synand-${utterance++}")
        return result == TextToSpeech.SUCCESS && supported
    }

    fun stop() {
        runCatching { engine?.stop() }
    }

    fun shutdown() {
        runCatching { engine?.shutdown() }
        engine = null
        readyState.value = false
    }
}

/**
 * Caderno de frases para a tradução falada (38). Limite honesto: tradução livre de
 * verdade pede a biblioteca ML Kit Translate (não é dependência hoje) ou internet.
 * Aqui vão as frases de viagem/casa mais comuns pt -> en/es; o resto volta como veio,
 * e a resposta diz isso. Adicionar `com.google.mlkit:translate` troca esta peça sem
 * mudar o protocolo.
 */
object Phrasebook {
    /** Separa o prefixo de idioma: "en:onde fica o banheiro" -> ("en", "onde..."). */
    fun splitPrefix(text: String): Pair<String, String> {
        val prefix = text.substringBefore(':', "").trim().lowercase()
        return if (prefix in setOf("en", "es", "pt") && text.length > prefix.length + 1) {
            prefix to text.substringAfter(':').trim()
        } else {
            "pt" to text.trim()
        }
    }

    fun translate(phrase: String, language: String): String {
        if (language == "pt") return phrase
        val key = VoiceCommands.normalize(phrase)
        val entry = PHRASES[key] ?: return phrase
        return if (language == "es") entry.second else entry.first
    }

    // Chave normalizada (sem acento) -> (inglês, espanhol).
    private val PHRASES: Map<String, Pair<String, String>> = mapOf(
        "ola" to ("Hello" to "Hola"),
        "bom dia" to ("Good morning" to "Buenos días"),
        "boa tarde" to ("Good afternoon" to "Buenas tardes"),
        "boa noite" to ("Good evening" to "Buenas noches"),
        "obrigado" to ("Thank you" to "Gracias"),
        "obrigada" to ("Thank you" to "Gracias"),
        "por favor" to ("Please" to "Por favor"),
        "com licenca" to ("Excuse me" to "Permiso"),
        "desculpe" to ("Sorry" to "Perdón"),
        "sim" to ("Yes" to "Sí"),
        "nao" to ("No" to "No"),
        "tudo bem" to ("How are you?" to "¿Cómo estás?"),
        "estou bem" to ("I am fine" to "Estoy bien"),
        "preciso de ajuda" to ("I need help" to "Necesito ayuda"),
        "chame uma ambulancia" to ("Call an ambulance" to "Llame una ambulancia"),
        "onde fica o banheiro" to ("Where is the bathroom?" to "¿Dónde está el baño?"),
        "quanto custa" to ("How much does it cost?" to "¿Cuánto cuesta?"),
        "onde fica a saida" to ("Where is the exit?" to "¿Dónde está la salida?"),
        "estou perdido" to ("I am lost" to "Estoy perdido"),
        "estou perdida" to ("I am lost" to "Estoy perdida"),
        "pode repetir" to ("Can you repeat that?" to "¿Puede repetir?"),
        "fale mais devagar" to ("Please speak slower" to "Hable más despacio"),
        "nao entendi" to ("I did not understand" to "No entendí"),
        "eu te amo" to ("I love you" to "Te quiero"),
        "feliz aniversario" to ("Happy birthday" to "Feliz cumpleaños"),
        "ate logo" to ("See you soon" to "Hasta luego"),
        "boa viagem" to ("Have a good trip" to "Buen viaje"),
        "cuidado" to ("Careful" to "Cuidado"),
        "espera um pouco" to ("Wait a moment" to "Espera un momento"),
        "ja vou" to ("I am coming" to "Ya voy"),
        "cheguei" to ("I have arrived" to "Ya llegué"),
        "a comida esta pronta" to ("Food is ready" to "La comida está lista"),
        "hora de dormir" to ("Time to sleep" to "Hora de dormir"),
        "tome o remedio" to ("Take your medicine" to "Toma tu medicina"),
    )
}

// ---------------------------------------------------------------------- 12: interfone

/**
 * Interfone entre os aparelhos: áudio PCM cru de 16 kHz mono, em trechos de 20 ms
 * (640 bytes) que cabem folgados numa Feature. Sem codec de propósito: é voz de
 * interfone, e PCM evita atraso e dependência. Meio-duplex na prática — quem fala
 * não ouve ao mesmo tempo, como interfone de prédio — para não virar eco.
 *
 * RECORD_AUDIO já está no manifesto; gravar com a tela apagada pede o serviço em
 * primeiro plano de microfone que já existe (MirrorService), ligado pelo coordenador.
 */
class Intercom(context: Context) {
    private val context = context.applicationContext
    private var recorder: AudioRecord? = null
    private var recordThread: Thread? = null
    @Volatile private var recording = false

    // Reprodução em fila/thread próprias: AudioTrack.write bloqueia até o áudio
    // tocar, e quem chama play() (thread do Link) nunca pode esperar por isso.
    private val playerLock = Any()
    @Volatile private var playerSession: PlayerSession? = null

    private class PlayerSession(val track: AudioTrack) {
        /** ~32 trechos de 20 ms; cheia, o trecho mais velho sai para não atrasar. */
        val queue = ArrayBlockingQueue<ByteArray>(32)
        @Volatile var open = true
    }

    val isRecording: Boolean get() = recording
    val isPlaying: Boolean get() = playerSession?.open == true

    /** Começa a captar e entrega cada trecho PCM para [onChunk] mandar pela rede. */
    fun startRecording(onChunk: (ByteArray) -> Unit): Boolean {
        if (recording) return true
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return false
        val record = runCatching {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE))
                .build()
        }.getOrNull() ?: return false
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        if (runCatching { record.startRecording() }.isFailure) {
            runCatching { record.release() }
            return false
        }
        recorder = record
        recording = true
        recordThread = runCatching {
            thread(name = "synand-interfone") {
                val buffer = ByteArray(FRAME_BYTES)
                while (recording) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) onChunk(buffer.copyOf(read))
                }
            }
        }.getOrElse {
            recording = false
            recorder = null
            runCatching { record.stop() }
            runCatching { record.release() }
            return false
        }
        return true
    }

    fun stopRecording() {
        recording = false
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        recordThread = null
    }

    /** Abre o alto-falante e a thread de reprodução. Devolve se abriu de verdade. */
    fun startPlayer(): Boolean = synchronized(playerLock) {
        if (playerSession?.open == true) return true
        val minBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return false
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return false
        if (track.state != AudioTrack.STATE_INITIALIZED ||
            runCatching { track.play() }.isFailure
        ) {
            runCatching { track.release() }
            return false
        }
        val session = PlayerSession(track)
        playerSession = session
        val started = runCatching {
            thread(name = "synand-interfone-alto-falante", isDaemon = true) {
                try {
                    while (session.open) {
                        val chunk = session.queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        if (!session.open) break
                        // write bloqueia aqui, na thread própria — nunca em quem chamou.
                        val written = runCatching {
                            session.track.write(chunk, 0, chunk.size)
                        }.getOrDefault(-1)
                        if (written < 0) break
                    }
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                } finally {
                    session.open = false
                    runCatching { session.track.stop() }
                    runCatching { session.track.release() }
                }
            }
        }.isSuccess
        if (!started) {
            session.open = false
            playerSession = null
            runCatching { track.stop() }
            runCatching { track.release() }
            return false
        }
        true
    }

    /**
     * Enfileira um trecho recebido para tocar. Só com o interfone já aberto
     * ([startPlayer]); sem abertura, ou acima do teto de tamanho, descarta.
     * Nunca bloqueia quem chama.
     */
    fun play(chunk: ByteArray): Boolean {
        if (chunk.isEmpty() || chunk.size > MAX_CHUNK_BYTES) return false
        val session = playerSession ?: return false
        if (!session.open) return false
        val copy = chunk.copyOf()
        if (session.queue.offer(copy)) return true
        // Fila cheia: joga o trecho mais velho fora em vez de atrasar a conversa.
        session.queue.poll()
        return session.queue.offer(copy)
    }

    fun stopPlayer() {
        val session = synchronized(playerLock) {
            val current = playerSession
            playerSession = null
            current
        } ?: return
        session.open = false
        session.queue.clear()
        // Acorda um write em andamento; quem libera o AudioTrack é a thread de
        // reprodução ao sair, para não liberar no meio da escrita.
        runCatching { session.track.stop() }
    }

    /** Feature pronta com um trecho de áudio. */
    fun featureFor(chunk: ByteArray): Message =
        Message.Feature("intercom", PHASE_AUDIO, 0, "", chunk)

    companion object {
        const val SAMPLE_RATE = 16_000
        /** 20 ms de PCM 16 bits mono a 16 kHz. */
        const val FRAME_BYTES = SAMPLE_RATE / 50 * 2
        /** Teto do trecho aceito (2 s de áudio); maior que isso é descartado. */
        const val MAX_CHUNK_BYTES = 64 * 1024
        const val PHASE_OPEN = 1L
        const val PHASE_CLOSE = 2L
        const val PHASE_TALK_REQUEST = 3L
        const val PHASE_AUDIO = 4L
    }
}

// ---------------------------------------------------------------------- 148: acessibilidade

enum class CameraGesture(val key: TvKey? = null, val button: RemoteButton? = null) {
    HEAD_LEFT(TvKey.LEFT),
    HEAD_RIGHT(TvKey.RIGHT),

    /** Aceno de sim. */
    NOD(TvKey.OK),

    /** Balanço de não. */
    SHAKE(button = RemoteButton.BACK),

    /** O rosto some por cerca de um segundo. Não é piscada: sem marcos dos olhos não dá para saber. */
    FACE_HIDDEN(button = RemoteButton.HOME),

    /** Sopro no microfone. */
    BLOW(TvKey.DOWN),
}

/**
 * Acessibilidade por câmera frontal (148), melhor esforço honesto.
 *
 * O que funciona de verdade com o que já é dependência (CameraX + o FaceDetector do
 * próprio Android): achar o rosto, acompanhar o meio dos olhos e reconhecer virar a
 * cabeça, acenar (sim), balançar (não) e rosto escondido por ~1 s. Piscada de
 * verdade exigiria marcos dos olhos (ML Kit Face Detection, que não é dependência
 * hoje) — fingir que detecta seria desonesto com quem depende disso. Sopro vem do
 * microfone ([BlowDetector]), que é confiável.
 *
 * Tudo roda no aparelho; nenhum quadro sai daqui. CAMERA já está no manifesto.
 */
class CameraAccessibility(
    context: Context,
    private val onGesture: (CameraGesture) -> Unit,
) : LifecycleOwner {
    private val context = context.applicationContext
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private var provider: ProcessCameraProvider? = null
    /** Sobe a cada start/stop: bind de uma geração velha não pode ligar tarde. */
    @Volatile private var generation = 0
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val runningState = MutableStateFlow(false)
    val running: StateFlow<Boolean> = runningState

    // Acompanhamento do rosto: thread de análise escreve, stop() limpa.
    private val trackingLock = Any()
    private var baselineX = -1f
    private var baselineY = -1f
    private var lastGestureMs = 0L
    private var faceSeenMs = 0L
    private var faceGoneSinceMs = 0L
    private var hiddenFired = false
    private val yHistory = ArrayDeque<Float>()
    private val xHistory = ArrayDeque<Float>()

    private val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(
            ResolutionSelector.Builder().setResolutionStrategy(
                ResolutionStrategy(
                    android.util.Size(640, 480),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                ),
            ).build(),
        )
        .build()

    fun start(): Boolean {
        if (runningState.value) return true
        if (context.checkSelfPermission(Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val gen = ++generation
        registry.currentState = Lifecycle.State.STARTED
        analysis.setAnalyzer(analysisExecutor) { image ->
            try {
                if (gen == generation) analyze(image, gen)
            } finally {
                image.close()
            }
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            // Parou (ou religou) antes do future completar: não liga tarde.
            if (gen != generation) return@addListener
            runCatching {
                val cameraProvider = future.get()
                provider = cameraProvider
                // Só o nosso use case: unbindAll derrubaria outros usos CameraX.
                cameraProvider.unbind(analysis)
                cameraProvider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis,
                )
                if (gen != generation) {
                    cameraProvider.unbind(analysis)
                    return@runCatching
                }
                runningState.value = true
            }.onFailure {
                if (gen == generation) runningState.value = false
                Log.w("SynandVoice", "Câmera de acessibilidade falhou", it)
            }
        }, ContextCompat.getMainExecutor(context))
        return true
    }

    fun stop() {
        generation++
        runCatching { analysis.clearAnalyzer() }
        // Só o nosso use case: unbindAll derrubaria outros usos CameraX.
        runCatching { provider?.unbind(analysis) }
        provider = null
        registry.currentState = Lifecycle.State.CREATED
        runningState.value = false
        synchronized(trackingLock) {
            baselineX = -1f
            baselineY = -1f
            lastGestureMs = 0L
            faceSeenMs = 0L
            faceGoneSinceMs = 0L
            hiddenFired = false
            yHistory.clear()
            xHistory.clear()
        }
    }

    private fun analyze(image: ImageProxy, gen: Int) {
        val bitmap = yPlaneToBitmap(image) ?: return
        val faces = arrayOfNulls<FaceDetector.Face>(1)
        val found = runCatching {
            FaceDetector(bitmap.width, bitmap.height, 1).findFaces(bitmap, faces)
        }.getOrDefault(0)
        val now = android.os.SystemClock.uptimeMillis()
        val face = faces.firstOrNull()
        synchronized(trackingLock) {
            if (gen != generation) return
            if (found == 0 || face == null || face.confidence() < 0.35f) {
                if (faceSeenMs > 0 && faceGoneSinceMs == 0L) faceGoneSinceMs = now
                // Rosto some por ~1 s e volta depois: gesto de selecionar.
                if (faceGoneSinceMs > 0 && now - faceGoneSinceMs in 900..2_500 && !hiddenFired) {
                    hiddenFired = true
                    fire(CameraGesture.FACE_HIDDEN, now, gen)
                }
                return
            }
            if (hiddenFired && faceGoneSinceMs > 0) {
                // Voltou: libera o próximo gesto de esconder.
                hiddenFired = false
            }
            faceSeenMs = now
            faceGoneSinceMs = 0
            val midpoint = android.graphics.PointF()
            face.getMidPoint(midpoint)
            val x = midpoint.x / bitmap.width
            val y = midpoint.y / bitmap.height
            if (baselineX < 0) {
                baselineX = x
                baselineY = y
                return
            }
            // A base acompanha devagar a postura, para não exigir cabeça travada.
            baselineX = baselineX * 0.98f + x * 0.02f
            baselineY = baselineY * 0.98f + y * 0.02f
            xHistory.addLast(x - baselineX)
            yHistory.addLast(y - baselineY)
            while (xHistory.size > HISTORY) xHistory.removeFirst()
            while (yHistory.size > HISTORY) yHistory.removeFirst()

            if (now - lastGestureMs < COOLDOWN_MS) return
            val dx = x - baselineX
            when {
                oscillated(yHistory, threshold = 0.045f) -> {
                    yHistory.clear()
                    fire(CameraGesture.NOD, now, gen)
                }
                oscillated(xHistory, threshold = 0.055f) -> {
                    xHistory.clear()
                    fire(CameraGesture.SHAKE, now, gen)
                }
                dx < -TURN_THRESHOLD -> fire(CameraGesture.HEAD_LEFT, now, gen)
                dx > TURN_THRESHOLD -> fire(CameraGesture.HEAD_RIGHT, now, gen)
            }
        }
    }

    /** Foi para um lado e voltou para o outro dentro da janela: aceno/balanço. */
    private fun oscillated(history: ArrayDeque<Float>, threshold: Float): Boolean {
        if (history.size < HISTORY / 2) return false
        val max = history.maxOrNull() ?: return false
        val min = history.minOrNull() ?: return false
        return max > threshold && min < -threshold
    }

    private fun fire(gesture: CameraGesture, nowMs: Long, gen: Int) {
        lastGestureMs = nowMs
        // Gesto de geração já parada não chega à tela.
        main.post { if (gen == generation) onGesture(gesture) }
    }

    /** Plano de brilho (Y) vira Bitmap RGB_565 pequeno, formato que o FaceDetector pede. */
    private fun yPlaneToBitmap(image: ImageProxy): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        val step = maxOf(1, width / TARGET_WIDTH)
        val outWidth = (width / step).let { if (it % 2 == 0) it else it - 1 }
        val outHeight = height / step
        if (outWidth < 40 || outHeight < 40) return null
        val buffer = plane.buffer.duplicate()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val pixels = IntArray(outWidth * outHeight)
        for (row in 0 until outHeight) {
            val sourceRow = row * step
            for (col in 0 until outWidth) {
                val index = sourceRow * rowStride + col * step * pixelStride
                val gray = if (index < buffer.capacity()) buffer.get(index).toInt() and 0xFF else 0
                pixels[row * outWidth + col] =
                    (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
            }
        }
        val full = Bitmap.createBitmap(pixels, outWidth, outHeight, Bitmap.Config.ARGB_8888)
        // FaceDetector exige RGB_565.
        return full.copy(Bitmap.Config.RGB_565, false)
    }

    private companion object {
        const val TARGET_WIDTH = 320
        const val HISTORY = 18
        const val COOLDOWN_MS = 900L
        const val TURN_THRESHOLD = 0.16f
    }
}

/**
 * Sopro no microfone: som forte e grave (poucas passagens por zero) por ~300 ms.
 * É o gesto mais confiável dos três para quem tem pouca mobilidade.
 */
class BlowDetector(
    context: Context,
    private val onBlow: () -> Unit,
) {
    private val context = context.applicationContext
    @Volatile private var running = false
    private var recorder: AudioRecord? = null
    private val main = Handler(Looper.getMainLooper())

    fun start(): Boolean {
        if (running) return true
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return false
        val record = runCatching {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE))
                .build()
        }.getOrNull() ?: return false
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        if (runCatching { record.startRecording() }.isFailure) {
            runCatching { record.release() }
            return false
        }
        recorder = record
        running = true
        val started = runCatching {
            thread(name = "synand-sopro") {
                val buffer = ShortArray(FRAME_SAMPLES)
                var strongFrames = 0
                var lastFiredMs = 0L
                while (running) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    var sumSquares = 0.0
                    var crossings = 0
                    for (i in 0 until read) {
                        val sample = buffer[i].toDouble()
                        sumSquares += sample * sample
                        if (i > 0 && (buffer[i - 1] < 0) != (buffer[i] < 0)) crossings++
                    }
                    val rms = sqrt(sumSquares / read)
                    val crossingRate = crossings.toDouble() / read
                    // Sopro: alto (RMS grande) e grave (poucas passagens por zero).
                    // Fala tem RMS menor e muito mais passagens.
                    val blowing = rms > 2_500 && crossingRate < 0.08
                    strongFrames = if (blowing) strongFrames + 1 else 0
                    val now = android.os.SystemClock.uptimeMillis()
                    if (strongFrames >= FRAMES_NEEDED && now - lastFiredMs > 1_500) {
                        lastFiredMs = now
                        strongFrames = 0
                        main.post { onBlow() }
                    }
                }
            }
        }.isSuccess
        if (!started) {
            running = false
            recorder = null
            runCatching { record.stop() }
            runCatching { record.release() }
            return false
        }
        return true
    }

    fun stop() {
        running = false
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
    }

    /** Ajuste fino se o microfone do aparelho for sensível demais ou de menos. */
    companion object {
        const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 800 // 50 ms
        private const val FRAMES_NEEDED = 6 // ~300 ms de sopro
    }
}

/** Resumo honesto do que cada peça de voz consegue neste aparelho. */
fun voiceCapabilities(context: Context): List<String> = listOf(
    "Comandos por voz pt-BR: " +
        if (VoiceCommands.available(context)) "disponível" else "sem serviço de reconhecimento",
    "Microfone: " +
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) "permitido" else "sem permissão",
    "Câmera frontal: " +
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)) {
            "presente"
        } else {
            "ausente"
        },
    "Piscada: não detectada (exige marcos faciais); rosto escondido e sopro fazem o papel",
)
