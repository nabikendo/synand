package io.github.nabikendo.synand.host

import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import synand.core.MediaAction
import synand.core.MediaExtra
import synand.core.Message

/**
 * O que está tocando neste aparelho e os comandos de quem controla. Sem o acesso às notificações o Android não conta
 * o que toca, mas as teclas de mídia continuam funcionando. Thread principal.
 */
class HostMedia(private val context: Context, private val send: (Message) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private var last: Message.MediaState? = null
    private val poll = object : Runnable {
        override fun run() {
            val now = read()
            if (now != last) send(now)
            last = now
            main.postDelayed(this, 1_000)
        }
    }

    fun start() {
        stop()
        poll.run()
    }

    fun stop() {
        main.removeCallbacks(poll)
        last = null
    }

    private fun player(): MediaController? {
        val active = try {
            sessions.getActiveSessions(NotificationRelay.component(context))
        } catch (_: SecurityException) {
            return null
        }
        return active.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: active.firstOrNull()
    }

    private fun read(): Message.MediaState {
        if (!NotificationRelay.hasAccess(context)) return Message.MediaState(access = false)
        val player = player() ?: return Message.MediaState(access = true)
        val state = player.playbackState
        val metadata = player.metadata
        val packages = context.packageManager
        val app = runCatching { packages.getApplicationLabel(packages.getApplicationInfo(player.packageName, 0)).toString() }
            .getOrDefault(player.packageName)
        return Message.MediaState(
            access = true,
            app = app,
            title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            playing = state?.state == PlaybackState.STATE_PLAYING,
            positionMs = position(state),
            durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0,
            canSeek = state.allows(PlaybackState.ACTION_SEEK_TO),
            extras = state?.customActions.orEmpty().map { MediaExtra(it.action, it.name.toString()) },
        )
    }

    private fun position(state: PlaybackState?): Long {
        if (state == null || state.position < 0) return 0
        if (state.state != PlaybackState.STATE_PLAYING) return state.position
        // O player informa a posição de vez em quando; o resto é conta.
        val elapsed = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
        return state.position + (elapsed * state.playbackSpeed).toLong().coerceAtLeast(0)
    }

    fun command(command: Message.MediaCommand) {
        val player = player()
        val controls = player?.transportControls
        val state = player?.playbackState
        when (command.action) {
            MediaAction.PLAY_PAUSE -> key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            MediaAction.PREVIOUS -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            MediaAction.NEXT -> key(KeyEvent.KEYCODE_MEDIA_NEXT)
            MediaAction.REWIND ->
                if (state.allows(PlaybackState.ACTION_SEEK_TO)) {
                    controls?.seekTo((position(state) - SKIP_MS).coerceAtLeast(0))
                } else {
                    key(KeyEvent.KEYCODE_MEDIA_REWIND)
                }
            MediaAction.FORWARD ->
                if (state.allows(PlaybackState.ACTION_SEEK_TO)) {
                    val end = player?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 } ?: Long.MAX_VALUE
                    controls?.seekTo((position(state) + SKIP_MS).coerceAtMost(end))
                } else {
                    key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
                }
            MediaAction.SEEK -> if (state.allows(PlaybackState.ACTION_SEEK_TO)) controls?.seekTo(command.positionMs.coerceAtLeast(0))
            MediaAction.EXTRA -> state?.customActions?.find { it.action == command.extra }?.let { controls?.sendCustomAction(it, null) }
        }
    }

    private fun key(code: Int) {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun PlaybackState?.allows(action: Long) = this != null && actions and action != 0L

    private companion object {
        const val SKIP_MS = 10_000L
    }
}
