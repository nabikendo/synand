package io.github.nabikendo.synand.next

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.ui.MainActivity
import io.github.nabikendo.synand.viewer.ViewerActivity
import io.github.nabikendo.synand.viewer.ViewerMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import synand.core.Caps
import synand.core.Message
import synand.core.Peer
import java.util.Calendar

/**
 * Tarefas agendadas (42) e regras de automação (9). As de horário usam um alarme do Android e rodam
 * com o app fechado; as de Wi-Fi, bateria e carregador dependem do Synand vivo, porque o Android não
 * avisa um app parado. Quando algo não pode rodar, sai um aviso dizendo por quê.
 */
object NextScheduler {
    private const val REQUEST = 9201
    private const val CHANNEL = "next-tasks"
    private const val LAST_RUN = "tasks_last_run"

    /** Atraso do alarme que ainda vale; tarefa mais velha que isso perdeu a hora. */
    private const val WINDOW_MS = 10 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Próxima ocorrência depois de [fromMs]. Dias: segunda é 1 e domingo é 7; vazio é qualquer dia. */
    fun nextAt(hour: Int, minute: Int, days: Set<Int>, fromMs: Long): Long? {
        val day = Calendar.getInstance().apply {
            timeInMillis = fromMs
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        repeat(9) {
            val weekday = (day.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1
            if (day.timeInMillis > fromMs && (days.isEmpty() || weekday in days)) return day.timeInMillis
            day.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }

    private class Job(val title: String, val action: NextAction, val deviceName: String, val onceId: String?, val nextAt: (Long) -> Long?)

    private fun jobs(context: Context): List<Job> =
        loadTasks(context).filter { it.enabled }.map { task ->
            Job(task.title, task.action, task.deviceName, task.id.takeIf { task.days.isEmpty() }) { nextAt(task.hour, task.minute, task.days, it) }
        } + loadRules(context).filter { it.enabled && it.trigger == NextTrigger.TIME }.mapNotNull { rule ->
            val (hour, minute) = parseTime(rule.triggerValue) ?: return@mapNotNull null
            Job(rule.name, rule.action, rule.deviceName, null) { nextAt(hour, minute, emptySet(), it) }
        }

    fun parseTime(value: String): Pair<Int, Int>? {
        val hour = value.substringBefore(':').trim().toIntOrNull() ?: return null
        val minute = value.substringAfter(':', "").trim().toIntOrNull() ?: return null
        return if (hour in 0..23 && minute in 0..59) hour to minute else null
    }

    /** Marca o alarme da próxima tarefa, ou desmarca quando não sobrou nenhuma. */
    fun arm(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            context, REQUEST,
            Intent(context, NextTaskReceiver::class.java).setAction("io.github.nabikendo.synand.NEXT_TASKS"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val now = System.currentTimeMillis()
        val next = jobs(context).mapNotNull { it.nextAt(now) }.minOrNull()
        if (next == null) manager.cancel(pending) else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
    }

    suspend fun runDue(context: Context, now: Long = System.currentTimeMillis()) {
        // O último horário já atendido impede que um segundo alarme repita a mesma tarefa.
        val from = maxOf(NextPrefs.getLong(context, LAST_RUN), now - WINDOW_MS)
        NextPrefs.putLong(context, LAST_RUN, now)
        val due = jobs(context).filter { job -> job.nextAt(from)?.let { it <= now } == true }
        val once = due.mapNotNull { it.onceId }.toSet()
        if (once.isNotEmpty()) saveTasks(context, loadTasks(context).map { if (it.id in once) it.copy(enabled = false) else it })
        arm(context)
        due.forEach { runAction(context, it.action, it.deviceName, it.title) }
    }

    /** O pedido de cada ação; null nas que acontecem neste aparelho. */
    fun featureFor(action: NextAction, title: String): Message.Feature? = when (action) {
        NextAction.MUTE -> Message.Feature("task", NextHost.TASK_VOLUME, 0)
        NextAction.UNMUTE -> Message.Feature("task", NextHost.TASK_VOLUME, 50)
        NextAction.LOCK -> Message.Feature("task", NextHost.TASK_LOCK)
        NextAction.WAKE -> Message.Feature("task", NextHost.TASK_VIBRATE, 1_500)
        NextAction.ALARM -> Message.Feature("alarm", 1, System.currentTimeMillis() + 5_000, title)
        // b=1: só encerra a sessão. A 0.8.0 ignora o b e também bloqueia a tela.
        NextAction.DISCONNECT -> Message.Feature("timer-end", 2, 1)
        NextAction.CONNECT, NextAction.START_BACKUP -> null
    }

    /** Faz a ação e avisa quando ela não aconteceu. */
    suspend fun runAction(context: Context, action: NextAction, deviceName: String, title: String) {
        if (action == NextAction.START_BACKUP) {
            notify(context, title, NextBackup.run(context))
            return
        }
        val peer = peerNamed(context, deviceName)
        when {
            peer == null -> notify(context, title, tr(R.string.nao_esta_pareado_a_tarefa_nao, deviceName))
            action == NextAction.CONNECT -> connect(context, peer, title)
            !peer.has(Caps.NEXT) -> notify(context, title, tr(R.string.esta_numa_versao_antiga_a_tarefa, deviceName))
            else -> {
                val answer = context.graph.askFor(peer, featureFor(action, title) ?: return)
                if (answer == null) {
                    notify(context, title, tr(R.string.nao_consegui_falar_com, deviceName))
                } else if (answer.b == 0L) {
                    notify(context, title, answer.text)
                }
            }
        }
    }

    /** O Android só deixa abrir a sessão com o Synand na tela; fora disso, um toque no aviso abre. */
    private fun connect(context: Context, peer: Peer, title: String) {
        val intent = ViewerActivity.intent(context, peer.fingerprint, false, ViewerMode.CONTROL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val state = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        if (state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
            context.startActivity(intent)
        } else {
            notify(context, title, tr(R.string.toque_para_conectar_em, peer.displayName), intent)
        }
    }

    private fun notify(context: Context, title: String, text: String, open: Intent = Intent(context, MainActivity::class.java)) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr(R.string.tarefas_do_synand), NotificationManager.IMPORTANCE_DEFAULT))
        val id = 9202 + (title.hashCode() and 0x3FF)
        val pending = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(
            id,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_clock)
                .setContentTitle(title.ifBlank { tr(R.string.tarefa_agendada) })
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build(),
        )
    }

    // Regras de Wi-Fi, bateria e carregador (9)

    /** O que as regras olham. Só a mudança dispara, para a mesma regra não repetir a cada leitura. */
    data class Moment(val ssid: String?, val charging: Boolean, val battery: Int)

    fun fires(rule: NextAutomationRule, before: Moment, now: Moment): Boolean = when (rule.trigger) {
        NextTrigger.WIFI_CONNECTED -> !before.ssid.equals(rule.triggerValue, true) && now.ssid.equals(rule.triggerValue, true)
        NextTrigger.WIFI_LEFT -> before.ssid.equals(rule.triggerValue, true) && !now.ssid.equals(rule.triggerValue, true)
        NextTrigger.CHARGING -> !before.charging && now.charging
        NextTrigger.BATTERY_LOW -> {
            val limit = rule.triggerValue.toIntOrNull() ?: 20
            before.battery > limit && now.battery in 0..limit
        }
        NextTrigger.TIME -> false
    }

    private var moment: Moment? = null

    @Synchronized
    private fun evaluate(context: Context) {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val now = Moment(
            ssid = currentSsid(context),
            charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            battery = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1,
        )
        val before = moment
        moment = now
        if (before == null || before == now) return
        loadRules(context).filter { it.enabled && fires(it, before, now) }.forEach { rule ->
            scope.launch { runAction(context, rule.action, rule.deviceName, rule.name) }
        }
    }

    /** Uma vez por processo. */
    fun watchRules(context: Context) {
        if (moment != null) return
        val app = context.applicationContext
        evaluate(app)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = evaluate(app)
        }
        app.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        app.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) = evaluate(app)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = evaluate(app)
        })
    }

    fun onWifi(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    /** O Android só diz o nome da rede a quem tem a permissão de localização. */
    fun currentSsid(context: Context): String? = runCatching {
        @Suppress("DEPRECATION")
        context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid?.trim('"')
            ?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }.getOrNull()
}

/** O alarme das tarefas. */
class NextTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                NextScheduler.runDue(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}
