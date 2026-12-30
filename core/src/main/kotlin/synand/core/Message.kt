package synand.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

const val PROTOCOL_VERSION = 1

/** Mensagens trocadas depois que a conexão criptografada está de pé. */
sealed interface Message {
    /** Primeira mensagem de quem conecta. [token] só vai no pareamento. */
    class Hello(val version: Int, val device: DeviceInfo, val listenPort: Int, val token: ByteArray?) : Message
    class Welcome(val device: DeviceInfo) : Message
    data class Denied(val reason: DenyReason) : Message

    /** Quem vai assistir pede a tela, informando o tamanho útil da própria tela. */
    /** [singleApp]: quem é visto escolhe um app só. Os toques não valem, porque cairiam no lugar errado. */
    data class StartMirror(val maxLong: Int, val maxShort: Int, val singleApp: Boolean = false) : Message
    data class HostState(val awaitingConsent: Boolean, val controlEnabled: Boolean) : Message
    class VideoConfig(val width: Int, val height: Int, val sps: ByteArray, val pps: ByteArray) : Message
    class VideoFrame(val ptsUs: Long, val key: Boolean, val data: ByteArray) : Message
    data object RequestKeyFrame : Message

    /** [x] e [y] vão de 0 a 65535, proporcionais à imagem, para não depender da resolução do vídeo. */
    data class Touch(val action: TouchAction, val pointer: Int, val x: Int, val y: Int, val timeMs: Long) : Message
    data class Press(val button: RemoteButton) : Message
    data class Dim(val on: Boolean) : Message

    /** Apaga e bloqueia a tela espelhada. */
    data object Lock : Message
    data class End(val reason: EndReason) : Message
    data object KeepAlive : Message

    // Daqui para baixo são extensões posteriores à 0.2.0. Aparelho antigo ignora os tipos
    // que não conhece (ver Unknown), então o PROTOCOL_VERSION continua 1.
    data class Ping(val seq: Long, val sentMs: Long) : Message
    data class Pong(val seq: Long, val sentMs: Long) : Message
    data object StatusRequest : Message
    data class Status(
        val battery: Int,
        val charging: Boolean,
        val appVersion: String,
        val kind: DeviceKind,
        val storageFreeMb: Long,
        val ramFreeMb: Long,
        val wifiDbm: Int,
        val uptimeMin: Long,
        /** Temperatura da bateria em décimos de grau; null quando o aparelho não informa. */
        val temperatureTenths: Int? = null,
    ) : Message
    data class TextInput(val action: TextAction, val text: String) : Message
    data class Clipboard(val text: String) : Message
    data object ClipboardRequest : Message
    /** [print]: quem recebe abre a impressão do Android com o arquivo. */
    data class FileOffer(val id: Long, val name: String, val size: Long, val mime: String, val print: Boolean = false) : Message
    class FileChunk(val id: Long, val offset: Long, val data: ByteArray) : Message
    data class FileAck(val id: Long, val nextOffset: Long) : Message
    data class FileResult(val id: Long, val state: FileState, val message: String) : Message
    class AudioConfig(val sampleRate: Int, val channels: Int, val csd: ByteArray) : Message
    class AudioFrame(val ptsUs: Long, val data: ByteArray) : Message
    data class SetAudio(val enabled: Boolean) : Message
    data class AudioState(val enabled: Boolean, val reason: String) : Message
    data object Invert : Message
    data object InvertAccepted : Message
    data object Ring : Message
    /** [pressure] vai de 0 a 255 e só varia com caneta; dedo manda sempre o valor cheio. */
    data class Pointer(
        val action: PointerAction, val x: Int, val y: Int, val color: Int, val pressure: Int = FULL_PRESSURE,
    ) : Message
    /** [maxFps] 0 deixa os quadros por segundo livres. */
    data class Quality(val maxBitrateKbps: Int, val maxLong: Int, val maxShort: Int, val maxFps: Int = 0) : Message
    data class Orientation(val mode: OrientationMode) : Message
    data class Recording(val on: Boolean) : Message
    /** Brilho da tela espelhada: 0 apaga (privacidade), 1 é o normal. A captura não muda. */
    data class DimLevel(val level: Float) : Message
    data class RemoteKey(val key: TvKey) : Message

    // Daqui para baixo, 0.4.0. Só vão para quem anuncia o recurso em Caps.
    /** Volume e brilho atuais, em porcentagem; -1 quando não dá para mudar. */
    data class Levels(val volume: Int, val brightness: Int) : Message
    data class SetVolume(val percent: Int) : Message
    data class SetBrightness(val percent: Int) : Message
    data object AppListRequest : Message
    data class AppList(val apps: List<AppEntry>) : Message
    data class OpenApp(val packageName: String) : Message

    /** Liga ou desliga o envio de [MediaState] enquanto os controles de mídia estão abertos. */
    data class MediaWatch(val on: Boolean) : Message
    data class MediaState(
        /** Falso quando falta o acesso às notificações: aí só as teclas de mídia funcionam. */
        val access: Boolean,
        val app: String = "",
        val title: String = "",
        val artist: String = "",
        val playing: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val canSeek: Boolean = false,
        /** Botões próprios do player, como legenda e faixa de áudio, quando ele os oferece ao Android. */
        val extras: List<MediaExtra> = emptyList(),
    ) : Message
    data class MediaCommand(val action: MediaAction, val positionMs: Long = 0, val extra: String = "") : Message

    data class NotificationWatch(val on: Boolean) : Message
    data class NotificationAccess(val state: NotificationSharing) : Message
    data class NotificationPosted(val key: String, val app: String, val title: String, val text: String) : Message
    data class NotificationRemoved(val key: String) : Message
    data class NotificationOpen(val key: String) : Message

    /** Onde está o cursor de quem controla, para desenhar na tela controlada. */
    data class Cursor(val x: Int, val y: Int, val visible: Boolean) : Message

    // Daqui para baixo, 0.5.0. Também só vão para quem anuncia o recurso em Caps.
    /** "Toque aqui": quem ajuda aponta um lugar e a pessoa do outro lado é que toca. */
    data class Highlight(val x: Int, val y: Int) : Message

    /** Pede só o som, sem a imagem. */
    data object StartAudio : Message

    /** Pede para o outro aparelho abrir a tela ou o som deste, ou assumir a sessão com [fingerprint]. */
    data class Invite(val mode: InviteMode, val fingerprint: String = "") : Message
    data class InviteReply(val answer: InviteAnswer) : Message

    /** Quem controla autoriza outro aparelho, também pareado aqui, a continuar a sessão no lugar dele. */
    data class HandOver(val fingerprint: String) : Message
    data class HandOverReply(val ready: Boolean) : Message

    // Daqui para baixo, 0.7.0.
    /** Pede a câmera em vez da tela. Quem está com o outro aparelho confirma. */
    data class StartCamera(val front: Boolean) : Message
    data class CameraControl(val action: CameraAction) : Message

    /** Controlar sem imagem, para quando a conexão não aguenta vídeo. Também pede confirmação. */
    data object StartRemote : Message

    /** O Não Perturbe foi ligado ou desligado no outro aparelho. */
    data class Focus(val on: Boolean) : Message

    /** Papéis de parede do dia e da noite, em JPEG, e quando cada um começa. */
    class Look(val schedule: LookSchedule, val day: ByteArray, val night: ByteArray) : Message

    /** Recurso da versão nova: [kind] nomeia a ação; [a]/[b] e [text] carregam os parâmetros. Só vai para quem anuncia Caps.NEXT. */
    class Feature(val kind: String, val a: Long = 0, val b: Long = 0, val text: String = "", val data: ByteArray = ByteArray(0)) : Message

    /** Tipo que esta versão não conhece; é ignorado para permitir versões diferentes nos dois aparelhos. */
    data class Unknown(val type: Int) : Message
}

/** COMPUTER vai no fim: ordinal novo, e aparelho antigo lê como UNKNOWN sem quebrar. */
enum class DeviceKind { PHONE, TABLET, TV, UNKNOWN, COMPUTER }

/** Recursos que um aparelho anuncia na apresentação. Aparelho antigo anuncia 0. */
object Caps {
    const val STATUS = 1
    const val AUDIO = 2
    const val FILES = 4
    const val CLIPBOARD = 8
    const val KEYBOARD = 16
    const val POINTER = 32
    const val GUEST = 64
    const val TV_REMOTE = 128
    const val INVERT = 256
    const val QUICK = 512
    const val MEDIA = 1024
    const val NOTIFICATIONS = 2048
    const val CURSOR = 4096
    const val HELP = 8192
    const val SPEAKER = 16_384
    const val INVITE = 32_768
    const val HANDOVER = 65_536
    const val SINGLE_APP = 131_072
    const val CAMERA = 262_144
    const val REMOTE_ONLY = 524_288
    const val PRINT = 1_048_576
    const val SCAN = 2_097_152
    const val FOCUS = 4_194_304
    const val LOOK = 8_388_608
    const val NEXT = 16_777_216
    const val ALL = STATUS or AUDIO or FILES or CLIPBOARD or KEYBOARD or POINTER or GUEST or TV_REMOTE or INVERT or
        QUICK or MEDIA or NOTIFICATIONS or CURSOR or HELP or SPEAKER or INVITE or HANDOVER or
        SINGLE_APP or CAMERA or REMOTE_ONLY or PRINT or SCAN or FOCUS or LOOK or NEXT
}

const val FULL_PRESSURE = 255

data class AppEntry(val packageName: String, val label: String)
data class MediaExtra(val id: String, val label: String)

/** Como um aparelho se apresenta ao outro. Os campos novos vão no fim e são opcionais no fio. */
data class DeviceInfo(
    val name: String,
    val isTablet: Boolean,
    val kind: DeviceKind = if (isTablet) DeviceKind.TABLET else DeviceKind.PHONE,
    val appVersion: String = "",
    val capabilities: Int = 0,
) {
    fun has(capability: Int) = capabilities and capability != 0
}

enum class DenyReason { NOT_PAIRED, INCOMPATIBLE_VERSION }
enum class EndReason { FINISHED, CONSENT_DENIED, BUSY, SCREEN_CAPTURE_STOPPED, FAILED }
enum class TouchAction { DOWN, MOVE, UP }
enum class RemoteButton { BACK, HOME, RECENTS, NOTIFICATIONS }
enum class TextAction { INSERT, BACKSPACE, ENTER }
enum class FileState { ACCEPTED, REJECTED, DONE, ERROR, CANCELLED }
enum class PointerAction { BEGIN, MOVE, END, CLEAR }
enum class OrientationMode { FREE, PORTRAIT, LANDSCAPE }
enum class TvKey { UP, DOWN, LEFT, RIGHT, OK, VOLUME_UP, VOLUME_DOWN, MUTE, PLAY_PAUSE, MENU }

enum class MediaAction { PLAY_PAUSE, PREVIOUS, NEXT, REWIND, FORWARD, SEEK, EXTRA }
enum class CameraAction { SWITCH, TORCH_ON, TORCH_OFF }

/** SCAN abre no outro aparelho a tela de digitalizar, e as páginas voltam como arquivo. */
enum class InviteMode { WATCH, LISTEN, CONTINUE, SCAN }
enum class InviteAnswer { OPENED, NEEDS_TAP, BUSY, UNKNOWN_DEVICE }
enum class NotificationSharing { ON, OFF_THERE, NEEDS_PERMISSION }

/** Formato no fio: tipo (1 byte), tamanho (4 bytes) e conteúdo. */
object Wire {
    const val MAX_HANDSHAKE_BYTES = 4 * 1024
    const val MAX_MESSAGE_BYTES = 8 * 1024 * 1024

    /** Cada papel de parede; os dois cabem com folga numa mensagem. */
    const val MAX_LOOK_BYTES = 3 * 1024 * 1024

    fun encode(message: Message): ByteArray {
        val body = ByteArrayOutputStream()
        val out = DataOutputStream(body)
        val type = writeBody(message, out)
        val packet = ByteArrayOutputStream(body.size() + 5)
        DataOutputStream(packet).apply {
            writeByte(type)
            writeInt(body.size())
            body.writeTo(this)
        }
        return packet.toByteArray()
    }

    /** Tamanho aproximado no fio, só para estatísticas de tráfego. */
    fun encodedSize(message: Message): Int = when (message) {
        is Message.VideoFrame -> message.data.size + 14
        is Message.AudioFrame -> message.data.size + 13
        is Message.FileChunk -> message.data.size + 21
        is Message.Look -> message.day.size + message.night.size + 13
        else -> 64
    }

    @Throws(IOException::class)
    fun read(input: DataInputStream, maxBytes: Int = MAX_MESSAGE_BYTES): Message {
        val type = input.readUnsignedByte()
        val size = input.readInt()
        if (size !in 0..maxBytes) throw IOException("Mensagem de tamanho inválido: $size")
        val body = ByteArray(size).also { input.readFully(it) }
        return readBody(type, DataInputStream(ByteArrayInputStream(body)), size)
    }

    private fun writeBody(message: Message, out: DataOutputStream): Int = when (message) {
        is Message.Hello -> {
            out.writeShort(message.version)
            out.writeUTF(message.device.name)
            out.writeShort(message.listenPort)
            out.writeBlob(message.token ?: ByteArray(0))
            out.writeBoolean(message.device.isTablet)
            out.writeDeviceTail(message.device)
            1
        }
        is Message.Welcome -> {
            out.writeUTF(message.device.name)
            out.writeBoolean(message.device.isTablet)
            out.writeDeviceTail(message.device)
            2
        }
        is Message.Denied -> { out.writeByte(message.reason.ordinal); 3 }
        is Message.StartMirror -> {
            out.writeShort(message.maxLong)
            out.writeShort(message.maxShort)
            out.writeBoolean(message.singleApp)
            4
        }
        is Message.HostState -> {
            out.writeBoolean(message.awaitingConsent)
            out.writeBoolean(message.controlEnabled)
            5
        }
        is Message.VideoConfig -> {
            out.writeShort(message.width)
            out.writeShort(message.height)
            out.writeBlob(message.sps)
            out.writeBlob(message.pps)
            6
        }
        is Message.VideoFrame -> {
            out.writeLong(message.ptsUs)
            out.writeBoolean(message.key)
            out.write(message.data)
            7
        }
        is Message.RequestKeyFrame -> 8
        is Message.Touch -> {
            out.writeByte(message.action.ordinal)
            out.writeByte(message.pointer)
            out.writeShort(message.x)
            out.writeShort(message.y)
            out.writeLong(message.timeMs)
            9
        }
        is Message.Press -> { out.writeByte(message.button.ordinal); 10 }
        is Message.Dim -> { out.writeBoolean(message.on); 11 }
        is Message.End -> { out.writeByte(message.reason.ordinal); 12 }
        is Message.KeepAlive -> 13
        is Message.Lock -> 14
        is Message.Ping -> { out.writeLong(message.seq); out.writeLong(message.sentMs); 15 }
        is Message.Pong -> { out.writeLong(message.seq); out.writeLong(message.sentMs); 16 }
        is Message.StatusRequest -> 17
        is Message.Status -> {
            out.writeByte(message.battery)
            out.writeBoolean(message.charging)
            out.writeUTF(message.appVersion.take(24))
            out.writeByte(message.kind.ordinal)
            out.writeLong(message.storageFreeMb)
            out.writeLong(message.ramFreeMb)
            out.writeShort(message.wifiDbm)
            out.writeLong(message.uptimeMin)
            out.writeShort(message.temperatureTenths ?: NO_TEMPERATURE)
            18
        }
        is Message.TextInput -> { out.writeByte(message.action.ordinal); out.writeUTF(message.text.take(4000)); 19 }
        is Message.Clipboard -> { out.writeUTF(utfPrefix(message.text)); 20 }
        is Message.ClipboardRequest -> 21
        is Message.FileOffer -> {
            out.writeLong(message.id); out.writeUTF(message.name.take(180)); out.writeLong(message.size)
            out.writeUTF(message.mime.take(80)); out.writeBoolean(message.print); 22
        }
        is Message.FileChunk -> { out.writeLong(message.id); out.writeLong(message.offset); out.write(message.data); 23 }
        is Message.FileAck -> { out.writeLong(message.id); out.writeLong(message.nextOffset); 24 }
        is Message.FileResult -> {
            out.writeLong(message.id); out.writeByte(message.state.ordinal); out.writeUTF(message.message.take(200)); 25
        }
        is Message.AudioConfig -> {
            out.writeInt(message.sampleRate); out.writeByte(message.channels); out.writeBlob(message.csd); 26
        }
        is Message.AudioFrame -> { out.writeLong(message.ptsUs); out.write(message.data); 27 }
        is Message.SetAudio -> { out.writeBoolean(message.enabled); 28 }
        is Message.AudioState -> { out.writeBoolean(message.enabled); out.writeUTF(message.reason.take(80)); 29 }
        is Message.Invert -> 30
        is Message.InvertAccepted -> 31
        is Message.Ring -> 32
        is Message.Pointer -> {
            out.writeByte(message.action.ordinal); out.writeShort(message.x); out.writeShort(message.y)
            out.writeInt(message.color); out.writeByte(message.pressure); 33
        }
        is Message.Quality -> {
            out.writeInt(message.maxBitrateKbps); out.writeShort(message.maxLong); out.writeShort(message.maxShort)
            out.writeByte(message.maxFps); 34
        }
        is Message.Orientation -> { out.writeByte(message.mode.ordinal); 35 }
        is Message.Recording -> { out.writeBoolean(message.on); 36 }
        is Message.DimLevel -> { out.writeFloat(message.level.coerceIn(0f, 1f)); 37 }
        is Message.RemoteKey -> { out.writeByte(message.key.ordinal); 38 }
        is Message.Levels -> { out.writeByte(message.volume); out.writeByte(message.brightness); 39 }
        is Message.SetVolume -> { out.writeByte(message.percent.coerceIn(0, 100)); 40 }
        is Message.SetBrightness -> { out.writeByte(message.percent.coerceIn(0, 100)); 41 }
        is Message.AppListRequest -> 42
        is Message.AppList -> {
            out.writeList(message.apps, MAX_APPS) { writeUTF(it.packageName.take(255)); writeUTF(it.label.take(80)) }
            43
        }
        is Message.OpenApp -> { out.writeUTF(message.packageName.take(255)); 44 }
        is Message.MediaWatch -> { out.writeBoolean(message.on); 45 }
        is Message.MediaState -> {
            out.writeBoolean(message.access)
            out.writeUTF(message.app.take(80)); out.writeUTF(message.title.take(200)); out.writeUTF(message.artist.take(200))
            out.writeBoolean(message.playing)
            out.writeLong(message.positionMs); out.writeLong(message.durationMs)
            out.writeBoolean(message.canSeek)
            out.writeList(message.extras, MAX_EXTRAS) { writeUTF(it.id.take(255)); writeUTF(it.label.take(80)) }
            46
        }
        is Message.MediaCommand -> {
            out.writeByte(message.action.ordinal); out.writeLong(message.positionMs); out.writeUTF(message.extra.take(255)); 47
        }
        is Message.NotificationWatch -> { out.writeBoolean(message.on); 48 }
        is Message.NotificationAccess -> { out.writeByte(message.state.ordinal); 49 }
        is Message.NotificationPosted -> {
            out.writeUTF(message.key.take(1000)); out.writeUTF(message.app.take(80))
            out.writeUTF(message.title.take(200)); out.writeUTF(message.text.take(1000)); 50
        }
        is Message.NotificationRemoved -> { out.writeUTF(message.key.take(1000)); 51 }
        is Message.NotificationOpen -> { out.writeUTF(message.key.take(1000)); 52 }
        is Message.Cursor -> { out.writeShort(message.x); out.writeShort(message.y); out.writeBoolean(message.visible); 53 }
        is Message.Highlight -> { out.writeShort(message.x); out.writeShort(message.y); 54 }
        is Message.StartAudio -> 55
        is Message.Invite -> { out.writeByte(message.mode.ordinal); out.writeUTF(message.fingerprint.take(80)); 56 }
        is Message.InviteReply -> { out.writeByte(message.answer.ordinal); 57 }
        is Message.HandOver -> { out.writeUTF(message.fingerprint.take(80)); 58 }
        is Message.HandOverReply -> { out.writeBoolean(message.ready); 59 }
        is Message.StartCamera -> { out.writeBoolean(message.front); 60 }
        is Message.CameraControl -> { out.writeByte(message.action.ordinal); 61 }
        is Message.StartRemote -> 62
        is Message.Focus -> { out.writeBoolean(message.on); 63 }
        is Message.Look -> {
            require(message.day.size <= MAX_LOOK_BYTES && message.night.size <= MAX_LOOK_BYTES) { "Imagem grande demais" }
            out.writeShort(message.schedule.dayStart)
            out.writeShort(message.schedule.nightStart)
            out.writeInt(message.day.size)
            out.write(message.day)
            out.write(message.night)
            64
        }
        is Message.Feature -> {
            out.writeUTF(message.kind.take(48)); out.writeLong(message.a); out.writeLong(message.b)
            out.writeUTF(utfPrefix(message.text.take(8000)))
            require(message.data.size <= MAX_FEATURE_BYTES) { "Dados grandes demais" }
            out.writeInt(message.data.size); out.write(message.data); 65
        }
        is Message.Unknown -> throw IllegalArgumentException("Não se envia mensagem desconhecida")
    }

    private fun readBody(type: Int, input: DataInputStream, size: Int): Message = when (type) {
        1 -> {
            val version = input.readUnsignedShort()
            val name = cleanName(input.readUTF())
            val listenPort = input.readUnsignedShort()
            val token = input.readBlob().takeIf { it.isNotEmpty() }
            val tablet = input.readTabletFlag()
            Message.Hello(version, input.readDeviceTail(name, tablet), listenPort, token)
        }
        2 -> {
            val name = cleanName(input.readUTF())
            val tablet = input.readTabletFlag()
            Message.Welcome(input.readDeviceTail(name, tablet))
        }
        3 -> Message.Denied(input.readEnum())
        4 -> Message.StartMirror(input.readUnsignedShort(), input.readUnsignedShort(), input.available() > 0 && input.readBoolean())
        5 -> Message.HostState(input.readBoolean(), input.readBoolean())
        6 -> Message.VideoConfig(
            input.readUnsignedShort(),
            input.readUnsignedShort(),
            input.readBlob(),
            input.readBlob(),
        )
        7 -> {
            if (size < 9) throw IOException("Quadro de vídeo incompleto")
            Message.VideoFrame(input.readLong(), input.readBoolean(), ByteArray(size - 9).also { input.readFully(it) })
        }
        8 -> Message.RequestKeyFrame
        9 -> Message.Touch(
            input.readEnum(),
            input.readUnsignedByte(),
            input.readUnsignedShort(),
            input.readUnsignedShort(),
            input.readLong(),
        )
        10 -> Message.Press(input.readEnum())
        11 -> Message.Dim(input.readBoolean())
        12 -> Message.End(input.readEnum())
        13 -> Message.KeepAlive
        14 -> Message.Lock
        15 -> Message.Ping(input.readLong(), input.readLong())
        16 -> Message.Pong(input.readLong(), input.readLong())
        17 -> Message.StatusRequest
        18 -> Message.Status(
            input.readByte().toInt(), input.readBoolean(), input.readUTF(), input.readEnum(),
            input.readLong(), input.readLong(), input.readShort().toInt(), input.readLong(),
            // A 0.3.x não envia a temperatura.
            if (input.available() >= 2) input.readShort().toInt().takeIf { it != NO_TEMPERATURE } else null,
        )
        19 -> Message.TextInput(input.readEnum(), input.readUTF())
        20 -> Message.Clipboard(input.readUTF())
        21 -> Message.ClipboardRequest
        22 -> Message.FileOffer(input.readLong(), safeFileName(input.readUTF()), input.readLong(), input.readUTF(), input.available() > 0 && input.readBoolean())
        23 -> {
            if (size < 16) throw IOException("Pedaço de arquivo incompleto")
            Message.FileChunk(input.readLong(), input.readLong(), ByteArray(size - 16).also { input.readFully(it) })
        }
        24 -> Message.FileAck(input.readLong(), input.readLong())
        25 -> Message.FileResult(input.readLong(), input.readEnum(), input.readUTF())
        26 -> Message.AudioConfig(input.readInt(), input.readUnsignedByte(), input.readBlob())
        27 -> {
            if (size < 8) throw IOException("Quadro de áudio incompleto")
            Message.AudioFrame(input.readLong(), ByteArray(size - 8).also { input.readFully(it) })
        }
        28 -> Message.SetAudio(input.readBoolean())
        29 -> Message.AudioState(input.readBoolean(), input.readUTF())
        30 -> Message.Invert
        31 -> Message.InvertAccepted
        32 -> Message.Ring
        33 -> Message.Pointer(
            input.readEnum(), input.readUnsignedShort(), input.readUnsignedShort(), input.readInt(),
            // A 0.3.x não envia a pressão.
            if (input.available() > 0) input.readUnsignedByte() else FULL_PRESSURE,
        )
        34 -> Message.Quality(
            input.readInt(), input.readUnsignedShort(), input.readUnsignedShort(),
            // A 0.4.x não envia o limite de quadros.
            if (input.available() > 0) input.readUnsignedByte() else 0,
        )
        35 -> Message.Orientation(input.readEnum())
        36 -> Message.Recording(input.readBoolean())
        37 -> Message.DimLevel(input.readFloat().coerceIn(0f, 1f))
        38 -> Message.RemoteKey(input.readEnum())
        39 -> Message.Levels(input.readByte().toInt(), input.readByte().toInt())
        40 -> Message.SetVolume(input.readUnsignedByte().coerceAtMost(100))
        41 -> Message.SetBrightness(input.readUnsignedByte().coerceAtMost(100))
        42 -> Message.AppListRequest
        43 -> Message.AppList(input.readList(MAX_APPS) { AppEntry(readUTF(), cleanText(readUTF())) })
        44 -> Message.OpenApp(input.readUTF())
        45 -> Message.MediaWatch(input.readBoolean())
        46 -> Message.MediaState(
            input.readBoolean(), cleanText(input.readUTF()), cleanText(input.readUTF()), cleanText(input.readUTF()),
            input.readBoolean(), input.readLong(), input.readLong(), input.readBoolean(),
            input.readList(MAX_EXTRAS) { MediaExtra(readUTF(), cleanText(readUTF())) },
        )
        47 -> Message.MediaCommand(input.readEnum(), input.readLong(), input.readUTF())
        48 -> Message.NotificationWatch(input.readBoolean())
        49 -> Message.NotificationAccess(input.readEnum())
        50 -> Message.NotificationPosted(input.readUTF(), cleanText(input.readUTF()), cleanText(input.readUTF()), input.readUTF())
        51 -> Message.NotificationRemoved(input.readUTF())
        52 -> Message.NotificationOpen(input.readUTF())
        53 -> Message.Cursor(input.readUnsignedShort(), input.readUnsignedShort(), input.readBoolean())
        54 -> Message.Highlight(input.readUnsignedShort(), input.readUnsignedShort())
        55 -> Message.StartAudio
        56 -> Message.Invite(input.readEnum(), input.readUTF())
        57 -> Message.InviteReply(input.readEnum())
        58 -> Message.HandOver(input.readUTF())
        59 -> Message.HandOverReply(input.readBoolean())
        60 -> Message.StartCamera(input.readBoolean())
        61 -> Message.CameraControl(input.readEnum())
        62 -> Message.StartRemote
        63 -> Message.Focus(input.readBoolean())
        64 -> {
            val schedule = LookSchedule.of(input.readUnsignedShort(), input.readUnsignedShort()) ?: throw IOException("Horário inválido")
            val daySize = input.readInt()
            val nightSize = size - 8L - daySize
            if (daySize !in 1..MAX_LOOK_BYTES || nightSize !in 1..MAX_LOOK_BYTES) throw IOException("Imagem de tamanho inválido")
            Message.Look(schedule, ByteArray(daySize).also(input::readFully), ByteArray(nightSize.toInt()).also(input::readFully))
        }
        65 -> {
            val kind = cleanText(input.readUTF()).take(48); val a = input.readLong(); val b = input.readLong()
            // cleanText por linha: tira controles sem apagar as quebras que o
            // protocolo usa como separador (wifi-qr, ir-learn, location-result).
            val text = input.readUTF().lineSequence().joinToString("\n") { cleanText(it) }.take(8000)
            val n = input.readInt()
            if (n !in 0..MAX_FEATURE_BYTES || n > input.available()) throw IOException("Dados inválidos")
            Message.Feature(kind, a, b, text, ByteArray(n).also(input::readFully))
        }
        else -> Message.Unknown(type)
    }

    /** Começo do texto que cabe em writeUTF, cujo limite é em bytes: letra acentuada ocupa 2 e emoji, 6. */
    internal fun utfPrefix(text: String): String {
        var bytes = 0
        for (i in text.indices) {
            val code = text[i].code
            bytes += if (code in 1..0x7F) 1 else if (code <= 0x7FF) 2 else 3
            // Não separa as duas metades de um emoji.
            if (bytes > MAX_UTF_BYTES) return text.substring(0, if (text[i].isLowSurrogate()) i - 1 else i)
        }
        return text
    }

    const val MAX_FEATURE_BYTES = 2 * 1024 * 1024
    private const val MAX_UTF_BYTES = 65_535
    private const val NO_TEMPERATURE = -32_768
    private const val MAX_APPS = 1_000
    private const val MAX_EXTRAS = 12

    /** Texto de uma linha vindo do outro aparelho, sem caracteres de controle. */
    private fun cleanText(raw: String) = raw.filterNot { it.isISOControl() }.trim()

    private fun <T> DataOutputStream.writeList(items: List<T>, max: Int, write: DataOutputStream.(T) -> Unit) {
        writeShort(minOf(items.size, max))
        items.take(max).forEach { write(it) }
    }

    private fun <T> DataInputStream.readList(max: Int, readItem: DataInputStream.() -> T): List<T> {
        val count = readUnsignedShort()
        if (count > max) throw IOException("Lista grande demais: $count")
        return List(count) { readItem() }
    }

    private fun DataOutputStream.writeBlob(bytes: ByteArray) {
        writeShort(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readBlob() = ByteArray(readUnsignedShort()).also { readFully(it) }

    /** A versão 0.1.0 não envia este campo. */
    private fun DataInputStream.readTabletFlag() = available() > 0 && readBoolean()

    private fun DataOutputStream.writeDeviceTail(device: DeviceInfo) {
        writeByte(device.kind.ordinal)
        writeUTF(device.appVersion.take(24))
        writeInt(device.capabilities)
    }

    /** Campos que a 0.2.0 não enviava: tipo, versão do app e recursos. Sem eles, vale o padrão antigo. */
    private fun DataInputStream.readDeviceTail(name: String, isTablet: Boolean): DeviceInfo {
        if (available() <= 0) return DeviceInfo(name, isTablet)
        val kind = runCatching { readEnum<DeviceKind>() }.getOrDefault(DeviceKind.UNKNOWN)
        val version = if (available() > 0) runCatching { readUTF() }.getOrDefault("") else ""
        val caps = if (available() >= 4) readInt() else 0
        return DeviceInfo(name, isTablet || kind == DeviceKind.TABLET, kind, version, caps)
    }

    private inline fun <reified T : Enum<T>> DataInputStream.readEnum(): T {
        val index = readUnsignedByte()
        return enumValues<T>().getOrNull(index) ?: throw IOException("Valor inválido: $index")
    }
}
