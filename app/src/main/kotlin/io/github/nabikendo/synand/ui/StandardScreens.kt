package io.github.nabikendo.synand.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.diagnosticReport
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.host.NotificationRelay
import io.github.nabikendo.synand.openLink
import io.github.nabikendo.synand.shareText
import io.github.nabikendo.synand.tr
import synand.core.Peer
import synand.core.matchesSearch

private const val GITHUB = "https://github.com/nabikendo/synand"

/** Sobre completa: versão, o que é, agradecimentos, licenças reais e o GitHub. */
@Composable
fun AboutScreen(onPrivacy: () -> Unit, onPermissions: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val version = context.graph.updater.installedVersion
    val libraries = listOf(
        R.string.lib_androidx to R.string.license_apache,
        R.string.lib_kotlin to R.string.license_apache,
        R.string.lib_zxing to R.string.license_apache,
        R.string.lib_mlkit to R.string.license_mlkit,
        R.string.lib_bouncycastle to R.string.license_bouncycastle,
        R.string.lib_desktop to R.string.license_apache,
        R.string.lib_ffmpeg to R.string.license_ffmpeg,
        R.string.lib_material_glass to R.string.license_apache,
        R.string.lib_liquidglass to R.string.license_apache,
    )
    Page(stringResource(R.string.about_title), subtitle = stringResource(R.string.version, version), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            Arrangement.spacedBy(16.dp),
        ) {
            ContentCard {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.about_what), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.about_made_by),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column {
                SectionTitle(R.string.thanks_title)
                ContentCard {
                    Text(
                        stringResource(R.string.thanks_text),
                        Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            Column {
                SectionTitle(R.string.licenses_title)
                Text(
                    stringResource(R.string.licenses_help),
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    libraries.forEachIndexed { index, (name, license) ->
                        SegmentedListItem(
                            onClick = {},
                            shapes = ListItemDefaults.segmentedShapes(index, libraries.size),
                            colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card()),
                            supportingContent = { Text(stringResource(license)) },
                        ) { Text(stringResource(name)) }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                LinkItem(0, 5, R.drawable.ic_web, R.string.github_title, R.string.github_help) { openLink(context, GITHUB) }
                LinkItem(1, 5, R.drawable.ic_star, R.string.whats_new_see, R.string.update_title) {
                    openLink(context, "$GITHUB/releases/tag/v$version")
                }
                LinkItem(2, 5, R.drawable.ic_lock, R.string.privacy_title, R.string.privacy_row_help, onPrivacy)
                LinkItem(3, 5, R.drawable.ic_key, R.string.android_permissions, R.string.android_permissions_help, onPermissions)
                LinkItem(4, 5, R.drawable.ic_send, R.string.feedback_title, R.string.feedback_help) {
                    shareText(
                        context,
                        tr(R.string.feedback_subject, version),
                        tr(R.string.feedback_intro) + diagnosticReport(context),
                    )
                }
            }
        }
    }
}

private class PermissionRow(
    @DrawableRes val icon: Int,
    @StringRes val title: Int,
    @StringRes val why: Int,
    val granted: Boolean,
)

/** Cada permissão do Android, para que serve e se está liberada. Nada é pedido aqui. */
@Composable
fun PermissionsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    // Quem volta das configurações do Android já vê o estado novo.
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose {}
    }
    val rows = remember(refresh) {
        fun has(permission: String) =
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        val alarms = context.getSystemService(AlarmManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        listOf(
            PermissionRow(R.drawable.ic_camera, R.string.perm_camera, R.string.perm_camera_why, has(Manifest.permission.CAMERA)),
            PermissionRow(R.drawable.ic_volume, R.string.perm_mic, R.string.perm_mic_why, has(Manifest.permission.RECORD_AUDIO)),
            PermissionRow(R.drawable.ic_bell, R.string.perm_notifications, R.string.perm_notifications_why, has(Manifest.permission.POST_NOTIFICATIONS)),
            PermissionRow(R.drawable.ic_bluetooth, R.string.perm_bluetooth, R.string.perm_bluetooth_why, has(Manifest.permission.BLUETOOTH_CONNECT)),
            PermissionRow(R.drawable.ic_wifi, R.string.perm_nearby_wifi, R.string.perm_nearby_wifi_why, has(Manifest.permission.NEARBY_WIFI_DEVICES)),
            PermissionRow(
                R.drawable.ic_router, R.string.perm_location, R.string.perm_location_why,
                has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION),
            ),
            PermissionRow(R.drawable.ic_photo, R.string.perm_photos, R.string.perm_photos_why, has(Manifest.permission.READ_MEDIA_IMAGES)),
            PermissionRow(R.drawable.ic_pointer, R.string.perm_accessibility, R.string.perm_accessibility_why, ControlService.current.value != null),
            PermissionRow(R.drawable.ic_notifications, R.string.perm_listener, R.string.perm_listener_why, NotificationRelay.hasAccess(context)),
            PermissionRow(
                R.drawable.ic_down, R.string.perm_install, R.string.perm_install_why,
                context.packageManager.canRequestPackageInstalls(),
            ),
            PermissionRow(
                R.drawable.ic_clock, R.string.perm_alarms, R.string.perm_alarms_why,
                alarms.canScheduleExactAlarms() &&
                    (Build.VERSION.SDK_INT < 34 || notifications.canUseFullScreenIntent()),
            ),
        )
    }
    Page(stringResource(R.string.android_permissions), subtitle = stringResource(R.string.android_permissions_help), onBack = onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            items(rows) { row ->
                val index = rows.indexOf(row)
                SegmentedListItem(
                    onClick = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null),
                            ),
                        )
                    },
                    shapes = ListItemDefaults.segmentedShapes(index, rows.size),
                    colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card()),
                    leadingContent = {
                        Icon(painterResource(row.icon), null, tint = MaterialTheme.colorScheme.primary)
                    },
                    trailingContent = {
                        Text(
                            stringResource(if (row.granted) R.string.perm_on else R.string.perm_off),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (row.granted) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    supportingContent = { Text(stringResource(row.why)) },
                ) { Text(stringResource(row.title)) }
            }
            item("abrir") {
                Text(
                    stringResource(R.string.perm_open_settings),
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private class SearchEntry(
    val target: String,
    @DrawableRes val icon: Int,
    @StringRes val title: Int,
    @StringRes val help: Int,
)

/** Busca global: aparelhos pareados e as telas e ajustes do app, sem acento nem caixa. */
@Composable
fun SearchScreen(onDevice: (Peer) -> Unit, onTarget: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val peers by context.graph.peers.all.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    val entries = listOf(
        SearchEntry("show_code", R.drawable.ic_qr, R.string.show_code, R.string.share_code_help),
        SearchEntry("scan", R.drawable.ic_scan, R.string.scan_code, R.string.perm_camera_why),
        SearchEntry("guest", R.drawable.ic_key, R.string.guest_code, R.string.guest_help),
        SearchEntry("settings", R.drawable.ic_settings, R.string.settings, R.string.appearance),
        SearchEntry("settings", R.drawable.ic_moon, R.string.theme_title, R.string.theme_amoled_help),
        SearchEntry("settings", R.drawable.ic_battery, R.string.eco_section, R.string.eco_auto_help),
        SearchEntry("settings", R.drawable.ic_zoom, R.string.accessibility_section, R.string.accessibility_help),
        SearchEntry("settings", R.drawable.ic_file, R.string.backup_section, R.string.backup_help),
        SearchEntry("settings", R.drawable.ic_web, R.string.language_title, R.string.language_help),
        SearchEntry("settings", R.drawable.ic_volume, R.string.sounds_section, R.string.haptics_help),
        SearchEntry("about", R.drawable.ic_help, R.string.about_title, R.string.about_help),
        SearchEntry("permissions", R.drawable.ic_key, R.string.android_permissions, R.string.android_permissions_help),
        SearchEntry("privacy", R.drawable.ic_lock, R.string.privacy_title, R.string.privacy_row_help),
        SearchEntry("diagnostics", R.drawable.ic_check, R.string.diagnostico, R.string.diag_export_help),
        SearchEntry("tools", R.drawable.ic_apps, R.string.tab_tools, R.string.tools_together),
        SearchEntry("history", R.drawable.ic_clock, R.string.history, R.string.profile),
        SearchEntry("profile", R.drawable.ic_person, R.string.profile, R.string.profile_ready),
        SearchEntry("web", R.drawable.ic_web, R.string.web_title, R.string.web_row_help),
        SearchEntry("look", R.drawable.ic_photo, R.string.look_title, R.string.look_row_help),
        SearchEntry("network", R.drawable.ic_router, R.string.network_title, R.string.network_help),
    )
    val shownPeers = peers.filter { matchesSearch(query, it.displayName) }
    val shownEntries = entries.filter { matchesSearch(query, tr(it.title), tr(it.help)) }
    Page(stringResource(R.string.search_title), onBack = onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item("campo") {
                OutlinedTextField(
                    query, { query = it },
                    Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.search_global_placeholder)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                    singleLine = true,
                    shape = CircleShape,
                )
            }
            if (shownPeers.isEmpty() && shownEntries.isEmpty()) {
                item("vazio") {
                    Text(
                        stringResource(R.string.search_empty),
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (shownPeers.isNotEmpty()) {
                item("aparelhos") {
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        SectionTitle(R.string.search_devices_section)
                        shownPeers.forEachIndexed { index, peer ->
                            SegmentedListItem(
                                onClick = { onDevice(peer) },
                                shapes = ListItemDefaults.segmentedShapes(index, shownPeers.size),
                                colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card()),
                                leadingContent = {
                                    Icon(painterResource(R.drawable.ic_phone), null, tint = MaterialTheme.colorScheme.primary)
                                },
                            ) { Text(peer.displayName) }
                        }
                    }
                }
            }
            if (shownEntries.isNotEmpty()) {
                item("telas") {
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        SectionTitle(R.string.search_screens_section)
                        shownEntries.forEachIndexed { index, entry ->
                            LinkItem(index, shownEntries.size, entry.icon, entry.title, entry.help) {
                                onTarget(entry.target)
                            }
                        }
                    }
                }
            }
        }
    }
}

