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
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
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
 * Permissões: RECORD_AUDIO e CAMERA já estão no manifesto. Para o reconhecedor de
 * voz aparecer no Android 11+, o coordenador precisa declarar no manifesto:
 * `<queries><intent><action android:name="android.speech.RecognitionService"/></intent></queries>`
 * e, para o TTS, a ação `android.intent.action.TTS_SERVICE`. Sem isso,
 * SpeechRecognizer.isRecognitionAvailable pode devolver false mesmo havendo serviço.
 */
class NextVoice(
    context: Context,
    /** Legenda para a tela mostrar (38). */
    private val onCaption: (String) -> Unit = {},
    /** Comando de voz entendido neste aparelho, para a tela reagir se quiser. */
    private val onVoiceCommand: (VoiceCommand) -> Unit = {},
    /** Gesto de acessibilidade entendido (148). */
    private val onGesture: (CameraGesture) -> Unit = {},
    /** O outro aparelho pediu para falar no interfone. */
    private val onTalkRequest: () -> Unit = {},
) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    val voice = VoiceCommands(context) { command ->
        onVoiceCommand(command)
        execute(command)
    }
    val tts = NextTts(context)
    val intercom = Intercom(context)
    val cameraAccess = CameraAccessibility(context, onGesture)
    val blow = BlowDetector(context) { onGesture(CameraGesture.BLOW) }

    private val captionState = MutableStateFlow("")
    /** Última legenda recebida ou falada, para a tela observar. */
    val caption: StateFlow<String> = captionState

    /** Devolve true se o kind era desta frente. Pode ser chamado de qualquer thread. */
    fun handle(feature: Message.Feature, reply: (Message) -> Unit): Boolean {
        when (feature.kind) {
            "voice-listen" -> main.post {
                val ok = if (feature.a == 1L) voice.startListening() else {
                    voice.stopListening()
                    true
                }
                reply(
                    Message.Feature(
                        "voice-result", feature.a, if (ok) 1 else 0,
                        when {
                            feature.a != 1L -> "Parei de ouvir."
                            ok -> "Ouvindo… fale o comando."
                            !VoiceCommands.available(context) ->
                                "Este aparelho não tem reconhecimento de voz instalado."
                            else -> "Sem permissão de microfone neste aparelho."
                        },
                    ),
                )
            }
            "voice-cmd" -> main.post {
                val command = VoiceCommands.parse(feature.text)
                val detail = execute(command)
                onVoiceCommand(command)
                reply(
                    Message.Feature(
                        "voice-result", command.action.ordinal.toLong(),
                        if (command.action == VoiceAction.UNKNOWN) 0 else 1, detail,
                    ),
                )
            }
            "tts" -> main.post {
                showCaption(feature.text)
                val ok = tts.speak(feature.text, flush = feature.a == 1L)
                reply(
                    Message.Feature(
                        "tts-result", feature.a, if (ok) 1 else 0,
                        if (ok) "Falando aqui." else "A voz do Android ainda não está pronta aqui.",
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
                val ok = tts.speak(translated, flush = true, language = language)
                reply(
                    Message.Feature(
                        "tts-result", 0, if (ok) 1 else 0,
                        if (translated == phrase && language != "pt") {
                            "Frase fora do caderno de frases; falei como veio. Tradução livre pede a biblioteca de tradução."
                        } else {
                            "Falando: $translated"
                        },
                    ),
                )
            }
            "intercom" -> when (feature.a) {
                Intercom.PHASE_OPEN -> {
                    intercom.startPlayer()
                    reply(Message.Feature("intercom-result", feature.a, 1, "Alto-falante aberto."))
                }
                Intercom.PHASE_CLOSE -> {
                    intercom.stopPlayer()
                    intercom.stopRecording()
                    reply(Message.Feature("intercom-result", feature.a, 1, "Interfone fechado."))
                }
                Intercom.PHASE_TALK_REQUEST -> main.post {
                    onTalkRequest()
                    reply(Message.Feature("intercom-result", feature.a, 1, "Pedido mostrado aqui."))
                }
                Intercom.PHASE_AUDIO -> {
                    intercom.play(feature.data)
                    // Sem resposta por trecho: seria uma mensagem para cada 20 ms.
                }
                else -> return false
            }
            "a11y-cam" -> main.post {
                val ok = if (feature.a == 1L) cameraAccess.start() else {
                    cameraAccess.stop()
                    blow.stop()
                    true
                }
                if (feature.a == 1L && ok) blow.start()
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
            else -> return false
        }
        return true
    }

    fun stopAll() {
        main.post {
            voice.stopListening()
            tts.stop()
            cameraAccess.stop()
            blow.stop()
        }
        intercom.stopPlayer()
        intercom.stopRecording()
    }

    private fun showCaption(text: String) {
        captionState.value = text
        onCaption(text)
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
                // Reaproveita o pedido de ajuda do NextHost por fora: aqui só avisa.
                "Pedido de ajuda anotado."
            }
            VoiceAction.END_SESSION -> "Encerrar a sessão é com quem coordena."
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
}

// ---------------------------------------------------------------------- 29: voz pt-BR

enum class VoiceAction {
    BACK, HOME, RECENTS, NOTIFICATIONS, LOCK, OPEN_APP,
    TORCH_ON, TORCH_OFF, VOLUME_UP, VOLUME_DOWN, MUTE,
    MEDIA_PLAY_PAUSE, MEDIA_NEXT, MEDIA_PREVIOUS,
    SCROLL_DOWN, SCROLL_UP, TAP_CENTER, HELP, END_SESSION, UNKNOWN,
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
class VoiceCommands(
    context: Context,
    private val onCommand: (VoiceCommand) -> Unit,
) {
    private val context = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private val listeningState = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = listeningState

    /** Último texto ouvido (parcial ou final), para a tela mostrar. */
    private val heardState = MutableStateFlow("")
    val heard: StateFlow<String> = heardState

    fun startListening(): Boolean {
        if (!available(context)) return false
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        stopListening()
        val speech = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = speech
        speech.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                listeningState.value = false
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    heardState.value = text
                    onCommand(parse(text))
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.let { heardState.value = it }
            }

            override fun onError(error: Int) {
                listeningState.value = false
                Log.w(TAG, "Reconhecimento de voz falhou: $error")
            }

            override fun onReadyForSpeech(params: Bundle?) {
                listeningState.value = true
            }

            override fun onEndOfSpeech() {
                listeningState.value = false
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        return runCatching {
            speech.startListening(intent)
            true
        }.getOrDefault(false)
    }

    fun stopListening() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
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

        /** Entende o comando falado. Ordem importa: frases longas antes das curtas. */
        fun parse(raw: String): VoiceCommand {
            val text = normalize(raw)
            fun command(action: VoiceAction, argument: String = "") =
                VoiceCommand(action, argument, raw)
            return when {
                text.isEmpty() -> command(VoiceAction.UNKNOWN)
                text.startsWith("abrir ") || text.startsWith("abre ") || text.startsWith("abra ") ->
                    command(
                        VoiceAction.OPEN_APP,
                        raw.substringAfter(' ').trim(),
                    )
                "encerrar" in text || "terminar sessao" in text || "fechar sessao" in text ->
                    command(VoiceAction.END_SESSION)
                "ajuda" in text || "socorro" in text -> command(VoiceAction.HELP)
                "lanterna" in text && ("deslig" in text || "apag" in text) ->
                    command(VoiceAction.TORCH_OFF)
                "lanterna" in text -> command(VoiceAction.TORCH_ON)
                "volume" in text && ("aument" in text || "mais" in text || "sobe" in text || "subir" in text) ->
                    command(VoiceAction.VOLUME_UP)
                "volume" in text && ("diminu" in text || "menos" in text || "baixa" in text || "baixar" in text) ->
                    command(VoiceAction.VOLUME_DOWN)
                "mudo" in text || "silencio" in text || "sem som" in text -> command(VoiceAction.MUTE)
                "proxima" in text || "proximo" in text || "avancar" in text ->
                    command(VoiceAction.MEDIA_NEXT)
                "anterior" in text || "voltar musica" in text -> command(VoiceAction.MEDIA_PREVIOUS)
                "pausar" in text || "pausa" in text || "tocar" in text || "play" in text ||
                    "continuar" in text -> command(VoiceAction.MEDIA_PLAY_PAUSE)
                "rolar para baixo" in text || "descer" in text || "para baixo" in text ->
                    command(VoiceAction.SCROLL_DOWN)
                "rolar para cima" in text || "subir a tela" in text || "para cima" in text ->
                    command(VoiceAction.SCROLL_UP)
                "tocar no centro" in text || "clicar" in text || "confirmar" in text ->
                    command(VoiceAction.TAP_CENTER)
                "bloquear" in text || "travar a tela" in text -> command(VoiceAction.LOCK)
                "notificacoes" in text || "avisos" in text -> command(VoiceAction.NOTIFICATIONS)
                "recentes" in text || "aplicativos abertos" in text -> command(VoiceAction.RECENTS)
                "inicio" in text || "tela inicial" in text || "home" in text ->
                    command(VoiceAction.HOME)
                "voltar" in text -> command(VoiceAction.BACK)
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
    private var player: AudioTrack? = null

    val isRecording: Boolean get() = recording
    val isPlaying: Boolean get() = player != null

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
        recorder = record
        recording = true
        record.startRecording()
        recordThread = thread(name = "synand-interfone") {
            val buffer = ByteArray(FRAME_BYTES)
            while (recording) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) onChunk(buffer.copyOf(read))
            }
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

    fun startPlayer() {
        if (player != null) return
        val minBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        player = runCatching {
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
                .apply { play() }
        }.getOrNull()
    }

    /** Toca um trecho recebido; abre o alto-falante se ainda estiver fechado. */
    fun play(chunk: ByteArray) {
        if (chunk.isEmpty()) return
        if (player == null) startPlayer()
        runCatching { player?.write(chunk, 0, chunk.size) }
    }

    fun stopPlayer() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    /** Feature pronta com um trecho de áudio. */
    fun featureFor(chunk: ByteArray): Message =
        Message.Feature("intercom", PHASE_AUDIO, 0, "", chunk)

    companion object {
        const val SAMPLE_RATE = 16_000
        /** 20 ms de PCM 16 bits mono a 16 kHz. */
        const val FRAME_BYTES = SAMPLE_RATE / 50 * 2
        const val PHASE_OPEN = 1L
        const val PHASE_CLOSE = 2L
        const val PHASE_TALK_REQUEST = 3L
        const val PHASE_AUDIO = 4L
    }
}

// ---------------------------------------------------------------------- 148: acessibilidade

enum class CameraGesture {
    /** Cabeça para a esquerda / direita: navegar. */
    HEAD_LEFT, HEAD_RIGHT,
    /** Aceno (sim): confirmar. */
    NOD,
    /** Balanço (não): cancelar/voltar. */
    SHAKE,
    /** Rosto some por um instante (olhos fechados por 1 s, mão na frente): selecionar.
     *  Não é detecção de piscada de verdade — sem marcos faciais não há como saber
     *  se o olho fechou; o gesto honesto é "sumiu e voltou". */
    FACE_HIDDEN,
    /** Sopro no microfone: ação alternativa. */
    BLOW,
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
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val runningState = MutableStateFlow(false)
    val running: StateFlow<Boolean> = runningState

    // Acompanhamento do rosto, só na thread de análise.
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
        registry.currentState = Lifecycle.State.STARTED
        analysis.setAnalyzer(analysisExecutor) { image ->
            try {
                analyze(image)
            } finally {
                image.close()
            }
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            runCatching {
                val cameraProvider = future.get()
                provider = cameraProvider
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis,
                )
                runningState.value = true
            }.onFailure { Log.w("SynandVoice", "Câmera de acessibilidade falhou", it) }
        }, ContextCompat.getMainExecutor(context))
        return true
    }

    fun stop() {
        runCatching { provider?.unbindAll() }
        provider = null
        registry.currentState = Lifecycle.State.CREATED
        runningState.value = false
        baselineX = -1f
        baselineY = -1f
        yHistory.clear()
        xHistory.clear()
    }

    private fun analyze(image: ImageProxy) {
        val bitmap = yPlaneToBitmap(image) ?: return
        val faces = arrayOfNulls<FaceDetector.Face>(1)
        val found = runCatching {
            FaceDetector(bitmap.width, bitmap.height, 1).findFaces(bitmap, faces)
        }.getOrDefault(0)
        val now = android.os.SystemClock.uptimeMillis()
        val face = faces.firstOrNull()
        if (found == 0 || face == null || face.confidence() < 0.35f) {
            if (faceSeenMs > 0 && faceGoneSinceMs == 0L) faceGoneSinceMs = now
            // Rosto some por ~1 s e volta depois: gesto de selecionar.
            if (faceGoneSinceMs > 0 && now - faceGoneSinceMs in 900..2_500 && !hiddenFired) {
                hiddenFired = true
                fire(CameraGesture.FACE_HIDDEN, now)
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
                fire(CameraGesture.NOD, now)
            }
            oscillated(xHistory, threshold = 0.055f) -> {
                xHistory.clear()
                fire(CameraGesture.SHAKE, now)
            }
            dx < -TURN_THRESHOLD -> fire(CameraGesture.HEAD_LEFT, now)
            dx > TURN_THRESHOLD -> fire(CameraGesture.HEAD_RIGHT, now)
        }
    }

    /** Foi para um lado e voltou para o outro dentro da janela: aceno/balanço. */
    private fun oscillated(history: ArrayDeque<Float>, threshold: Float): Boolean {
        if (history.size < HISTORY / 2) return false
        val max = history.maxOrNull() ?: return false
        val min = history.minOrNull() ?: return false
        return max > threshold && min < -threshold
    }

    private fun fire(gesture: CameraGesture, nowMs: Long) {
        lastGestureMs = nowMs
        main.post { onGesture(gesture) }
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
        recorder = record
        running = true
        record.startRecording()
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
