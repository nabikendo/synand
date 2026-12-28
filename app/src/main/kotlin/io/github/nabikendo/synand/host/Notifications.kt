package io.github.nabikendo.synand.host

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import synand.core.Message
import synand.core.Peer

object Notifications {
    const val MIRROR_ID = 1
    private const val REQUEST_ID = 2
    private const val MIRROR_CHANNEL = "mirror"
    private const val REQUEST_CHANNEL = "request"

    fun mirroring(context: Context): Notification {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(MIRROR_CHANNEL, context.getString(R.string.channel_mirror), NotificationManager.IMPORTANCE_LOW),
        )
        val stop = PendingIntent.getService(context, 0, MirrorService.stopIntent(context), PendingIntent.FLAG_IMMUTABLE)
        val name = (context.graph.host.state.value as? HostController.State.AwaitingConsent)?.peerName.orEmpty()
        return Notification.Builder(context, MIRROR_CHANNEL)
            .setSmallIcon(R.drawable.ic_mirror)
            .setContentTitle(context.getString(R.string.mirroring_to, name))
            .addAction(Notification.Action.Builder(null, context.getString(R.string.stop), stop).build())
            .setOngoing(true)
            .build()
    }

    fun showRequest(context: Context, consent: Intent, peerName: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(REQUEST_CHANNEL, context.getString(R.string.channel_request), NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(context, 0, consent, PendingIntent.FLAG_IMMUTABLE)
        manager.notify(
            REQUEST_ID,
            Notification.Builder(context, REQUEST_CHANNEL)
                .setSmallIcon(R.drawable.ic_mirror)
                .setContentTitle(context.getString(R.string.wants_to_see, peerName))
                .setContentText(context.getString(R.string.tap_to_confirm))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun cancelRequest(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(REQUEST_ID)

    private const val RECORDING_ID = 3
    private const val RING_ID = 4
    private const val AUDIO_ID = 5

    /** Aviso visível de que a sessão está sendo gravada do outro lado. */
    fun showRecording(context: Context, peerName: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(MIRROR_CHANNEL, context.getString(R.string.channel_mirror), NotificationManager.IMPORTANCE_LOW),
        )
        manager.notify(
            RECORDING_ID,
            Notification.Builder(context, MIRROR_CHANNEL)
                .setSmallIcon(R.drawable.ic_mirror)
                .setContentTitle(context.getString(R.string.recording_remote, peerName))
                .setOngoing(true)
                .build(),
        )
    }

    const val LOCAL_RECORDING_ID = 6

    /** Gravação feita neste aparelho; o Android exige o aviso enquanto ela durar. */
    fun recordingHere(context: Context): Notification {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(MIRROR_CHANNEL, context.getString(R.string.channel_mirror), NotificationManager.IMPORTANCE_LOW),
        )
        return Notification.Builder(context, MIRROR_CHANNEL)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(context.getString(R.string.recording_now))
            .setOngoing(true)
            .build()
    }

    private const val NEW_DEVICE_ID = 7
    private const val PEER_ID = 8
    private const val SECURITY_CHANNEL = "security"
    private const val PEER_CHANNEL = "peer"

    /** Um aparelho acabou de ser pareado aqui: se não foi a pessoa, dá para tirar na hora. */
    fun showNewDevice(context: Context, peer: Peer) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(SECURITY_CHANNEL, context.getString(R.string.channel_security), NotificationManager.IMPORTANCE_HIGH),
        )
        val code = peer.fingerprint.hashCode()
        val remove = PendingIntent.getBroadcast(
            context, code, PairingAlertReceiver.intent(context, peer.fingerprint), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, io.github.nabikendo.synand.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val text = context.getString(R.string.new_device_text)
        manager.notify(
            peer.fingerprint, NEW_DEVICE_ID,
            Notification.Builder(context, SECURITY_CHANNEL)
                .setSmallIcon(R.drawable.ic_key)
                .setContentTitle(context.getString(R.string.new_device_title, peer.name))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, context.getString(R.string.new_device_remove), remove).build())
                .setAutoCancel(true)
                .build(),
        )
    }

    fun cancelNewDevice(context: Context, fingerprint: String) =
        context.getSystemService(NotificationManager::class.java).cancel(fingerprint, NEW_DEVICE_ID)

    /** Notificação do aparelho controlado, mostrada aqui. Devolve false se este aparelho não deixa o app notificar. */
    fun showPeer(context: Context, peerName: String, message: Message.NotificationPosted, open: Intent): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(
            NotificationChannel(PEER_CHANNEL, context.getString(R.string.channel_peer), NotificationManager.IMPORTANCE_HIGH),
        )
        val tap = PendingIntent.getActivity(
            context, message.key.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            message.key, PEER_ID,
            Notification.Builder(context, PEER_CHANNEL)
                .setSmallIcon(R.drawable.ic_notifications)
                .setSubText(context.getString(R.string.peer_notification_source, message.app, peerName))
                .setContentTitle(message.title.ifBlank { message.app })
                .setContentText(message.text)
                .setStyle(Notification.BigTextStyle().bigText(message.text))
                .setContentIntent(tap)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    fun cancelPeer(context: Context, key: String) =
        context.getSystemService(NotificationManager::class.java).cancel(key, PEER_ID)

    /** Fim da sessão: as notificações do outro aparelho não abrem mais nada. */
    fun cancelAllPeer(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.id == PEER_ID }.forEach { manager.cancel(it.tag, PEER_ID) }
    }

    fun cancelRecording(context: Context) =
        context.getSystemService(NotificationManager::class.java).cancel(RECORDING_ID)

    fun showRing(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(REQUEST_CHANNEL, context.getString(R.string.channel_request), NotificationManager.IMPORTANCE_HIGH),
        )
        manager.notify(
            RING_ID,
            Notification.Builder(context, REQUEST_CHANNEL)
                .setSmallIcon(R.drawable.ic_mirror)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.ring_here))
                .setAutoCancel(true)
                .build(),
        )
    }

    fun showAudioPermission(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(REQUEST_CHANNEL, context.getString(R.string.channel_request), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, 1,
            Intent(context, io.github.nabikendo.synand.ui.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            AUDIO_ID,
            Notification.Builder(context, REQUEST_CHANNEL)
                .setSmallIcon(R.drawable.ic_mirror)
                .setContentTitle(context.getString(R.string.sound_permission_title))
                .setContentText(context.getString(R.string.sound_permission_help))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}
