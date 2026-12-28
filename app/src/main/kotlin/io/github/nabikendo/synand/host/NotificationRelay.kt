package io.github.nabikendo.synand.host

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.nabikendo.synand.graph
import synand.core.Message
import java.util.concurrent.ConcurrentHashMap

/**
 * Lê as notificações deste aparelho para mandar a quem o controla. Só entrega algo com a sessão confirmada, a opção
 * ligada aqui e o outro lado pedindo. O mesmo acesso é o que o Android exige para os controles de mídia.
 */
class NotificationRelay : NotificationListenerService() {
    override fun onListenerConnected() {
        current = this
    }

    override fun onListenerDisconnected() {
        current = null
    }

    override fun onNotificationPosted(notification: StatusBarNotification) {
        val send = sink ?: return
        if (!graph.preferences.shareNotifications.value) return
        val message = toMessage(notification) ?: return
        sent += message.key
        send(message)
    }

    override fun onNotificationRemoved(notification: StatusBarNotification) {
        // Só avisa do que mandou: o identificador traz o nome do app.
        if (sent.remove(notification.key)) sink?.invoke(Message.NotificationRemoved(notification.key))
    }

    private fun toMessage(posted: StatusBarNotification): Message.NotificationPosted? {
        val notification = posted.notification
        val hidden = posted.packageName == packageName || posted.isOngoing ||
            notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 ||
            notification.visibility == Notification.VISIBILITY_SECRET
        if (hidden) return null
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (
            notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: notification.extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return null
        val app = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(posted.packageName, 0)).toString()
        }.getOrDefault(posted.packageName)
        return Message.NotificationPosted(posted.key, app, title, text)
    }

    companion object {
        @Volatile
        private var current: NotificationRelay? = null

        /** Para onde vão as notificações durante a sessão; null fora dela. */
        @Volatile
        var sink: ((Message) -> Unit)? = null
            set(value) {
                sent.clear()
                field = value
            }

        private val sent: MutableSet<String> = ConcurrentHashMap.newKeySet()

        fun component(context: Context) = ComponentName(context, NotificationRelay::class.java)

        fun hasAccess(context: Context) =
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))

        /** Abre o que a notificação abriria se a pessoa tocasse nela aqui. */
        fun open(key: String) {
            if (key !in sent) return
            val service = current ?: return
            if (!service.graph.preferences.shareNotifications.value) return
            val posted = runCatching { service.getActiveNotifications(arrayOf(key)) }.getOrNull()?.firstOrNull() ?: return
            val intent = posted.notification.contentIntent ?: return
            val options = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= 34) {
                options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            }
            try {
                intent.send(ControlService.current.value ?: service, 0, null, null, null, null, options.toBundle())
                if (posted.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) service.cancelNotification(key)
            } catch (_: PendingIntent.CanceledException) {
                // O app já desistiu dela.
            }
        }
    }
}
