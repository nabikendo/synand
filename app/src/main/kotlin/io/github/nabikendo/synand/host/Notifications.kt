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
}
