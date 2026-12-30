package synand.desktop

import synand.core.DeviceKind
import synand.core.Identity
import synand.core.Peer
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

/** Versão do Synand Desktop; a mesma numeração do Android, para os lados se reconhecerem. */
val DESKTOP_VERSION: String = System.getProperty("synand.version")?.takeIf { it.isNotBlank() } ?: "0.10.1"

/** Pasta de dados do Synand neste computador. */
fun appDir(): File {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    val base = when {
        os.contains("win") -> File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "Synand")
        else -> File(
            System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
                ?: File(System.getProperty("user.home"), ".config").path,
            "synand",
        )
    }
    base.mkdirs()
    return base
}

/** Nome deste computador, como ele aparece nos outros aparelhos. */
fun computerName(): String {
    val fromEnv = System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME")
    val name = fromEnv?.takeIf { it.isNotBlank() }
        ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()
    return synand.core.cleanName(name.orEmpty().ifBlank { "Computador" })
}

/**
 * Identidade e pareados salvos neste computador. A chave privada fica em arquivo
 * com permissão restrita ao dono (0600 no Linux; no Windows, o melhor que o
 * sistema de arquivos deixa fazer sem ACL própria — DPAPI fica para depois).
 */
class Store(private val dir: File = appDir()) {
    private val identityFile = File(dir, "identity")
    private val peersFile = File(dir, "peers.tsv")
    private val settingsFile = File(dir, "settings.properties")

    val identity: Identity = loadIdentity()

    private fun loadIdentity(): Identity {
        if (identityFile.exists()) {
            runCatching { return Identity.decode(identityFile.readBytes()) }
        }
        return Identity.generate().also { saveIdentity(it) }
    }

    private fun saveIdentity(identity: Identity) {
        // Grava em outro arquivo e renomeia, para nunca restar identidade pela metade.
        val temporary = File(dir, "identity.tmp")
        temporary.writeBytes(identity.encode())
        restrict(temporary)
        check(temporary.renameTo(identityFile)) { "Não foi possível salvar a identidade" }
        restrict(identityFile)
    }

    private fun restrict(file: File) {
        runCatching {
            Files.setPosixFilePermissions(
                file.toPath(),
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }.onFailure {
            // Windows: tira a leitura dos outros pelo caminho simples.
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
        }
    }

    fun loadPeers(): List<Peer> {
        if (!peersFile.exists()) return emptyList()
        return peersFile.readLines().mapNotNull(::decodePeer)
    }

    fun savePeers(peers: List<Peer>) {
        val temporary = File(dir, "peers.tsv.tmp")
        temporary.writeText(peers.joinToString("\n", postfix = if (peers.isEmpty()) "" else "\n") { encodePeer(it) })
        check(temporary.renameTo(peersFile)) { "Não foi possível salvar os aparelhos" }
    }

    private fun encodePeer(peer: Peer): String = listOf(
        peer.fingerprint, peer.name, peer.host, peer.port.toString(), peer.kind.name,
        peer.appVersion, peer.capabilities.toString(), peer.nickname,
        if (peer.favorite) "1" else "0", peer.lastSeenMs.toString(),
        peer.battery.toString(), if (peer.charging) "1" else "0",
    ).joinToString("\t") { escape(it) }

    private fun decodePeer(line: String): Peer? {
        val fields = line.split('\t').map(::unescape)
        if (fields.size < 4 || fields[0].isBlank()) return null
        val kind = runCatching { DeviceKind.valueOf(fields.getOrElse(4) { "" }) }.getOrDefault(DeviceKind.PHONE)
        return Peer(
            fingerprint = fields[0],
            name = fields[1],
            host = fields[2],
            port = fields[3].toIntOrNull() ?: return null,
            isTablet = kind == DeviceKind.TABLET,
            kind = kind,
            appVersion = fields.getOrElse(5) { "" },
            capabilities = fields.getOrElse(6) { "0" }.toIntOrNull() ?: 0,
            battery = fields.getOrElse(10) { "-1" }.toIntOrNull() ?: -1,
            charging = fields.getOrElse(11) { "0" } == "1",
            nickname = fields.getOrElse(7) { "" },
            favorite = fields.getOrElse(8) { "0" } == "1",
            lastSeenMs = fields.getOrElse(9) { "0" }.toLongOrNull() ?: 0,
        )
    }

    private fun escape(text: String): String =
        text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    private fun unescape(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            if (text[i] == '\\' && i + 1 < text.length) {
                out.append(
                    when (text[i + 1]) {
                        't' -> '\t'
                        'n' -> '\n'
                        'r' -> '\r'
                        else -> text[i + 1]
                    },
                )
                i += 2
            } else {
                out.append(text[i])
                i++
            }
        }
        return out.toString()
    }

    fun setting(key: String, default: String): String =
        settings()[key] ?: default

    fun setSetting(key: String, value: String) {
        val all = settings().toMutableMap()
        all[key] = value
        val temporary = File(dir, "settings.properties.tmp")
        temporary.writeText(all.entries.joinToString("\n", postfix = "\n") { "${it.key}=${it.value.replace("\n", " ")}" })
        check(temporary.renameTo(settingsFile)) { "Não foi possível salvar os ajustes" }
    }

    private fun settings(): Map<String, String> {
        if (!settingsFile.exists()) return emptyMap()
        return settingsFile.readLines().mapNotNull { line ->
            val at = line.indexOf('=')
            if (at <= 0) null else line.substring(0, at) to line.substring(at + 1)
        }.toMap()
    }

    /** Pasta onde os arquivos recebidos são guardados, com confirmação antes. */
    fun downloadsDir(): File {
        val downloads = File(System.getProperty("user.home"), "Downloads")
        val target = if (downloads.isDirectory) File(downloads, "Synand") else File(dir, "arquivos")
        target.mkdirs()
        return target
    }
}
