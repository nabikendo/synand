package io.github.nabikendo.synand.host

import android.app.Activity
import android.app.KeyguardManager

/** Mostra a pergunta mesmo com a tela apagada, mas só deixa responder depois do desbloqueio. */
fun Activity.whenUnlocked(onDenied: () -> Unit, onUnlocked: () -> Unit) {
    setShowWhenLocked(true)
    setTurnScreenOn(true)
    val keyguard = getSystemService(KeyguardManager::class.java)
    if (!keyguard.isKeyguardLocked) {
        onUnlocked()
        return
    }
    keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
        override fun onDismissSucceeded() = onUnlocked()
        override fun onDismissCancelled() = onDenied()
        override fun onDismissError() = onDenied()
    })
}
