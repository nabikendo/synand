package synand.core

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/** Conteúdo do QR Code. Quem lê fica sabendo onde conectar, em quem confiar e qual senha de uso único apresentar. */
class PairingCode(
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val fingerprint: String,
    val token: ByteArray,
    /** Código de convidado: só ver, expira, não pareia. */
    val guest: Boolean = false,
    /** Rede que este aparelho criou para conectar sem roteador, se estiver ligada. */
    val direct: DirectNetwork? = null,
) {
    fun toUri(): String {
        val encodedName = URLEncoder.encode(name, "UTF-8")
        val guestPart = if (guest) "&g=1" else ""
        val directPart = direct?.let {
            "&dn=${URLEncoder.encode(it.name, "UTF-8")}&dp=${URLEncoder.encode(it.passphrase, "UTF-8")}"
        }.orEmpty()
        return "$PREFIX?v=1&n=$encodedName&h=${hosts.joinToString(",")}&p=$port&f=$fingerprint&t=${base64Url(token)}$guestPart$directPart"
    }

    companion object {
        private const val PREFIX = "synand://pair"

        /** Devolve null para qualquer QR Code que não seja um pareamento válido do Synand. */
        fun parse(text: String): PairingCode? {
            if (!text.startsWith("$PREFIX?")) return null
            val fields = text.substringAfter('?').split('&')
                .associate { it.substringBefore('=') to it.substringAfter('=', "") }
            if (fields["v"] != "1") return null
            val hosts = fields["h"].orEmpty().split(',').filter { it.isNotBlank() }
            val port = fields["p"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val fingerprint = fields["f"]?.takeIf { fromBase64Url(it)?.size == 32 } ?: return null
            val token = fields["t"]?.let(::fromBase64Url)?.takeIf { it.size == TOKEN_BYTES } ?: return null
            if (hosts.isEmpty()) return null
            val direct: DirectNetwork?
            val name = try {
                direct = DirectNetwork.of(
                    URLDecoder.decode(fields["dn"].orEmpty(), "UTF-8"), URLDecoder.decode(fields["dp"].orEmpty(), "UTF-8"),
                )
                URLDecoder.decode(fields["n"].orEmpty(), "UTF-8")
            } catch (_: IllegalArgumentException) {
                return null
            }
            return PairingCode(cleanName(name), hosts, port, fingerprint, token, guest = fields["g"] == "1", direct)
        }
    }
}

/** Nome e senha de uma rede Wi-Fi Direct. */
data class DirectNetwork(val name: String, val passphrase: String) {
    companion object {
        /** O Android só aceita nomes neste formato e senhas de 8 a 63 letras. Devolve null para o resto. */
        fun of(name: String, passphrase: String): DirectNetwork? = DirectNetwork(name, passphrase).takeIf {
            name.length <= 32 && Regex("DIRECT-[A-Za-z0-9]{2}[ -~]*").matches(name) && Regex("[ -~]{8,63}").matches(passphrase)
        }

        fun create(): DirectNetwork {
            val letters = ('a'..'z') + ('A'..'Z') + ('0'..'9')
            val random = SecureRandom()
            fun text(length: Int) = String(CharArray(length) { letters[random.nextInt(letters.size)] })
            return DirectNetwork("DIRECT-${text(2)}-Synand", text(16))
        }
    }
}

internal const val TOKEN_BYTES = 16

/** Guarda a senha do QR Code que está na tela. Vale uma vez só e expira. */
class PairingTokens(private val nowMs: () -> Long, private val lifetimeMs: Long = 5 * 60_000L) {
    private var active: ByteArray? = null
    private var expiresAt = 0L

    @Synchronized
    fun issue(): ByteArray {
        val token = ByteArray(TOKEN_BYTES).also { SecureRandom().nextBytes(it) }
        active = token
        expiresAt = nowMs() + lifetimeMs
        return token.copyOf()
    }

    @Synchronized
    fun revoke() {
        active = null
    }

    @Synchronized
    fun redeem(candidate: ByteArray): Boolean {
        val token = active ?: return false
        if (nowMs() >= expiresAt) {
            active = null
            return false
        }
        if (!MessageDigest.isEqual(token, candidate)) return false
        active = null
        return true
    }
}

/** O nome vem do outro aparelho; limita o tamanho e tira caracteres de controle antes de mostrar na tela. */
fun cleanName(raw: String): String =
    raw.filterNot { it.isISOControl() }.trim().take(48).ifEmpty { "Aparelho" }
