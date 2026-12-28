package io.github.nabikendo.synand.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import io.github.nabikendo.synand.graph

/** O Android abre esta tela quando o cabo liga este aparelho a outro com Synand. Ela só avisa o app e sai. */
class UsbActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        graph.cable.refresh()
        // Com uma sessão aberta, a tela dela continua na frente.
        if (!graph.viewing.value) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
