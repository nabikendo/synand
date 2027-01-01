package io.github.nabikendo.synand.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import io.github.nabikendo.synand.AppStyle
import io.github.nabikendo.synand.PictureQuality
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.TextSize
import io.github.nabikendo.synand.ThemeMode
import io.github.nabikendo.synand.currentRefreshRate
import io.github.nabikendo.synand.diagnosticReport
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.shareText
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.host.NotificationRelay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.SettingsBackup
import synand.core.EcoMode

@Composable
fun SettingsScreen(
    onGlassPilot: () -> Unit,
    onNews: () -> Unit,
    onPrivacy: () -> Unit,
    onAbout: () -> Unit,
    onPermissions: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val preferences = context.graph.preferences
    val style by preferences.style.collectAsStateWithLifecycle()
    val quality by preferences.quality.collectAsStateWithLifecycle()
    val eco by preferences.eco.collectAsStateWithLifecycle()
    val update by context.graph.updater.updates.collectAsStateWithLifecycle()

    Page(stringResource(R.string.settings), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            Arrangement.spacedBy(16.dp),
        ) {
            Column {
                SectionTitle(R.string.appearance)
                val options = @Composable { modifier: Modifier ->
                    StyleOption(AppStyle.EXPRESSIVE, style, R.string.style_expressive, R.string.style_expressive_help, preferences::setStyle, modifier)
                    StyleOption(AppStyle.GLASS, style, R.string.style_glass, R.string.style_glass_help, preferences::setStyle, modifier)
                }
                if (LocalDensity.current.fontScale > 1.3f) {
                    // Lado a lado, letras grandes quebrariam as palavras no meio.
                    Column(Modifier.selectableGroup(), Arrangement.spacedBy(12.dp)) { options(Modifier) }
                } else {
                    Row(Modifier.height(IntrinsicSize.Min).selectableGroup(), Arrangement.spacedBy(12.dp)) {
                        options(Modifier.weight(1f).fillMaxHeight())
                    }
                }
                Spacer(Modifier.height(12.dp))
                LinkItem(0, 1, R.drawable.ic_mirror, R.string.glass_pilot_title, R.string.glass_pilot_help, onGlassPilot)
            }
            ThemeSection()
            Column {
                SectionTitle(R.string.picture_quality)
                Column(Modifier.selectableGroup(), Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    ChoiceItem(0, 3, PictureQuality.AUTO, quality, R.string.quality_auto, R.string.quality_auto_help, preferences::setQuality)
                    ChoiceItem(1, 3, PictureQuality.SHARP, quality, R.string.quality_sharp, R.string.quality_sharp_help, preferences::setQuality)
                    ChoiceItem(2, 3, PictureQuality.LIGHT, quality, R.string.quality_light, R.string.quality_light_help, preferences::setQuality)
                }
            }
            Column {
                SectionTitle(R.string.eco_section)
                Column(Modifier.selectableGroup(), Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    ChoiceItem(0, 3, EcoMode.AUTO, eco, R.string.eco_auto, R.string.eco_auto_help, preferences::setEco)
                    ChoiceItem(1, 3, EcoMode.ON, eco, R.string.eco_always, R.string.eco_always_help, preferences::setEco)
                    ChoiceItem(2, 3, EcoMode.OFF, eco, R.string.eco_never, R.string.eco_never_help, preferences::setEco)
                }
            }
            AccessibilitySection()
            SoundsSection()
            LanguageSection()
            BackupSection()
            PrivacySection()
            DirectSection()
            MoreSection(onPrivacy)
            Column {
                SectionTitle(R.string.to_be_controlled)
                SetupCards(rememberSetup(), onlyPending = false)
            }
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                LinkItem(0, 4, R.drawable.ic_help, R.string.about_title, R.string.about_help, onAbout)
                LinkItem(1, 4, R.drawable.ic_key, R.string.android_permissions, R.string.android_permissions_help, onPermissions)
                LinkItem(2, 4, R.drawable.ic_check, R.string.diag_export, R.string.diag_export_help) {
                    shareText(context, tr(R.string.diag_title), diagnosticReport(context))
                }
                LinkItem(3, 4, R.drawable.ic_send, R.string.feedback_title, R.string.feedback_help) {
                    val version = context.graph.updater.installedVersion
                    shareText(
                        context,
                        tr(R.string.feedback_subject, version),
                        tr(R.string.feedback_intro) + diagnosticReport(context),
                    )
                }
            }
            Column {
                SectionTitle(R.string.update_title)
                if (update.offer != null) {
                    UpdateCard(update, onNews)
                } else {
                    ContentCard {
                        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                            Text(
                                update.message ?: stringResource(R.string.update_check_help),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MainButton(
                                if (update.checking) R.string.update_checking else R.string.update_check,
                                { context.graph.updater.check(manual = true) },
                                Modifier.fillMaxWidth(),
                                enabled = !update.checking,
                            )
                        }
                    }
                }
            }
            val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
            Text(
                stringResource(R.string.version, version),
                Modifier.fillMaxWidth().padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StyleOption(
    option: AppStyle,
    current: AppStyle,
    @StringRes title: Int,
    @StringRes help: Int,
    onSelect: (AppStyle) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val selected = option == current
    val outline by animateColorAsState(
        if (selected) colors.primary else Color.Transparent, MaterialTheme.motionScheme.fastEffectsSpec(), label = "contorno",
    )
    val shape = MaterialTheme.shapes.extraLargeIncreased
    ContentCard(
        modifier.border(3.dp, outline, shape).clip(shape)
            .selectable(selected, role = Role.RadioButton) { onSelect(option) },
    ) {
        Box(
            Modifier.fillMaxWidth().padding(12.dp).height(116.dp).clip(MaterialTheme.shapes.large).drawBehind {
                drawRect(colors.surfaceContainer)
                drawSample(
                    card = colors.card(),
                    bar = if (option == AppStyle.GLASS) colors.surfaceBright.copy(alpha = 0.72f) else colors.surfaceContainerHighest,
                    rim = if (option == AppStyle.GLASS) Color.White.copy(alpha = 0.8f) else Color.Transparent,
                    accent = colors.primary,
                )
            },
        )
        Row(Modifier.padding(start = 20.dp, end = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMediumEmphasized)
                Text(stringResource(help), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            RadioButton(selected, onClick = null, Modifier.padding(end = 8.dp))
        }
    }
}

/** Miniatura da tela inicial: um cartão com botão e a barra flutuante. */
private fun DrawScope.drawSample(card: Color, bar: Color, rim: Color, accent: Color) {
    val side = 14.dp.toPx()
    val width = size.width - side * 2
    drawRoundRect(card, Offset(side, side), Size(width, 56.dp.toPx()), CornerRadius(14.dp.toPx()))
    drawRoundRect(accent, Offset(side * 1.7f, 44.dp.toPx()), Size(width - side * 1.4f, 16.dp.toPx()), CornerRadius(8.dp.toPx()))
    val barTopLeft = Offset(size.width * 0.22f, size.height - 34.dp.toPx())
    val barSize = Size(size.width * 0.56f, 22.dp.toPx())
    drawRoundRect(bar, barTopLeft, barSize, CornerRadius(11.dp.toPx()))
    drawRoundRect(rim, barTopLeft, barSize, CornerRadius(11.dp.toPx()), Stroke(1.dp.toPx()))
}

/** Uma opção dentro de um grupo em que só uma vale. */
@Composable
private fun <T : Enum<T>> ChoiceItem(
    index: Int,
    count: Int,
    option: T,
    current: T,
    @StringRes title: Int,
    @StringRes help: Int,
    onSelect: (T) -> Unit,
) {
    SegmentedListItem(
        selected = option == current,
        onClick = { onSelect(option) },
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card()),
        trailingContent = { RadioButton(option == current, onClick = null) },
        supportingContent = { Text(stringResource(help)) },
    ) { Text(stringResource(title)) }
}

@Composable
private fun PrivacySection() {
    val context = LocalContext.current
    val graph = context.graph
    val biometric by graph.preferences.biometricLock.collectAsStateWithLifecycle()
    val clipboard by graph.preferences.clipboardSync.collectAsStateWithLifecycle()
    val sound by graph.preferences.soundOn.collectAsStateWithLifecycle()
    val blackout by graph.preferences.privacyBlackout.collectAsStateWithLifecycle()
    val shareNotifications by graph.preferences.shareNotifications.collectAsStateWithLifecycle()
    val screenPrivacy by graph.preferences.screenPrivacy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // A pessoa libera o acesso fora do app: confere de novo a cada volta.
    val notificationAccess = remember(lifecycle) { NotificationRelay.hasAccess(context) }
    var changingKeys by remember { mutableStateOf(false) }
    var micGranted by remember {
        mutableStateOf(
            context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }
    Column {
        SectionTitle(R.string.privacy_section)
        val preferences = graph.preferences
        Column(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            ToggleItem(0, 6, R.drawable.ic_fingerprint, R.string.biometric_lock, R.string.biometric_lock_help, biometric, preferences::setBiometricLock)
            ToggleItem(1, 6, R.drawable.ic_clipboard, R.string.clipboard_setting, R.string.clipboard_setting_help, clipboard, preferences::setClipboardSync)
            ToggleItem(2, 6, R.drawable.ic_volume, R.string.sound_setting, R.string.sound_setting_help, sound, preferences::setSoundOn)
            ToggleItem(3, 6, R.drawable.ic_watch, R.string.blackout_setting, R.string.blackout_setting_help, blackout, preferences::setPrivacyBlackout)
            ToggleItem(4, 6, R.drawable.ic_bell, R.string.share_notifications, R.string.share_notifications_help, shareNotifications, preferences::setShareNotifications)
            ToggleItem(5, 6, R.drawable.ic_lock, R.string.screen_privacy, R.string.screen_privacy_help, screenPrivacy, preferences::setScreenPrivacy)
        }
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.notification_access), style = MaterialTheme.typography.titleMediumEmphasized)
                Text(
                    stringResource(R.string.notification_access_help),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (notificationAccess) Text(stringResource(R.string.done), style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton({ openNotificationAccess(context) }, ButtonDefaults.shapes()) {
                    Text(stringResource(if (notificationAccess) R.string.notification_access_change else R.string.allow))
                }
                HorizontalDivider()
                Text(stringResource(R.string.change_keys), style = MaterialTheme.typography.titleMediumEmphasized)
                Text(
                    stringResource(R.string.change_keys_help),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton({ changingKeys = true }, ButtonDefaults.shapes()) { Text(stringResource(R.string.change_keys_action)) }
                HorizontalDivider()
                Text(stringResource(R.string.keyboard_section), style = MaterialTheme.typography.titleMediumEmphasized)
                Text(
                    stringResource(R.string.keyboard_section_help),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS),
                            )
                        },
                        ButtonDefaults.shapes(),
                    ) { Text(stringResource(R.string.keyboard_enable)) }
                    FilledTonalButton(
                        {
                            val manager = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                            manager.showInputMethodPicker()
                        },
                        ButtonDefaults.shapes(),
                    ) { Text(stringResource(R.string.keyboard_choose)) }
                }
                HorizontalDivider()
                Text(stringResource(R.string.sound_permission_title), style = MaterialTheme.typography.titleMediumEmphasized)
                Text(
                    stringResource(R.string.sound_permission_help),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (micGranted) {
                    Text(stringResource(R.string.done), style = MaterialTheme.typography.bodyMedium)
                } else {
                    FilledTonalButton({ askMic.launch(android.Manifest.permission.RECORD_AUDIO) }, ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.allow))
                    }
                }
                HorizontalDivider()
                Text(stringResource(R.string.widget_section), style = MaterialTheme.typography.titleMediumEmphasized)
                Text(
                    stringResource(R.string.widget_help),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val keysChanged = stringResource(R.string.change_keys_done)
        if (changingKeys) {
            AlertDialog(
                onDismissRequest = { changingKeys = false },
                title = { Text(stringResource(R.string.change_keys_title)) },
                text = { Text(stringResource(R.string.change_keys_body)) },
                confirmButton = {
                    TextButton({
                        changingKeys = false
                        scope.launch {
                            graph.changeKeys()
                            graph.inbox.events.tryEmit(keysChanged)
                        }
                    }) { Text(stringResource(R.string.change_keys_action)) }
                },
                dismissButton = { TextButton({ changingKeys = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}

/** Direto na opção do Synand; TVs e alguns aparelhos só têm a lista geral, ou nenhuma das duas. */
private fun openNotificationAccess(context: android.content.Context) {
    val direct = android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(
            android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
            NotificationRelay.component(context).flattenToString(),
        )
    val list = android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    for (intent in listOf(direct, list)) {
        try {
            context.startActivity(intent)
            return
        } catch (_: android.content.ActivityNotFoundException) {
            // Tenta a próxima.
        }
    }
    context.graph.inbox.events.tryEmit(context.getString(R.string.notification_access_missing))
}

/** Uma opção de liga e desliga dentro de um grupo de [count]. */
@Composable
internal fun ToggleItem(index: Int, count: Int, icon: Int, title: Int, help: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    SegmentedListItem(
        checked = checked,
        onCheckedChange = onChange,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card()),
        leadingContent = { Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Switch(checked, onCheckedChange = null) },
        supportingContent = { Text(stringResource(help)) },
    ) { Text(stringResource(title)) }
}

/** Rede própria, para usar o Synand sem roteador. */
@Composable
private fun DirectSection() {
    val graph = LocalContext.current.graph
    if (!graph.direct.supported) return
    val resources = androidx.compose.ui.platform.LocalResources.current
    val hosting by graph.direct.hosting.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val turnOn = rememberDirectAccess {
        scope.launch {
            if (graph.direct.host() == null) graph.inbox.events.tryEmit(resources.getString(R.string.direct_failed))
        }
    }
    Column {
        SectionTitle(R.string.direct_title)
        ToggleItem(0, 1, R.drawable.ic_wifi, R.string.direct_setting, R.string.direct_setting_help, hosting) {
            if (it) turnOn() else graph.direct.stop()
        }
    }
}

/** O que vale entre os aparelhos ou só neste, fora da sessão. */
@Composable
private fun MoreSection(onPrivacy: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val preferences = graph.preferences
    val bluetooth by preferences.bluetooth.collectAsStateWithLifecycle()
    val focus by preferences.focusSync.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val focusAllowed = remember(lifecycle) { graph.focus.allowed }
    val bluetoothAllowed = remember(lifecycle, bluetooth) { graph.bluetooth.allowed }
    fun turnBluetooth(on: Boolean) {
        preferences.setBluetooth(on)
        graph.bluetooth.refresh()
    }
    val askBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) turnBluetooth(true) }
    val missing = stringResource(R.string.dream_missing)
    fun openSettings(action: String) = try {
        context.startActivity(android.content.Intent(action))
    } catch (_: android.content.ActivityNotFoundException) {
        graph.inbox.events.tryEmit(missing)
        Unit
    }
    Column {
        SectionTitle(R.string.settings_sync)
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            ToggleItem(0, 3, R.drawable.ic_bluetooth, R.string.bluetooth_setting, R.string.bluetooth_setting_help, bluetooth && bluetoothAllowed) {
                if (it && !graph.bluetooth.allowed) askBluetooth.launch(android.Manifest.permission.BLUETOOTH_CONNECT) else turnBluetooth(it)
            }
            val needsAccess = focus && !focusAllowed
            ToggleItem(1, 3, R.drawable.ic_moon, R.string.focus_setting, if (needsAccess) R.string.focus_needs_access else R.string.focus_setting_help, focus && focusAllowed) {
                preferences.setFocusSync(it)
                if (it && !focusAllowed) openSettings(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            }
            LinkItem(2, 3, R.drawable.ic_lock, R.string.privacy_title, R.string.privacy_row_help, onPrivacy)
        }
    }
}

/** Um item de grupo que abre outra tela. */
@Composable
internal fun LinkItem(index: Int, count: Int, icon: Int, title: Int, help: Int, onClick: () -> Unit) {
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card()),
        leadingContent = { Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Icon(painterResource(R.drawable.ic_right), null) },
        supportingContent = { Text(stringResource(help)) },
    ) { Text(stringResource(title)) }
}

/** Claro, escuro, AMOLED ou o do Android, e a taxa rápida da tela. */
@Composable
private fun ThemeSection() {
    val context = LocalContext.current
    val preferences = context.graph.preferences
    val themeMode by preferences.themeMode.collectAsStateWithLifecycle()
    val highRefresh by preferences.highRefresh.collectAsStateWithLifecycle()
    Column {
        SectionTitle(R.string.theme_title)
        Column(Modifier.selectableGroup(), Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            ChoiceItem(0, 4, ThemeMode.SYSTEM, themeMode, R.string.theme_system, R.string.theme_system_help, preferences::setThemeMode)
            ChoiceItem(1, 4, ThemeMode.LIGHT, themeMode, R.string.theme_light, R.string.theme_light_help, preferences::setThemeMode)
            ChoiceItem(2, 4, ThemeMode.DARK, themeMode, R.string.theme_dark, R.string.theme_dark_help, preferences::setThemeMode)
            ChoiceItem(3, 4, ThemeMode.AMOLED, themeMode, R.string.theme_amoled, R.string.theme_amoled_help, preferences::setThemeMode)
        }
        Column(Modifier.padding(top = 16.dp)) {
            SegmentedListItem(
                checked = highRefresh,
                onCheckedChange = preferences::setHighRefresh,
                shapes = ListItemDefaults.segmentedShapes(0, 1),
                colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card()),
                leadingContent = { Icon(painterResource(R.drawable.ic_mirror), null, tint = MaterialTheme.colorScheme.primary) },
                trailingContent = { Switch(highRefresh, onCheckedChange = null) },
                supportingContent = {
                    Text(stringResource(R.string.high_refresh_help, currentRefreshRate(context).toInt()))
                },
            ) { Text(stringResource(R.string.high_refresh)) }
        }
    }
}

/** Além do que o Android já oferece: animações, texto e contraste só neste app. */
@Composable
private fun AccessibilitySection() {
    val preferences = LocalContext.current.graph.preferences
    val reduce by preferences.reduceAnimations.collectAsStateWithLifecycle()
    val contrast by preferences.highContrast.collectAsStateWithLifecycle()
    val textSize by preferences.textSize.collectAsStateWithLifecycle()
    Column {
        SectionTitle(R.string.accessibility_section)
        Text(
            stringResource(R.string.accessibility_help),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            ToggleItem(0, 2, R.drawable.ic_pause, R.string.reduce_animations, R.string.reduce_animations_help, reduce, preferences::setReduceAnimations)
            ToggleItem(1, 2, R.drawable.ic_brightness_low, R.string.high_contrast, R.string.high_contrast_help, contrast, preferences::setHighContrast)
        }
        Column(Modifier.padding(top = 16.dp)) {
            SectionTitle(R.string.text_size)
            Column(Modifier.selectableGroup(), Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                ChoiceItem(0, 3, TextSize.NORMAL, textSize, R.string.text_size_normal, R.string.text_size_normal_help, preferences::setTextSize)
                ChoiceItem(1, 3, TextSize.LARGE, textSize, R.string.text_size_large, R.string.text_size_large_help, preferences::setTextSize)
                ChoiceItem(2, 3, TextSize.XLARGE, textSize, R.string.text_size_xlarge, R.string.text_size_xlarge_help, preferences::setTextSize)
            }
        }
    }
}

/** Vibração e som ao parear e conectar. */
@Composable
private fun SoundsSection() {
    val preferences = LocalContext.current.graph.preferences
    val haptics by preferences.haptics.collectAsStateWithLifecycle()
    val sounds by preferences.uiSounds.collectAsStateWithLifecycle()
    Column {
        SectionTitle(R.string.sounds_section)
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            ToggleItem(0, 2, R.drawable.ic_bell, R.string.haptics_setting, R.string.haptics_help, haptics, preferences::setHaptics)
            ToggleItem(1, 2, R.drawable.ic_volume, R.string.ui_sounds, R.string.ui_sounds_help, sounds, preferences::setUiSounds)
        }
    }
}

/** Português, inglês ou o idioma do Android, guardado pelo próprio Android. */
@Composable
private fun LanguageSection() {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(android.app.LocaleManager::class.java) }
    var chosen by remember { mutableStateOf(manager.applicationLocales[0]?.language.orEmpty()) }
    fun choose(tag: String) {
        chosen = tag
        manager.applicationLocales =
            if (tag.isEmpty()) android.os.LocaleList.getEmptyLocaleList()
            else android.os.LocaleList.forLanguageTags(tag)
    }
    Column {
        SectionTitle(R.string.language_title)
        Text(
            stringResource(R.string.language_help),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.selectableGroup(), Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            listOf("" to R.string.language_system, "pt" to R.string.language_pt, "en" to R.string.language_en)
                .forEachIndexed { index, (tag, title) ->
                    SegmentedListItem(
                        selected = chosen == tag,
                        onClick = { choose(tag) },
                        shapes = ListItemDefaults.segmentedShapes(index, 3),
                        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card()),
                        trailingContent = { RadioButton(chosen == tag, onClick = null) },
                    ) { Text(stringResource(title)) }
                }
        }
    }
}

/** Exportar e restaurar os ajustes num arquivo escolhido pela pessoa, sem permissão nova. */
@Composable
private fun BackupSection() {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val written = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(SettingsBackup.encode(graph.preferences.exportSettings()).toByteArray())
                    } != null
                }.getOrDefault(false)
            }
            graph.inbox.events.tryEmit(
                tr(if (written) R.string.backup_exported else R.string.backup_invalid),
            )
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val applied = withContext(Dispatchers.IO) {
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                }.getOrNull()
                text?.let(SettingsBackup::decode)?.let { graph.preferences.importSettings(it) }
            }
            graph.inbox.events.tryEmit(
                if (applied == null) tr(R.string.backup_invalid) else tr(R.string.backup_imported, applied),
            )
        }
    }
    Column {
        SectionTitle(R.string.backup_section)
        ContentCard {
            Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.backup_help),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton({ export.launch("synand-ajustes.json") }, ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.backup_export))
                    }
                    FilledTonalButton(
                        { import.launch(arrayOf("application/json", "text/plain")) },
                        ButtonDefaults.shapes(),
                    ) { Text(stringResource(R.string.backup_import)) }
                }
            }
        }
    }
}
