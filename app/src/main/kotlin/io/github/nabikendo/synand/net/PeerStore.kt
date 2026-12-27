package io.github.nabikendo.synand.net

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import synand.core.Peer

/** Aparelhos pareados, com o último endereço conhecido de cada um. */
class PeerStore(context: Context) {
    private val prefs = context.getSharedPreferences("peers", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val all: StateFlow<List<Peer>> = state

    fun find(fingerprint: String): Peer? = state.value.find { it.fingerprint == fingerprint }

    @Synchronized
    fun save(peer: Peer) = store(state.value.filter { it.fingerprint != peer.fingerprint } + peer)

    @Synchronized
    fun remove(fingerprint: String) = store(state.value.filter { it.fingerprint != fingerprint })

    private fun store(peers: List<Peer>) {
        val json = JSONArray(peers.map {
            JSONObject().put("fingerprint", it.fingerprint).put("name", it.name).put("host", it.host).put("port", it.port)
                .put("tablet", it.isTablet)
        })
        prefs.edit { putString("peers", json.toString()) }
        state.value = peers
    }

    private fun load(): List<Peer> {
        val json = JSONArray(prefs.getString("peers", "[]"))
        return List(json.length()) {
            val item = json.getJSONObject(it)
            Peer(
                item.getString("fingerprint"), item.getString("name"), item.getString("host"), item.getInt("port"),
                item.optBoolean("tablet"),
            )
        }
    }
}
