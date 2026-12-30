package io.github.nabikendo.synand

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Display
import android.view.Window
import android.view.WindowManager
import synand.core.DiagnosticFacts
import synand.core.pickRefreshRate

/** A economia de bateria do Android está ligada? */
fun powerSaverOn(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

/**
 * Pede 90/120 Hz à janela quando a tela oferece e o ajuste está ligado. Com a economia de
 * bateria do Android ligada, ou numa tela de 60 Hz, não pede nada. Devolve a taxa pedida.
 */
fun applyHighRefresh(activity: Activity): Float? {
    val preferences = activity.graph.preferences
    val display = activity.getSystemService(DisplayManager::class.java)
        ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
    val supported = display.supportedModes.map { it.refreshRate }
    val wanted = pickRefreshRate(supported, preferences.highRefresh.value, powerSaverOn(activity))
    val attributes = activity.window.attributes
    if (wanted == null) {
        if (attributes.preferredRefreshRate != 0f) {
            attributes.preferredRefreshRate = 0f
            activity.window.attributes = attributes
        }
        return null
    }
    attributes.preferredRefreshRate = wanted
    activity.window.attributes = attributes
    return wanted
}

/** A taxa que a tela está usando agora, para mostrar nas Configurações e no diagnóstico. */
fun currentRefreshRate(context: Context): Float =
    context.getSystemService(DisplayManager::class.java)
        ?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f

/** Privacidade na tela (opt-in): fora das capturas e da lista de recentes. */
fun applyScreenPrivacy(window: Window, on: Boolean) {
    if (on) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

/** Vibração e som curtos ao parear e ao conectar, conforme os ajustes. */
fun eventFeedback(context: Context) {
    val preferences = context.graph.preferences
    if (preferences.haptics.value) {
        context.getSystemService(Vibrator::class.java)
            ?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
    }
    if (preferences.uiSounds.value) {
        runCatching {
            val tones = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
            tones.startTone(ToneGenerator.TONE_PROP_ACK, 150)
            android.os.Handler(context.mainLooper).postDelayed({ tones.release() }, 300)
        }
    }
}

/** Abre um endereço no navegador; sem navegador (TV), avisa em vez de quebrar. */
fun openLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: android.content.ActivityNotFoundException) {
        context.graph.inbox.events.tryEmit(tr(R.string.link_missing))
    }
}

/** Manda um texto para outro app (e-mail, mensagens), com a pessoa escolhendo para onde. */
fun shareText(context: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    try {
        context.startActivity(Intent.createChooser(send, subject))
    } catch (_: android.content.ActivityNotFoundException) {
        context.graph.inbox.events.tryEmit(tr(R.string.link_missing))
    }
}

/**
 * O relatório de diagnóstico para exportar e para o feedback. Só versões, contagens e
 * estados: nenhum nome de aparelho, endereço, rede ou identificador sai daqui.
 * [checks] são os estados da tela de diagnóstico, já sem nome de aparelho.
 */
fun diagnosticReport(context: Context, checks: List<Pair<String, String>> = emptyList()): String {
    val graph = context.graph
    val facts = DiagnosticFacts(
        appVersion = graph.updater.installedVersion,
        androidVersion = Build.VERSION.RELEASE.orEmpty(),
        deviceKind = graph.kind.name,
        pairedCount = graph.peers.all.value.size,
        onlineCount = graph.discovery.visible.value.size,
        refreshRateHz = currentRefreshRate(context).toInt(),
        powerSaver = powerSaverOn(context),
        ecoMode = graph.preferences.eco.value.name,
        themeMode = graph.preferences.themeMode.value.name,
        checks = checks,
    )
    val labels = mapOf(
        "app" to R.string.diag_app,
        "android" to R.string.diag_android,
        "kind" to R.string.diag_kind,
        "paired" to R.string.diag_paired,
        "online" to R.string.diag_online,
        "refresh" to R.string.diag_refresh,
        "power_saver" to R.string.diag_power_saver,
        "eco" to R.string.diag_eco,
        "theme" to R.string.diag_theme,
    )
    return buildString {
        appendLine(tr(R.string.diag_title))
        for ((key, value) in facts.lines()) {
            val label = labels[key]?.let { tr(it) } ?: key
            appendLine("$label: $value")
        }
        append(tr(R.string.diag_no_personal))
    }
}
