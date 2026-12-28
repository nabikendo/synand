package io.github.nabikendo.synand.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.ui.MainActivity
import io.github.nabikendo.synand.viewer.ViewerActivity

/** Widget da tela inicial: aparelho favorito (ou último usado), estado e conectar com um toque. */
class SynandWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> manager.updateAppWidget(id, views(context)) }
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, SynandWidget::class.java))
            if (ids.isNotEmpty()) SynandWidget().onUpdate(context, manager, ids)
            runCatching { TileService.requestListeningState(context, ComponentName(context, SynandTileService::class.java)) }
        }

        private fun views(context: Context): RemoteViews {
            val peer = runCatching { context.graph.peers.favoriteOrLast() }.getOrNull()
            val views = RemoteViews(context.packageName, R.layout.widget_synand)
            if (peer == null) {
                views.setTextViewText(R.id.widget_name, context.getString(R.string.app_name))
                views.setTextViewText(R.id.widget_status, context.getString(R.string.widget_no_device))
                val open = PendingIntent.getActivity(
                    context, 0,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE,
                )
                views.setTextViewText(R.id.widget_action, context.getString(R.string.widget_pair))
                views.setOnClickPendingIntent(android.R.id.background, open)
                views.setOnClickPendingIntent(R.id.widget_action, open)
                return views
            }
            val status = buildString {
                append(
                    context.getString(
                        when (peer.kind) {
                            synand.core.DeviceKind.TV -> R.string.device_tv
                            synand.core.DeviceKind.TABLET -> R.string.device_tablet
                            else -> R.string.device_phone
                        },
                    ),
                )
                if (peer.battery >= 0) {
                    append(" · ")
                    append(
                        context.getString(
                            if (peer.charging) R.string.battery_charging else R.string.battery_level,
                            peer.battery,
                        ),
                    )
                }
            }
            views.setImageViewResource(
                R.id.widget_icon,
                when (peer.kind) {
                    synand.core.DeviceKind.TV -> R.drawable.ic_tv
                    synand.core.DeviceKind.TABLET -> R.drawable.ic_tablet
                    else -> R.drawable.ic_phone
                },
            )
            views.setTextViewText(R.id.widget_action, context.getString(R.string.widget_connect))
            views.setTextViewText(R.id.widget_name, peer.displayName)
            views.setTextViewText(R.id.widget_status, status)
            val connect = PendingIntent.getActivity(
                context, peer.fingerprint.hashCode(),
                ViewerActivity.intent(context, peer.fingerprint)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(android.R.id.background, connect)
            views.setOnClickPendingIntent(R.id.widget_action, connect)
            return views
        }
    }
}

/** Botão nas Configurações Rápidas para reconectar no último aparelho. */
class SynandTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val peer = runCatching { graph.peers.favoriteOrLast() }.getOrNull()
        qsTile?.apply {
            label = getString(R.string.tile_label)
            subtitle = when {
                graph.inSession -> getString(R.string.tile_active)
                peer != null -> getString(R.string.tile_subtitle, peer.displayName)
                else -> getString(R.string.widget_no_device)
            }
            state = when {
                graph.inSession -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            }
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        // Aceso, o botão encerra a sessão; apagado, começa uma.
        if (graph.inSession) {
            graph.endSessions()
            return
        }
        val peer = runCatching { graph.peers.favoriteOrLast() }.getOrNull()
        val intent = if (peer == null) {
            Intent(this, MainActivity::class.java)
        } else {
            ViewerActivity.intent(this, peer.fingerprint)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            collapseOnAndroid13(intent)
        }
    }

    // Foi trocada pela forma acima só no Android 14, que também a proíbe.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun collapseOnAndroid13(intent: Intent) = startActivityAndCollapse(intent)
}
