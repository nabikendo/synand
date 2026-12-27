package io.github.nabikendo.synand.net

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import synand.core.DeviceKind
import synand.core.Peer
import java.io.File

/** Aparelhos pareados, com apelido, favorito, último estado conhecido e imagens do cartão. */
class PeerStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("peers", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val all: StateFlow<List<Peer>> = state

    /** Latência conhecida por aparelho, em milissegundos. Só em memória. */
    private val latencyState = MutableStateFlow<Map<String, Long>>(emptyMap())
    val latency: StateFlow<Map<String, Long>> = latencyState

    fun find(fingerprint: String): Peer? = state.value.find { it.fingerprint == fingerprint }

    fun favoriteOrLast(): Peer? =
        state.value.lastOrNull { it.favorite } ?: state.value.lastOrNull()

    @Synchronized
    fun save(peer: Peer) {
        if (peer.guest) return
        val previous = find(peer.fingerprint)
        // Apelido e favorito são escolhas locais: a apresentação do outro lado não os apaga.
        val merged = peer.copy(
            nickname = previous?.nickname.orEmpty(),
            favorite = previous?.favorite ?: false,
            battery = if (peer.battery >= 0) peer.battery else previous?.battery ?: -1,
            charging = if (peer.battery >= 0) peer.charging else previous?.charging ?: false,
            lastSeenMs = if (peer.lastSeenMs > 0) peer.lastSeenMs else previous?.lastSeenMs ?: 0,
        )
        store(state.value.filter { it.fingerprint != peer.fingerprint } + merged)
    }

    @Synchronized
    fun update(fingerprint: String, change: (Peer) -> Peer) {
        store(state.value.map { if (it.fingerprint == fingerprint) change(it) else it })
    }

    @Synchronized
    fun remove(fingerprint: String) {
        store(state.value.filter { it.fingerprint != fingerprint })
        photoFile(fingerprint).delete()
        lastImageFile(fingerprint).delete()
    }

    fun setLatency(fingerprint: String, ms: Long) {
        latencyState.value = latencyState.value + (fingerprint to ms)
    }

    /** Foto escolhida pela pessoa para o cartão do aparelho. */
    fun photoFile(fingerprint: String) = File(context.filesDir, "peer-photo-${fingerprint.hashCode()}.jpg")

    /** Última imagem vista na sessão com o aparelho. */
    fun lastImageFile(fingerprint: String) = File(context.filesDir, "peer-last-${fingerprint.hashCode()}.jpg")

    private fun store(peers: List<Peer>) {
        val json = JSONArray(peers.map {
            JSONObject()
                .put("fingerprint", it.fingerprint).put("name", it.name).put("host", it.host).put("port", it.port)
                .put("tablet", it.isTablet).put("kind", it.kind.name).put("version", it.appVersion)
                .put("caps", it.capabilities).put("battery", it.battery).put("charging", it.charging)
                .put("nickname", it.nickname).put("favorite", it.favorite).put("lastSeen", it.lastSeenMs)
        })
        prefs.edit { putString("peers", json.toString()) }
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
            )
        }
    }
}
