package io.github.nabikendo.synand

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import io.github.nabikendo.synand.viewer.ViewerActivity
import synand.core.Peer

/** Segurar o ícone do app mostra os aparelhos pareados, para abrir direto na tela deles. */
fun publishShortcuts(context: Context, peers: List<Peer>) {
    val manager = context.getSystemService(ShortcutManager::class.java)
    // Três lugares são dos atalhos fixos (mostrar código, ler código e buscar).
    val room = (manager.maxShortcutCountPerActivity - 3).coerceAtLeast(1)
    manager.dynamicShortcuts = peers.takeLast(room).map { peer ->
        // O nome vem do outro aparelho, e o Android recusa atalho sem texto.
        val name = peer.displayName.ifBlank { context.getString(R.string.app_name) }
        ShortcutInfo.Builder(context, peer.fingerprint)
            .setShortLabel(name)
            .setLongLabel(context.getString(R.string.see_and_control_peer, name))
            .setIcon(
                Icon.createWithResource(
                    context,
                    when (peer.kind) {
                        synand.core.DeviceKind.TV -> R.drawable.ic_tv
                        synand.core.DeviceKind.TABLET -> R.mipmap.shortcut_tablet
                        else -> R.mipmap.shortcut_phone
                    },
                ),
            )
            .setIntent(ViewerActivity.intent(context, peer.fingerprint).setAction(Intent.ACTION_VIEW))
            .build()
    }
}
