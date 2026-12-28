package io.github.nabikendo.synand.next

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.viewer.ViewerActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import synand.core.Caps
import synand.core.Message
import java.util.Calendar

/**
 * Gatilho real das tarefas agendadas (42) e das regras de automação (9) salvas no hub.
 *
 * As tarefas ficam nas prefs no formato do hub (linhas `id|título|aparelho|hora|minuto|dias|ação|ligada`).
 * [arm] arma um alarme para a próxima ocorrência; o receiver executa as vencidas mandando o
 * [Message.Feature] certo para o aparelho pareado e rearma. Sem aparelho novo do outro lado
 * (Caps.NEXT), a tarefa vira notificação honesta em vez de fingir que rodou.
 */
object NextScheduler {
    private const val REQUEST = 9201
    private const val CHANNEL = "next-tasks"

    data class Task(
        val id: String, val title: String, val deviceName: String,
        val hour: Int, val minute: Int, val days: Set<Int>, val action: String, val enabled: Boolean,
    )

    fun loadTasks(context: Context): List<Task> =
        NextPrefs.getString(context, "tasks", "").lines().mapNotNull { line ->
            val p = line.split('|')
            if (p.size < 8) null else runCatching {
                Task(p[0], p[1], p[2], p[3].toInt(), p[4].toInt(),
                    p[5].split(',').mapNotNull { it.toIntOrNull() }.toSet(), p[6], p[7] == "1")
            }.getOrNull()
        }

    /** Próxima ocorrência (ms) de [task] depois de [fromMs]; null se desligada. */
    fun nextAt(task: Task, fromMs: Long = System.currentTimeMillis()): Long? {
        if (!task.enabled) return null
        val cal = Calendar.getInstance().apply { timeInMillis = fromMs }
        repeat(8) {
            val candidate = (cal.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, task.hour.coerceIn(0, 23))
                set(Calendar.MINUTE, task.minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            // Calendar: domingo=1..sábado=7; hub: segunda=1..domingo=7.
            val hubDay = ((candidate.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1
            if (candidate.timeInMillis > fromMs && (task.days.isEmpty() || hubDay in task.days)) {
                return candidate.timeInMillis
            }
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }

    /** Arma o alarme da próxima tarefa; chamar ao salvar/excluir/ligar e ao abrir o app. */
    fun arm(context: Context) {
        val next = loadTasks(context).mapNotNull { nextAt(it) }.minOrNull() ?: return
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            context, REQUEST,
            Intent(context, NextTaskReceiver::class.java).setAction("io.github.nabikendo.synand.NEXT_TASKS"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending) }
    }

    /** Feature correspondente à ação do hub; null quando a ação é local (conectar/backup). */
    fun featureFor(action: String, title: String): Message.Feature? = when (action) {
        "MUTE" -> Message.Feature("task", 5, 0) // TASK_VOLUME 0%
        "UNMUTE" -> Message.Feature("task", 5, 50)
        "LOCK" -> Message.Feature("task", 17) // TASK_LOCK
        "WAKE" -> Message.Feature("task", 4, 300) // vibra curto: acorda a tela na maioria
        "ALARM" -> Message.Feature("alarm", 1, System.currentTimeMillis() + 5_000, title)
        "DISCONNECT" -> Message.Feature("timer-end", 2, 0) // encerra/bloqueia agora
        else -> null
    }

    suspend fun runDue(context: Context) {
        val now = System.currentTimeMillis()
        val graph = context.graph
        for (task in loadTasks(context).filter { it.enabled }) {
            val at = nextAt(task, now - 10 * 60_000) ?: continue
            if (at > now) continue // ainda não venceu (janela de 10 min cobre atraso do alarme)
            val peer = graph.peers.all.value.firstOrNull { it.displayName == task.deviceName }
            when {
                task.action == "CONNECT" && peer != null -> {
                    runCatching {
                        context.startActivity(
                            ViewerActivity.intent(context, peer.fingerprint, false, io.github.nabikendo.synand.viewer.ViewerMode.CONTROL)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.onFailure { notify(context, task, "Toque para conectar em ${task.deviceName}.") }
                }
                task.action == "START_BACKUP" -> {
                    NextPrefs.putBoolean(context, "photo_backup", true)
                    notify(context, task, "Backup de fotos ligado na gaveta da casa.")
                }
                peer == null -> notify(context, task, "Aparelho ${task.deviceName} não pareado; tarefa não rodou.")
                !peer.has(Caps.NEXT) -> notify(context, task, "${task.deviceName} está em versão antiga; tarefa não rodou.")
                else -> {
                    val feature = featureFor(task.action, task.title)
                    val ok = feature != null && graph.sendFeature(peer, feature)
                    if (!ok) notify(context, task, "Não consegui falar com ${task.deviceName}.")
                }
            }
            if (task.days.isEmpty()) disable(context, task.id) // uma vez só
        }
        arm(context)
    }

    private fun disable(context: Context, id: String) {
        val raw = NextPrefs.getString(context, "tasks", "")
        val updated = raw.lines().joinToString("\n") { line ->
            if (line.substringBefore('|') == id && line.endsWith("|1")) line.dropLast(1) + "0" else line
        }
        NextPrefs.putString(context, "tasks", updated)
    }

    private fun notify(context: Context, task: Task, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Tarefas do Synand", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, REQUEST,
            Intent(context, io.github.nabikendo.synand.ui.MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            9202 + (task.id.hashCode() and 0x3FF),
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_clock)
                .setContentTitle(task.title.ifBlank { "Tarefa agendada" })
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    // ------------------------------------------------------------------ 9: regras

    private var watching = false
    private var lastSsid: String? = null

    /**
     * Observa Wi-Fi/carregador e dispara as regras salvas (formato do hub:
     * `id|nome|gatilho|valor|ação|aparelho|ligada`). Chamar uma vez ao abrir o app.
     * Regra de horário é coberta pelas tarefas agendadas; bateria é checada a cada troca de rede.
     */
    fun watchRules(context: Context) {
        if (watching) return
        watching = true
        val app = context.applicationContext
        val connectivity = app.getSystemService(ConnectivityManager::class.java) ?: return
        fun evaluate() {
            val ssid = currentSsid(app)
            val previous = lastSsid
            if (ssid == previous) return
            lastSsid = ssid
            val charging = app.getSystemService(BatteryManager::class.java)
                ?.isCharging == true
            val battery = app.getSystemService(BatteryManager::class.java)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
            for (rule in loadRules(app).filter { it.enabled }) {
                val fire = when (rule.trigger) {
                    "WIFI_CONNECTED" -> ssid != null && ssid.equals(rule.value, ignoreCase = true)
                    "WIFI_LEFT" -> previous != null && previous.equals(rule.value, ignoreCase = true) &&
                        !ssid.equals(rule.value, ignoreCase = true)
                    "CHARGING" -> charging
                    "BATTERY_LOW" -> battery <= (rule.value.toIntOrNull() ?: 20)
                    else -> false // TIME: use tarefa agendada
                }
                if (fire) runAction(app, rule.action, rule.deviceName, rule.name)
            }
        }
        runCatching {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = evaluate()
                override fun onLost(network: Network) = evaluate()
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = evaluate()
            })
        }
        evaluate()
    }

    data class Rule(
        val id: String, val name: String, val trigger: String, val value: String,
        val action: String, val deviceName: String, val enabled: Boolean,
    )

    fun loadRules(context: Context): List<Rule> =
        NextPrefs.getString(context, "rules", "").lines().mapNotNull { line ->
            val p = line.split('|')
            if (p.size < 7) null else Rule(p[0], p[1], p[2], p[3], p[4], p[5], p[6] == "1")
        }

    private fun runAction(context: Context, action: String, deviceName: String, title: String) {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val graph = context.graph
            val peer = graph.peers.all.value.firstOrNull { it.displayName == deviceName }
            when {
                action == "CONNECT" && peer != null -> runCatching {
                    context.startActivity(
                        ViewerActivity.intent(context, peer.fingerprint, false, io.github.nabikendo.synand.viewer.ViewerMode.CONTROL)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                action == "START_BACKUP" -> NextPrefs.putBoolean(context, "photo_backup", true)
                peer != null && peer.has(Caps.NEXT) ->
                    featureFor(action, title)?.let { graph.sendFeature(peer, it) }
            }
        }
    }

    private fun currentSsid(context: Context): String? = runCatching {
        val wifi = context.getSystemService(WifiManager::class.java)
        @Suppress("DEPRECATION")
        wifi?.connectionInfo?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }.getOrNull()

    /** Silencia/tira do silencioso neste aparelho (ação local das regras). */
    fun setLocalMute(context: Context, mute: Boolean) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        runCatching {
            audio.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0,
            )
        }
    }
}

/** Receiver do alarme das tarefas agendadas (42). Não exportado. */
class NextTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { NextScheduler.runDue(context.applicationContext) }
            pending.finish()
        }
    }
}
