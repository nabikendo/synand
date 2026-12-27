package io.github.nabikendo.synand.host

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.util.Log
import io.github.nabikendo.synand.graph

/** O Android só libera a captura de tela para um serviço em primeiro plano, com notificação visível. */
class MirrorService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            graph.host.stop()
            return START_NOT_STICKY
        }
        // O tipo microfone só entra se a permissão de som já foi concedida:
        // declarar sem permissão faz o Android recusar o serviço.
        val types = if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }
        startForeground(Notifications.MIRROR_ID, Notifications.mirroring(this), types)
        val data = intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        val projection = try {
            data?.let {
                getSystemService(MediaProjectionManager::class.java)
                    .getMediaProjection(intent.getIntExtra(EXTRA_RESULT, 0), it)
            }
        } catch (e: SecurityException) {
            Log.e("Synand", "O Android recusou a captura", e)
            null
        }
        if (projection == null) {
            graph.host.onProjectionFailed()
            stopSelf()
        } else {
            graph.host.onProjectionReady(projection)
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val ACTION_STOP = "stop"
        private const val EXTRA_RESULT = "result"
        private const val EXTRA_DATA = "data"

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, MirrorService::class.java).putExtra(EXTRA_RESULT, resultCode).putExtra(EXTRA_DATA, data)

        fun stopIntent(context: Context): Intent = Intent(context, MirrorService::class.java).setAction(ACTION_STOP)
    }
}
