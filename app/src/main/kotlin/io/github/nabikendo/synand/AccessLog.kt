package io.github.nabikendo.synand

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import synand.core.AccessEntry
import synand.core.Route
import synand.core.SessionReport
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
        reportsState.value = emptyList()
        trafficState.value = emptyList()
        prefs.edit { clear() }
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

    private val reportsState = MutableStateFlow(loadReports())

    /** Como foram as últimas sessões abertas daqui, da mais nova para a mais antiga. */
    val reports: StateFlow<List<SessionReport>> = reportsState

    @Synchronized
    fun saveReport(report: SessionReport) {
        val next = (listOf(report) + reportsState.value).take(MAX_REPORTS)
        prefs.edit {
            putString(
                "reports",
                JSONArray(next.map {
                    JSONObject().put("peer", it.peerName).put("start", it.startedAtMs).put("end", it.endedAtMs)
                        .put("route", it.route.name).put("latency", JSONArray(it.latency))
                        .put("average", it.averageLatencyMs).put("worst", it.worstLatencyMs).put("bytes", it.bytes)
                        .putOpt("battery", it.batteryUsed).putOpt("peerBattery", it.peerBatteryUsed)
                }).toString(),
            )
        }
        reportsState.value = next
    }

    private fun loadReports(): List<SessionReport> {
        val json = JSONArray(prefs.getString("reports", "[]"))
        return List(json.length()) {
            val item = json.getJSONObject(it)
            val latency = item.optJSONArray("latency") ?: JSONArray()
            SessionReport(
                item.optString("peer"), item.optLong("start"), item.optLong("end"),
                Route.entries.find { route -> route.name == item.optString("route") } ?: Route.WIFI,
                List(latency.length()) { index -> latency.optInt(index) },
                item.optInt("average"), item.optInt("worst"), item.optLong("bytes"),
                if (item.has("battery")) item.optInt("battery") else null,
                if (item.has("peerBattery")) item.optInt("peerBattery") else null,
            )
        }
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
        const val MAX_REPORTS = 30
    }
}
