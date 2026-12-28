package io.github.nabikendo.synand.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import io.github.nabikendo.synand.viewer.ViewerMode
import synand.core.Caps
import synand.core.Peer

/** O que dá para fazer com o outro aparelho além de controlar a tela. Só aparece o que ele oferece. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtrasSheet(peer: Peer, onOpen: (ViewerMode) -> Unit, onScan: () -> Unit, onPrint: () -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                stringResource(R.string.extras_title, peer.displayName),
                Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
                style = MaterialTheme.typography.titleLargeEmphasized,
            )
            @Composable
            fun item(needs: Int, @DrawableRes icon: Int, @StringRes title: Int, @StringRes help: Int, action: () -> Unit) {
                if (!peer.has(needs)) return
                ListItem(
                    onClick = {
                        onClose()
                        action()
                    },
                    leadingContent = { Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary) },
                    supportingContent = { Text(stringResource(help)) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                ) { Text(stringResource(title)) }
            }
            item(Caps.CAMERA, R.drawable.ic_camera, R.string.extra_camera, R.string.extra_camera_help) { onOpen(ViewerMode.CAMERA) }
            item(Caps.SCAN, R.drawable.ic_scan, R.string.extra_scan, R.string.extra_scan_help, onScan)
            item(Caps.PRINT, R.drawable.ic_printer, R.string.extra_print, R.string.extra_print_help, onPrint)
            item(Caps.SINGLE_APP, R.drawable.ic_apps, R.string.extra_one_app, R.string.extra_one_app_help) { onOpen(ViewerMode.ONE_APP) }
            item(Caps.REMOTE_ONLY, R.drawable.ic_remote, R.string.extra_commands, R.string.extra_commands_help) { onOpen(ViewerMode.COMMANDS) }
            if (!peer.has(Caps.REMOTE_ONLY)) {
                Text(stringResource(R.string.extras_none), Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
