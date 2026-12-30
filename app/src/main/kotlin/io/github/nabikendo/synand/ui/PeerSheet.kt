package io.github.nabikendo.synand.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.tr
import synand.core.DeviceKind
import synand.core.Message
import synand.core.Peer

/** Uma ação do cartão; [help] só onde o nome não basta. */
class PeerAction(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, @param:StringRes val help: Int? = null, val run: () -> Unit)

class PeerActionGroup(@param:StringRes val title: Int, val actions: List<PeerAction>)

/** Tudo de um aparelho num lugar: como ele está e o que dá para fazer com ele. O cartão fica só com o principal. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeerSheet(peer: Peer, delayMs: Long?, health: Message.Status?, groups: List<PeerActionGroup>, onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
                Column {
                    Text(peer.displayName, style = MaterialTheme.typography.titleLargeEmphasized)
                    Text(
                        stringResource(
                            when (peer.kind) {
                                DeviceKind.TV -> R.string.device_tv
                                DeviceKind.TABLET -> R.string.device_tablet
                                DeviceKind.PHONE -> R.string.device_phone
                                DeviceKind.UNKNOWN -> R.string.device_unknown
                                DeviceKind.COMPUTER -> R.string.computador
                            },
                        ) + " · " + if (peer.appVersion.isNotBlank()) {
                            stringResource(R.string.synand_version, peer.appVersion)
                        } else {
                            stringResource(R.string.version_old)
                        },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val numbers = listOfNotNull(
                    if (peer.battery >= 0) batteryNumber(peer.battery, peer.charging) else null,
                    delayMs?.let { BigNumber(it.toString(), tr(R.string.ms), stringResource(R.string.number_delay)) },
                )
                if (numbers.isNotEmpty()) BigNumbers(numbers)
                if (health != null) HealthLines(health)
            }
            groups.filter { it.actions.isNotEmpty() }.forEach { group ->
                SectionTitle(group.title)
                group.actions.forEach { action ->
                    ListItem(
                        onClick = {
                            onClose()
                            action.run()
                        },
                        leadingContent = { Icon(painterResource(action.icon), null, tint = MaterialTheme.colorScheme.primary) },
                        supportingContent = action.help?.let { { Text(stringResource(it)) } },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    ) { Text(stringResource(action.label)) }
                }
            }
        }
    }
}
