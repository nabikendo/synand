package io.github.nabikendo.synand.host

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import synand.core.AppEntry
import synand.core.Message
import kotlin.math.roundToInt

/** Volume, brilho e apps deste aparelho, para os comandos rápidos de quem controla. */
fun currentLevels(context: Context): Message.Levels {
    val audio = context.getSystemService(AudioManager::class.java)
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    // TV ligada por HDMI costuma ter volume fixo: quem muda é a própria TV.
    val volume = if (audio.isVolumeFixed) -1 else audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    val brightness = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) * 100 / 255
    return Message.Levels(volume, brightness.coerceIn(0, 100))
}

fun setMusicVolume(context: Context, percent: Int) {
    val audio = context.getSystemService(AudioManager::class.java)
    if (audio.isVolumeFixed) return
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (percent * max / 100f).roundToInt(), 0)
}

/** Apps que aparecem na tela inicial. Lê do disco: chamar fora da thread principal. */
fun installedApps(context: Context): List<AppEntry> {
    val packages = context.packageManager
    val categories = listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
    return categories.flatMap { packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0) }
        .distinctBy { it.activityInfo.packageName }
        .map { AppEntry(it.activityInfo.packageName, it.loadLabel(packages).toString()) }
        .sortedBy { it.label.lowercase() }
}

fun launchIntent(context: Context, packageName: String): Intent? =
    context.packageManager.run { getLaunchIntentForPackage(packageName) ?: getLeanbackLaunchIntentForPackage(packageName) }
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
