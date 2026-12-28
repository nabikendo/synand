package io.github.nabikendo.synand.ui

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.AppLock
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph

/** Mostra [content] só com o app destravado. Com a trava desligada, não faz nada. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LockGate(content: @Composable () -> Unit) {
    val lock = LocalContext.current.graph.lock
    val locked by lock.locked.collectAsStateWithLifecycle()
    if (!locked) {
        content()
        return
    }
    val activity = LocalActivity.current ?: return
    LaunchedEffect(Unit) { askUnlock(activity, lock) }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.biometric_title), style = MaterialTheme.typography.headlineMediumEmphasized)
            MainButton(R.string.confirm, { askUnlock(activity, lock) })
        }
    }
}

private fun askUnlock(activity: Activity, lock: AppLock) {
    val allowed = Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
    val can = activity.getSystemService(BiometricManager::class.java).canAuthenticate(allowed)
    if (can != BiometricManager.BIOMETRIC_SUCCESS) {
        // Aparelho sem nenhum bloqueio de tela: não há o que pedir, e travar para sempre seria pior.
        Toast.makeText(activity, R.string.biometric_unavailable, Toast.LENGTH_LONG).show()
        lock.unlock()
        return
    }
    BiometricPrompt.Builder(activity)
        .setTitle(activity.getString(R.string.biometric_title))
        .setSubtitle(activity.getString(R.string.biometric_subtitle))
        .setAllowedAuthenticators(allowed)
        .build()
        .authenticate(
            CancellationSignal(),
            activity.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = lock.unlock()
            },
        )
}
