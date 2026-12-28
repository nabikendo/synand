package io.github.nabikendo.synand.host

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.nabikendo.synand.graph

/** Botão "Remover" do aviso de aparelho novo. Só tira acesso, então funciona até com o app travado. */
class PairingAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val fingerprint = intent.getStringExtra(EXTRA_FINGERPRINT) ?: return
        context.graph.unpair(fingerprint)
        Notifications.cancelNewDevice(context, fingerprint)
    }

    companion object {
        private const val EXTRA_FINGERPRINT = "fingerprint"

        fun intent(context: Context, fingerprint: String): Intent =
            Intent(context, PairingAlertReceiver::class.java).putExtra(EXTRA_FINGERPRINT, fingerprint)
    }
}
