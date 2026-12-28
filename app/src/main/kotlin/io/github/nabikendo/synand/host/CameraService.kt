package io.github.nabikendo.synand.host

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import io.github.nabikendo.synand.graph

/** Mantém a câmera aberta com o app fechado, com o aviso visível que o Android exige. */
class CameraService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(Notifications.MIRROR_ID, Notifications.mirroring(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
            graph.host.onCameraReady()
        } catch (e: RuntimeException) { // Sem permissão, ou o app saiu da frente antes de o serviço subir.
            Log.w("Synand", "O Android recusou a câmera", e)
            graph.host.onProjectionFailed()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        fun start(context: Context) = context.startForegroundService(Intent(context, CameraService::class.java))
        fun stop(context: Context) = context.stopService(Intent(context, CameraService::class.java))
    }
}
