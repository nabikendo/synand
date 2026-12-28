package io.github.nabikendo.synand.viewer

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import io.github.nabikendo.synand.host.Notifications

/** Mantém o som do outro aparelho tocando com a tela apagada ou em outro app. */
class SpeakerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            Notifications.SPEAKER_ID, Notifications.speaker(this, intent?.getStringExtra(EXTRA_NAME).orEmpty()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
        return START_NOT_STICKY
    }

    companion object {
        private const val EXTRA_NAME = "name"

        fun start(context: Context, peerName: String) {
            // Se o app não estiver à vista, o Android recusa; o som segue enquanto ele deixar.
            runCatching { context.startForegroundService(Intent(context, SpeakerService::class.java).putExtra(EXTRA_NAME, peerName)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SpeakerService::class.java))
        }
    }
}
