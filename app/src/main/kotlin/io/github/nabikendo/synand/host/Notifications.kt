package io.github.nabikendo.synand.host

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph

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
