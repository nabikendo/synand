package io.github.nabikendo.synand

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import synand.core.Caps
import synand.core.DeviceInfo
import synand.core.DeviceKind
import synand.core.Message

/** Que tipo de aparelho é este: celular, tablet ou TV. */
fun deviceKind(context: Context): DeviceKind {
    val uiMode = context.getSystemService(UiModeManager::class.java)
    val isTv = uiMode.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    return when {
        isTv -> DeviceKind.TV
        context.resources.configuration.smallestScreenWidthDp >= 600 -> DeviceKind.TABLET
        else -> DeviceKind.PHONE
    }
}

fun appVersion(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

fun selfInfo(context: Context, name: String): DeviceInfo {
    val kind = deviceKind(context)
    return DeviceInfo(name, kind == DeviceKind.TABLET, kind, appVersion(context), capabilities(context))
}

/** O que este aparelho consegue oferecer: há TVs sem câmera e Androids sem impressão. */
private fun capabilities(context: Context): Int {
    val features = context.packageManager
    var missing = 0
    if (Build.VERSION.SDK_INT < 34) missing = missing or Caps.SINGLE_APP
    if (!features.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) missing = missing or Caps.CAMERA or Caps.SCAN
    if (!features.hasSystemFeature(PackageManager.FEATURE_PRINTING)) missing = missing or Caps.PRINT
    return Caps.ALL and missing.inv()
}

/** Como este aparelho está agora, para o cartão do outro lado. */
fun statusMessage(context: Context): Message.Status {
    val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val battery = if (level >= 0 && scale > 0) level * 100 / scale else -1
    val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    val storageFreeMb = runCatching {
        StatFs(context.filesDir.path).availableBytes / (1024 * 1024)
    }.getOrDefault(-1)
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    @Suppress("DEPRECATION")
    val wifiDbm = runCatching {
        context.getSystemService(WifiManager::class.java).connectionInfo?.rssi ?: -127
    }.getOrDefault(-127)
    return Message.Status(
        battery = battery,
        charging = plugged != 0,
        appVersion = appVersion(context),
        kind = deviceKind(context),
        storageFreeMb = storageFreeMb,
        ramFreeMb = memory.availMem / (1024 * 1024),
        wifiDbm = wifiDbm,
        uptimeMin = SystemClock.elapsedRealtime() / 60_000,
        // Zero exato é o que aparelhos sem sensor (TV, emulador) costumam informar.
        temperatureTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it != 0 },
    )
}

val isTvDevice: (Context) -> Boolean = { deviceKind(it) == DeviceKind.TV }
val androidVersion: String = Build.VERSION.RELEASE.orEmpty()
