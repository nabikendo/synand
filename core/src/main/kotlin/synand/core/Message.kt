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
    data class StartMirror(val maxLong: Int, val maxShort: Int) : Message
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

    /** Tipo que esta versão não conhece; é ignorado para permitir versões diferentes nos dois aparelhos. */
    data class Unknown(val type: Int) : Message
}

/** Como um aparelho se apresenta ao outro. */
data class DeviceInfo(val name: String, val isTablet: Boolean)

enum class DenyReason { NOT_PAIRED, INCOMPATIBLE_VERSION }
enum class EndReason { FINISHED, CONSENT_DENIED, BUSY, SCREEN_CAPTURE_STOPPED, FAILED }
enum class TouchAction { DOWN, MOVE, UP }
enum class RemoteButton { BACK, HOME, RECENTS, NOTIFICATIONS }

/** Formato no fio: tipo (1 byte), tamanho (4 bytes) e conteúdo. */
object Wire {
    const val MAX_HANDSHAKE_BYTES = 4 * 1024
    const val MAX_MESSAGE_BYTES = 8 * 1024 * 1024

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
            1
        }
        is Message.Welcome -> { out.writeUTF(message.device.name); out.writeBoolean(message.device.isTablet); 2 }
        is Message.Denied -> { out.writeByte(message.reason.ordinal); 3 }
        is Message.StartMirror -> { out.writeShort(message.maxLong); out.writeShort(message.maxShort); 4 }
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
        is Message.Unknown -> throw IllegalArgumentException("Não se envia mensagem desconhecida")
    }

    private fun readBody(type: Int, input: DataInputStream, size: Int): Message = when (type) {
        1 -> {
            val version = input.readUnsignedShort()
            val name = cleanName(input.readUTF())
            val listenPort = input.readUnsignedShort()
            val token = input.readBlob().takeIf { it.isNotEmpty() }
            Message.Hello(version, DeviceInfo(name, input.readTabletFlag()), listenPort, token)
        }
        2 -> Message.Welcome(DeviceInfo(cleanName(input.readUTF()), input.readTabletFlag()))
        3 -> Message.Denied(input.readEnum())
        4 -> Message.StartMirror(input.readUnsignedShort(), input.readUnsignedShort())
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
        else -> Message.Unknown(type)
    }

    private fun DataOutputStream.writeBlob(bytes: ByteArray) {
        writeShort(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readBlob() = ByteArray(readUnsignedShort()).also { readFully(it) }

    /** A versão 0.1.0 não envia este campo. */
    private fun DataInputStream.readTabletFlag() = available() > 0 && readBoolean()

    private inline fun <reified T : Enum<T>> DataInputStream.readEnum(): T {
        val index = readUnsignedByte()
        return enumValues<T>().getOrNull(index) ?: throw IOException("Valor inválido: $index")
    }
}
