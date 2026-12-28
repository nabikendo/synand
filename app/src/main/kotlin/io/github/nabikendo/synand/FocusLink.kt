package io.github.nabikendo.synand

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import synand.core.FocusSync

/**
 * Não Perturbe igual nos aparelhos pareados. Só com a opção ligada e o acesso que a pessoa libera no Android. Quem
 * estiver fora do alcance na hora não recebe a mudança.
 */
class FocusLink(private val context: Context, private val preferences: Preferences, private val tell: (Boolean) -> Unit) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val sync = FocusSync(isOn())

    val allowed: Boolean get() = manager.isNotificationPolicyAccessGranted

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val on = isOn()
                if (sync.changedHere(on) && preferences.focusSync.value) tell(on)
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED), ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /** Um aparelho pareado ligou ou desligou o dele. */
    fun onPeer(on: Boolean) {
        if (!preferences.focusSync.value || !allowed || !sync.changedThere(on)) return
        manager.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
    }

    private fun isOn() = when (manager.currentInterruptionFilter) {
        NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> false
        else -> true
    }
}
