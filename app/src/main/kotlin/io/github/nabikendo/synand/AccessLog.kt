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
import synand.core.UsageLog
import java.time.LocalDate
import java.time.ZoneId

/** Registro local de sessões e amostras de tráfego da última sessão, para o painel. */
class AccessLog(context: Context) {
    private val prefs = context.getSharedPreferences("access_log", Context.MODE_PRIVATE)
    private val entriesState = MutableStateFlow(load())
    val entries: StateFlow<List<AccessEntry>> = entriesState

    private val trafficState = MutableStateFlow(loadTraffic())
    val traffic: StateFlow<List<TrafficSample>> = trafficState

    private val usageState = MutableStateFlow(loadUsage())

    /** Tempo em sessão, vendo ou sendo visto. Fica mesmo depois que as sessões antigas saem do registro. */
    val usage: StateFlow<UsageLog> = usageState

    @Synchronized
    fun clear() {
        usageState.value = UsageLog()
        entriesState.value = emptyList()
        reportsState.value = emptyList()
        trafficState.value = emptyList()
        prefs.edit { clear() }
    }

    @Synchronized
    fun add(entry: AccessEntry) {
        val usage = usageState.value.plus(entry.span, entriesState.value.map { it.span }, ZoneId.systemDefault())
        val next = (listOf(entry) + entriesState.value).take(MAX_ENTRIES)
        prefs.edit {
            putString(
                "entries",
                JSONArray(next.map {
                    JSONObject().put("peer", it.peerName).put("start", it.startedAtMs).put("end", it.endedAtMs)
                        .put("hosting", it.hosting).put("guest", it.guest)
                }).toString(),
            )
            putLong("usage_total", usage.totalMs)
            putString("usage_days", JSONObject(usage.days.mapKeys { it.key.toString() }).toString())
        }
        entriesState.value = next
        usageState.value = usage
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

    private val AccessEntry.span get() = startedAtMs..endedAtMs

    private fun loadUsage(): UsageLog {
        // Antes da 0.6.0 não havia soma: começa pelas sessões que ainda estão no registro.
        val days = prefs.getString("usage_days", null)
            ?: return UsageLog.of(entriesState.value.reversed().map { it.span }, ZoneId.systemDefault())
        val json = JSONObject(days)
        return UsageLog(
            prefs.getLong("usage_total", 0),
            json.keys().asSequence().associate { LocalDate.parse(it) to json.getLong(it) },
        )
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
