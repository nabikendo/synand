package io.github.nabikendo.synand

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.LookSchedule
import synand.core.LookSlot
import synand.core.Message
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalTime
import kotlin.math.roundToInt

/** O que está escolhido: [version] muda a cada imagem nova, para a tela saber que precisa ler o arquivo de novo. */
data class LookState(val on: Boolean, val schedule: LookSchedule, val slot: LookSlot, val version: Int)

/**
 * Papel de parede do dia e da noite, trocados no horário. O Synand acompanha com o tema claro ou escuro; o tema do
 * Android continua sendo do Android. As imagens são guardadas no app, porque ele não pode ler o papel de parede atual.
 */
class LookController(private val context: Context, private val preferences: Preferences, private val events: (String) -> Unit) {
    private val prefs = context.getSharedPreferences("look", Context.MODE_PRIVATE)
    private val worker = CoroutineScope(Dispatchers.IO.limitedParallelism(1))
    private val status = MutableStateFlow(load())
    val state: StateFlow<LookState> = status

    fun file(slot: LookSlot) = File(context.filesDir, "look-${slot.name.lowercase()}.jpg")

    /** Já há uma imagem para o dia e outra para a noite. */
    val isReady: Boolean get() = LookSlot.entries.all { file(it).exists() }

    /** Guarda a imagem escolhida, reduzida. Devolve false se não der para ler. */
    suspend fun setImage(slot: LookSlot, uri: Uri): Boolean = withContext(worker.coroutineContext) {
        val jpeg = runCatching { shrink(uri) }.onFailure { Log.w(TAG, "Imagem não lida", it) }.getOrNull() ?: return@withContext false
        store(slot, jpeg)
        changed()
        true
    }

    fun setSchedule(schedule: LookSchedule) {
        prefs.edit { putInt("day", schedule.dayStart).putInt("night", schedule.nightStart) }
        status.value = load()
        refresh()
    }

    fun setOn(on: Boolean) {
        prefs.edit { putBoolean("on", on && isReady).remove("applied") }
        status.value = load()
        refresh()
    }

    /** Confere o horário, troca o que precisar e marca a próxima troca. */
    fun refresh() {
        worker.launch { apply() }
    }

    /** O visual daqui, para mandar aos outros aparelhos. */
    suspend fun message(): Message.Look? = withContext(worker.coroutineContext) {
        if (!isReady) return@withContext null
        Message.Look(status.value.schedule, file(LookSlot.DAY).readBytes(), file(LookSlot.NIGHT).readBytes())
    }

    /** Outro aparelho mandou o dele. */
    fun onPeer(look: Message.Look, peerName: String) {
        if (!preferences.lookSync.value) return
        worker.launch {
            if (listOf(look.day, look.night).any { !isPicture(it) }) return@launch
            store(LookSlot.DAY, look.day)
            store(LookSlot.NIGHT, look.night)
            prefs.edit { putInt("day", look.schedule.dayStart).putInt("night", look.schedule.nightStart).putBoolean("on", true) }
            changed()
            events(context.getString(R.string.look_received, peerName))
        }
    }

    private fun changed() {
        prefs.edit { putInt("version", prefs.getInt("version", 0) + 1).remove("applied") }
        status.value = load()
        apply()
    }

    private fun load(): LookState {
        val schedule = LookSchedule.of(prefs.getInt("day", -1), prefs.getInt("night", -1)) ?: LookSchedule.DEFAULT
        return LookState(prefs.getBoolean("on", false), schedule, schedule.slotAt(now()), prefs.getInt("version", 0))
    }

    private fun now() = LocalTime.now().let { it.hour * 60 + it.minute }

    private fun apply() {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val alarm = PendingIntent.getBroadcast(context, 0, Intent(context, LookReceiver::class.java).setAction(LookReceiver.CHANGE), PendingIntent.FLAG_IMMUTABLE)
        val state = load()
        status.value = state
        if (!state.on) {
            alarms.cancel(alarm)
            return
        }
        if (prefs.getString("applied", null) != state.slot.name) {
            val wallpapers = WallpaperManager.getInstance(context)
            val done = runCatching {
                file(state.slot).inputStream().use {
                    wallpapers.setStream(it, null, true, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
                }
            }.onFailure { Log.w(TAG, "Papel de parede não trocado", it) }.isSuccess
            if (done) prefs.edit { putString("applied", state.slot.name) }
        }
        // Pode atrasar alguns minutos: hora exata pediria outra permissão, só para uma imagem.
        val minutes = state.schedule.minutesToChange(now())
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + minutes * 60_000L, alarm)
    }

    private fun store(slot: LookSlot, jpeg: ByteArray) {
        val target = file(slot)
        val temporary = File(target.path + ".tmp")
        temporary.writeBytes(jpeg)
        check(temporary.renameTo(target)) { "Não foi possível guardar a imagem" }
    }

    private fun shrink(uri: Uri): ByteArray {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = MAX_SIDE / maxOf(info.size.width, info.size.height)
            if (scale < 1) {
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
        for (quality in intArrayOf(88, 75, 60, 45)) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= MAX_BYTES) return out.toByteArray()
        }
        error("Imagem grande demais")
    }

    /** O arquivo veio de outro aparelho: só entra se for uma imagem de tamanho razoável. */
    private fun isPicture(jpeg: ByteArray): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        return bounds.outWidth in 1..MAX_SIDE.toInt() && bounds.outHeight in 1..MAX_SIDE.toInt()
    }

    private companion object {
        const val TAG = "Synand"
        const val MAX_SIDE = 2_600f
        const val MAX_BYTES = 2_500_000
    }
}

/** Hora de trocar, aparelho ligado de novo ou relógio mudado. */
class LookReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        context.graph.look.refresh()
        // O Android esquece os alarmes ao reiniciar e ao atualizar o app.
        if (intent.action != CHANGE) {
            io.github.nabikendo.synand.next.NextScheduler.arm(context)
            context.graph.nextHost.rearmAlarms()
        }
    }

    companion object {
        const val CHANGE = "io.github.nabikendo.synand.LOOK"
        private val ACTIONS = setOf(
            CHANGE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}
