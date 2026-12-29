package io.github.nabikendo.synand.net

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import synand.core.DeviceKind
import synand.core.Message
import synand.core.Peer
import synand.core.PeerPermission
import synand.core.Route
import synand.core.routeOf
import java.io.File

/** Aparelhos pareados, com apelido, favorito, último estado conhecido e imagens do cartão. */
class PeerStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("peers", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val all: StateFlow<List<Peer>> = state

    /** Latência conhecida por aparelho, em milissegundos. Só em memória. */
    private val latencyState = MutableStateFlow<Map<String, Long>>(emptyMap())
    val latency: StateFlow<Map<String, Long>> = latencyState

    /** Espaço, memória e temperatura informados por último. Só em memória: envelhecem rápido. */
    private val healthState = MutableStateFlow<Map<String, Message.Status>>(emptyMap())
    val health: StateFlow<Map<String, Message.Status>> = healthState

    fun find(fingerprint: String): Peer? = state.value.find { it.fingerprint == fingerprint }

    /** O favorito ou, sem favorito, o último que a pessoa abriu. */
    fun favoriteOrLast(): Peer? =
        state.value.lastOrNull { it.favorite }
            ?: prefs.getString("last_used", null)?.let(::find)
            ?: state.value.lastOrNull()

    fun markUsed(fingerprint: String) = prefs.edit { putString("last_used", fingerprint) }

    /**
     * Atualiza o que se sabe de um aparelho pareado. Se ele foi despareado enquanto a resposta vinha,
     * não faz nada: guardar de novo devolveria a confiança que a pessoa tirou.
     */
    @Synchronized
    fun refresh(peer: Peer) {
        if (find(peer.fingerprint) != null) save(peer)
    }

    @Synchronized
    fun save(peer: Peer) {
        if (peer.guest) return
        val previous = find(peer.fingerprint)
        val temporary = previous != null && routeOf(peer.host) != Route.WIFI
        // Apelido, favorito e permissões são escolhas locais: a apresentação do outro lado não mexe neles.
        val merged = peer.copy(
            // Cabo, Bluetooth e Wi-Fi Direct têm endereços passageiros: guardar um deles perderia o do Wi-Fi.
            host = if (temporary) previous.host else peer.host,
            port = if (previous != null && routeOf(peer.host).let { it == Route.CABLE || it == Route.BLUETOOTH }) previous.port else peer.port,
            nickname = previous?.nickname.orEmpty(),
            favorite = previous?.favorite ?: false,
            permissions = previous?.permissions ?: PeerPermission.DEFAULT,
            battery = if (peer.battery >= 0) peer.battery else previous?.battery ?: -1,
            charging = if (peer.battery >= 0) peer.charging else previous?.charging ?: false,
            lastSeenMs = if (peer.lastSeenMs > 0) peer.lastSeenMs else previous?.lastSeenMs ?: 0,
        )
        store(
            if (previous == null) {
                state.value + merged
            } else {
                state.value.map { if (it.fingerprint == peer.fingerprint) merged else it }
            },
        )
    }

    @Synchronized
    fun update(fingerprint: String, change: (Peer) -> Peer) {
        store(state.value.map { if (it.fingerprint == fingerprint) change(it) else it })
    }

    /** Espera chegar ao disco: se o app fechasse antes, o aparelho removido voltaria a ser confiável. */
    @Synchronized
    fun remove(fingerprint: String) {
        store(state.value.filter { it.fingerprint != fingerprint }, now = true)
        photoFile(fingerprint).delete()
        lastImageFile(fingerprint).delete()
    }

    fun setHealth(fingerprint: String, status: Message.Status) = healthState.update { it + (fingerprint to status) }

    fun setLatency(fingerprint: String, ms: Long) {
        latencyState.value = latencyState.value + (fingerprint to ms)
    }

    /** Foto escolhida pela pessoa para o cartão do aparelho. */
    fun photoFile(fingerprint: String) = File(context.filesDir, "peer-photo-${fingerprint.hashCode()}.jpg")

    /** Última imagem vista na sessão com o aparelho. */
    fun lastImageFile(fingerprint: String) = File(context.filesDir, "peer-last-${fingerprint.hashCode()}.jpg")

    private fun store(peers: List<Peer>, now: Boolean = false) {
        val json = JSONArray(peers.map {
            JSONObject()
                .put("fingerprint", it.fingerprint).put("name", it.name).put("host", it.host).put("port", it.port)
                .put("tablet", it.isTablet).put("kind", it.kind.name).put("version", it.appVersion)
                .put("caps", it.capabilities).put("battery", it.battery).put("charging", it.charging)
                .put("nickname", it.nickname).put("favorite", it.favorite).put("lastSeen", it.lastSeenMs)
                .put("permissions", JSONArray(it.permissions.map(PeerPermission::name)))
        })
        prefs.edit(commit = now) { putString("peers", json.toString()) }
        state.value = peers
    }

    private fun load(): List<Peer> {
        val json = JSONArray(prefs.getString("peers", "[]"))
        return List(json.length()) {
            val item = json.getJSONObject(it)
            val tablet = item.optBoolean("tablet")
            Peer(
                fingerprint = item.getString("fingerprint"),
                name = item.getString("name"),
                host = item.getString("host"),
                port = item.getInt("port"),
                isTablet = tablet,
                kind = runCatching { DeviceKind.valueOf(item.optString("kind")) }
                    .getOrDefault(if (tablet) DeviceKind.TABLET else DeviceKind.PHONE),
                appVersion = item.optString("version"),
                capabilities = item.optInt("caps"),
                battery = item.optInt("battery", -1),
                charging = item.optBoolean("charging"),
                nickname = item.optString("nickname"),
                favorite = item.optBoolean("favorite"),
                lastSeenMs = item.optLong("lastSeen"),
                // Quem foi pareado antes da 0.10.1 começa com o mesmo que um aparelho novo.
                permissions = item.optJSONArray("permissions")?.let { names ->
                    PeerPermission.entries.filter { permission -> (0 until names.length()).any { index -> names.getString(index) == permission.name } }.toSet()
                } ?: PeerPermission.DEFAULT,
            )
        }
    }
}
