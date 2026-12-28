package io.github.nabikendo.synand

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Trava opcional do app, igual para todas as telas. Fecha de novo quando o app passa um tempo fora da frente;
 * a folga evita pedir a digital ao voltar de um seletor de arquivo ou de uma permissão.
 */
class AppLock(app: Application, private val preferences: Preferences) : Application.ActivityLifecycleCallbacks {
    private val state = MutableStateFlow(preferences.biometricLock.value)
    val locked: StateFlow<Boolean> = state
    private var visible = 0
    private var hiddenAtMs = 0L

    init {
        app.registerActivityLifecycleCallbacks(this)
    }

    fun lock() {
        state.value = true
    }

    fun unlock() {
        state.value = false
    }

    override fun onActivityPreStarted(activity: Activity) {
        val away = visible == 0 && hiddenAtMs > 0 && SystemClock.elapsedRealtime() - hiddenAtMs > GRACE_MS
        if (away && preferences.biometricLock.value) lock()
        visible++
    }

    override fun onActivityStopped(activity: Activity) {
        if (--visible == 0) hiddenAtMs = SystemClock.elapsedRealtime()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    private companion object {
        const val GRACE_MS = 30_000L
    }
}
