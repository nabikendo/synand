package io.github.nabikendo.synand

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import synand.core.AccessEntry
import synand.core.TrafficSample

/** Registro local de sessões e amostras de tráfego da última sessão, para o painel. */
class AccessLog(context: Context) {
    private val prefs = context.getSharedPreferences("access_log", Context.MODE_PRIVATE)
    private val entriesState = MutableStateFlow(load())
    val entries: StateFlow<List<AccessEntry>> = entriesState

    private val trafficState = MutableStateFlow(loadTraffic())
    val traffic: StateFlow<List<TrafficSample>> = trafficState

    @Synchronized
    fun clear() {
        entriesState.value = emptyList()
        prefs.edit().remove("entries").apply()
    }

    fun add(entry: AccessEntry) {
        val next = (listOf(entry) + entriesState.value).take(MAX_ENTRIES)
        prefs.edit {
            putString(
                "entries",
                JSONArray(next.map {
                    JSONObject().put("peer", it.peerName).put("start", it.startedAtMs).put("end", it.endedAtMs)
                        .put("hosting", it.hosting).put("guest", it.guest)
                }).toString(),
            )
        }
        entriesState.value = next
    }

    @Synchronized
    fun saveTraffic(samples: List<TrafficSample>) {
        val trimmed = samples.takeLast(60)
        prefs.edit {
            putString(
                "traffic",
                JSONArray(trimmed.map { JSONObject().put("at", it.atMs).put("bps", it.bytesPerSecond) }).toString(),
            )
        }
        trafficState.value = trimmed
    }

    private fun load(): List<AccessEntry> {
        val json = JSONArray(prefs.getString("entries", "[]"))
        return List(json.length()) {
            val item = json.getJSONObject(it)
            AccessEntry(
                item.optString("peer"), item.optLong("start"), item.optLong("end"),
                item.optBoolean("hosting"), item.optBoolean("guest"),
            )
        }
    }

    private fun loadTraffic(): List<TrafficSample> {
        val json = JSONArray(prefs.getString("traffic", "[]"))
        return List(json.length()) {
            val item = json.getJSONObject(it)
            TrafficSample(item.optLong("at"), item.optLong("bps"))
        }
    }

    private companion object {
        const val MAX_ENTRIES = 50
    }
}
