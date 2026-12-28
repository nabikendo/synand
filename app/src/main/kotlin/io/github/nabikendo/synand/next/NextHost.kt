package io.github.nabikendo.synand.next

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.ConsumerIrManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.appVersion
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.host.ControlService
import io.github.nabikendo.synand.host.installedApps
import io.github.nabikendo.synand.host.isAppVisible
import io.github.nabikendo.synand.host.launchIntent
import io.github.nabikendo.synand.host.setMusicVolume
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import synand.core.Message
import synand.core.RemoteButton
import java.lang.ref.WeakReference
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Executor, no aparelho controlado, dos recursos novos que chegam como [Message.Feature]
 * (só de quem anuncia Caps.NEXT). Quem coordena chama [handle] para cada Feature recebida
 * de um aparelho pareado e não convidado; a resposta, quando há, sai pelo `reply` recebido.
 *
 * Protocolo desta frente (kind / a / b / text):
 * - "help" a=1 ligar, a=0 calar; b=segundos de som (0 = 60); text=quem pede / recado. (34)
 * - "alarm" a=1 marcar, a=0 cancelar; b=hora em ms desde a época; text=rótulo. (54)
 * - "task" a=ação (ver constantes TASK_*); b=valor; text=parâmetro (pacote, número, URL). (42)
 * - "timer-end" a=1 agendar, a=0 cancelar, a=2 agora; b=minutos até bloquear/encerrar. (17)
 * - "ir" text="marca:botão" ou "nec:0x........" ou "custom:nome"; a=portadora Hz (0 = padrão). (67)
 * - "ir-learn" text="nome\nportadora:dur, dur, ..." guarda um código colado à mão. (67)
 * - "wifi-qr" text="ssid\nsenha\nWPA|WEP|nopass\noculta 0/1"; vazio usa a rede atual sem senha.
 *   A resposta só confirma: o payload (com a senha) nunca volta para quem pediu. (66)
 * - "barcode" text=código lido no outro aparelho; a=formato (livre). (71)
 * - "brightness-ambient" a=1 ligar, a=0 desligar; b=deslocamento em % (-50..50). (86)
 * - "airplane-sync" / "battery-saver-sync" a=1 ligar, a=0 desligar (melhor esforço). (175)
 * - "location-report" só com o opt-in de localização deste aparelho responde rede
 *   (SSID, IPs, operadora, modelo) e, com permissão, a localização; sem opt-in,
 *   responde só que está desligado, sem dado nenhum. (51)
 * - "update-check" a=0 consultar, a=1 consultar manual, a=2 agendar de madrugada,
 *   a=3 baixar/instalar se houver oferta e tela na frente. (23/133)
 * - "smart-home" descobre SSDP + mDNS e responde a lista, só com o opt-in local
 *   NextPrefs "home_discovery_opt_in" ligado (desligado por padrão). (55)
 * - "second-screen" a=1 mostrar text na tela secundária, a=0 fechar. (25)
 * - "kiosk" a=1 prender, a=0 soltar; text="pacote" ou "pacote|hash", onde hash é o
 *   SHA-256 (hex, 64 caracteres) do PIN com sal — PIN puro nunca trafega nem é
 *   guardado; aqui só o hash fica em NextPrefs "kiosk_pin_hash". text vazio prende
 *   o próprio Synand. Pacote inexistente ou sem tela inicial: falha honesta. (28)
 *
 * Pedidos sensíveis ("help" ligando, "ir", "task") têm limite de 1 a cada 3 s por
 * kind; acima disso a resposta é de falha e nada é executado. Calar a ajuda
 * ("help" a=0) nunca é barrado.
 *
 * Respostas usam kind com sufixo "-result" (ou "-ack"), a=ação, b=1 sucesso / 0 falha e
 * text com o detalhe em pt-BR, pronto para mostrar. Limites do fio: text até 8000
 * caracteres e data até 2 MiB (ver Wire.MAX_FEATURE_BYTES).
 *
 * Permissões novas que o coordenador precisa declarar (este arquivo não mexe no manifesto):
 * ACCESS_FINE_LOCATION ou ACCESS_COARSE_LOCATION (só para 51, opt-in), TRANSMIT_IR
 * (67, sem ela o transmit lança SecurityException), USE_FULL_SCREEN_INTENT é opcional
 * (34 mostra a notificação em tela cheia quando o Android permite). Infravermelho, sensor
 * de luz, lanterna e descoberta na rede local não pedem permissão nova: INTERNET,
 * O alarme usa setAlarmClock, que não exige SCHEDULE_EXACT_ALARM: não declarar.
 * ACCESS_WIFI_STATE e CHANGE_WIFI_MULTICAST_STATE já estão declaradas.
 */
class NextHost(
    context: Context,
    /** Mostra o QR Code do Wi-Fi na tela deste aparelho; recebe o payload WIFI:... pronto. */
    private val onShowWifiQr: (String) -> Unit = {},
    /** Código de barras lido no outro aparelho, para a tela mostrar/usar. */
    private val onBarcode: (value: String, format: Long) -> Unit = { _, _ -> },
    /** O temporizador acabou: quem coordena encerra a sessão; aqui a tela já bloqueia. */
    private val onTimerEnd: () -> Unit = {},
    /** Localização só sai se isto devolver true (opt-in da pessoa neste aparelho). */
    private val locationOptIn: () -> Boolean = { false },
) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Tela na frente, quando houver: segunda tela e quiosque precisam de uma Activity. */
    private var activityRef = WeakReference<Activity>(null)
    fun attachActivity(activity: Activity?) {
        activityRef = WeakReference(activity)
    }

    private var helpRingtone: Ringtone? = null
    private var timerEndAtMs = 0L
    private var ambient: AmbientBrightness? = null
    private var presentation: Presentation? = null
    private var torchOn = false

    /** Último pedido aceito por kind sensível (elapsedRealtime), para o limite de 1/3 s. */
    private val lastSensitiveAtMs = mutableMapOf<String, Long>()

    init {
        // Acompanha a lanterna mesmo quando outra pessoa a liga pelo painel do Android.
        runCatching {
            context.getSystemService(CameraManager::class.java)
                .registerTorchCallback(object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        torchOn = enabled
                    }
                }, main)
        }
    }

    /** Devolve true se o kind era desta frente. Pode ser chamado de qualquer thread. */
    fun handle(feature: Message.Feature, reply: (Message) -> Unit): Boolean {
        if (feature.kind in RATE_LIMITED_KINDS && !(feature.kind == "help" && feature.a == 0L)) {
            val now = SystemClock.elapsedRealtime()
            val allowed = synchronized(lastSensitiveAtMs) {
                val last = lastSensitiveAtMs[feature.kind] ?: 0L
                if (now - last < RATE_LIMIT_MS) false
                else {
                    lastSensitiveAtMs[feature.kind] = now
                    true
                }
            }
            if (!allowed) {
                reply(result(feature.kind, feature.a, false, tr(R.string.muitos_pedidos_seguidos_espere_alguns_segund)))
                return true
            }
        }
        when (feature.kind) {
            "help" -> main.post { help(feature, reply) }
            "alarm" -> main.post { alarm(feature, reply) }
            "task" -> main.post { task(feature, reply) }
            "timer-end" -> main.post { timerEnd(feature, reply) }
            "ir" -> io.launch { ir(feature, reply) }
            "ir-learn" -> main.post { irLearn(feature, reply) }
            "wifi-qr" -> main.post { wifiQr(feature, reply) }
            "barcode" -> main.post { barcode(feature, reply) }
            "brightness-ambient" -> main.post { brightnessAmbient(feature, reply) }
            "airplane-sync" -> main.post { airplaneSync(feature, reply) }
            "battery-saver-sync" -> main.post { batterySaverSync(feature, reply) }
            "location-report" -> io.launch { locationReport(feature, reply) }
            "update-check" -> main.post { updateCheck(feature, reply) }
            "smart-home" -> io.launch { smartHome(feature, reply) }
            "second-screen" -> main.post { secondScreen(feature, reply) }
            "kiosk" -> main.post { kiosk(feature, reply) }
            "app-list" -> io.launch {
                val apps = installedApps(context).joinToString("\n") { "${it.packageName}|${it.label}" }
                reply(Message.Feature("app-list-result", 0, 1, apps.take(7_900).substringBeforeLast('\n', apps)))
            }
            else -> return false
        }
        return true
    }

    /** Para som, sensor e segunda tela. Chamar quando a sessão acabar. */
    fun stopAll() {
        main.post {
            stopHelp()
            ambient?.stop()
            ambient = null
            presentation?.dismiss()
            presentation = null
        }
    }

    // ------------------------------------------------------------------ 34: ajuda

    private fun help(feature: Message.Feature, reply: (Message) -> Unit) {
        if (feature.a == 0L) {
            stopHelp()
            reply(result("help", 0, true, tr(R.string.pedido_de_ajuda_calado)))
            return
        }
        val seconds = (if (feature.b > 0) feature.b else 60).coerceIn(5, 300)
        val text = feature.text.ifBlank { tr(R.string.alguem_da_casa_esta_pedindo_ajuda) }
        stopHelp()
        val vibrator = context.getSystemService(Vibrator::class.java)
        vibrator?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 600, 250, 600, 250, 900), 0),
        )
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            helpRingtone = RingtoneManager.getRingtone(context, uri)?.apply {
                isLooping = true
                play()
            }
        }
        notify(
            HELP_ID, tr(R.string.pedido_de_ajuda), text, high = true,
            fullScreen = true,
        )
        main.removeCallbacksAndMessages(HELP_TOKEN)
        main.postAtTime(
            { stopHelp() }, HELP_TOKEN,
            SystemClock.uptimeMillis() + seconds * 1000,
        )
        reply(result("help", 1, true, tr(R.string.tocando_por_segundos, seconds)))
    }

    fun stopHelp() {
        main.removeCallbacksAndMessages(HELP_TOKEN)
        helpRingtone?.stop()
        helpRingtone = null
        context.getSystemService(Vibrator::class.java)?.cancel()
        context.getSystemService(NotificationManager::class.java).cancel(HELP_ID)
    }

    // ------------------------------------------------------------------ 54: alarme

    private fun alarm(feature: Message.Feature, reply: (Message) -> Unit) {
        val label = feature.text.ifBlank { tr(R.string.alarme_do_synand) }
        if (feature.a == 0L) {
            alarms().forEach { (atMs, name) -> context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(atMs, name)) }
            NextPrefs.putStringSet(context, ALARMS, emptySet())
            reply(result("alarm", 0, true, tr(R.string.alarmes_cancelados)))
            return
        }
        if (feature.b <= System.currentTimeMillis()) {
            reply(result("alarm", 1, false, tr(R.string.a_hora_do_alarme_ja_passou)))
            return
        }
        NextPrefs.putStringSet(context, ALARMS, NextPrefs.getStringSet(context, ALARMS) + "${feature.b}|$label")
        val failure = runCatching { arm(feature.b, label) }.exceptionOrNull()
        reply(
            if (failure == null) result("alarm", 1, true, tr(R.string.alarme_marcado, label))
            else result("alarm", 1, false, tr(R.string.o_android_recusou_o_alarme, failure.message)),
        )
    }

    private fun alarms() = NextPrefs.getStringSet(context, ALARMS).mapNotNull { line ->
        line.substringBefore('|').toLongOrNull()?.let { it to line.substringAfter('|') }
    }

    /** O Android esquece os alarmes ao reiniciar. Os que já passaram saem da lista. */
    fun rearmAlarms() {
        val coming = alarms().filter { it.first > System.currentTimeMillis() }
        NextPrefs.putStringSet(context, ALARMS, coming.map { "${it.first}|${it.second}" }.toSet())
        coming.forEach { (atMs, label) -> runCatching { arm(atMs, label) } }
    }

    private fun arm(atMs: Long, label: String) {
        val show = PendingIntent.getActivity(
            context, ALARM_REQUEST, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        context.getSystemService(AlarmManager::class.java)
            .setAlarmClock(AlarmManager.AlarmClockInfo(atMs, show), alarmIntent(atMs, label))
    }

    /** Um por horário e nome, para um alarme novo não apagar o anterior. */
    private fun alarmIntent(atMs: Long, label: String): PendingIntent = PendingIntent.getBroadcast(
        context, "$atMs|$label".hashCode(),
        Intent(context, NextAlarmReceiver::class.java).putExtra(EXTRA_ALARM_LABEL, label),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // ------------------------------------------------------------------ 42: tarefas

    private fun task(feature: Message.Feature, reply: (Message) -> Unit) {
        val action = feature.a
        val (ok, detail) = when (action) {
            TASK_OPEN_APP -> {
                val app = findApp(feature.text)
                val intent = app?.let { launchIntent(context, it.packageName) }
                if (intent == null) false to tr(R.string.app_nao_encontrado, feature.text)
                else openScreen(intent, tr(R.string.abrindo, app.label))
            }
            TASK_TORCH -> setTorch(feature.b)
            TASK_RING -> {
                ringAlarm(context, feature.text.ifBlank { tr(R.string.procurando_este_aparelho) })
                true to tr(R.string.tocando)
            }
            TASK_VIBRATE -> {
                val ms = (if (feature.b > 0) feature.b else 800).coerceIn(50, 10_000)
                context.getSystemService(Vibrator::class.java)
                    ?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                true to tr(R.string.vibrando_por_ms, ms)
            }
            TASK_VOLUME -> {
                setMusicVolume(context, feature.b.toInt().coerceIn(0, 100))
                true to tr(R.string.volume_em, feature.b.coerceIn(0, 100))
            }
            TASK_BRIGHTNESS -> {
                val percent = feature.b.toInt().coerceIn(1, 100)
                val control = ControlService.current.value
                when {
                    control != null -> {
                        control.brightness(percent)
                        true to tr(R.string.brilho_em_ate_o_fim_da, percent)
                    }
                    Settings.System.canWrite(context) -> {
                        Settings.System.putInt(
                            context.contentResolver, Settings.System.SCREEN_BRIGHTNESS,
                            (percent * 255 / 100).coerceIn(1, 255),
                        )
                        true to tr(R.string.brilho_do_aparelho_em, percent)
                    }
                    else -> false to tr(R.string.sem_acessibilidade_nem_permissao_de_brilho)
                }
            }
            TASK_OPEN_URL -> {
                val url = feature.text
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    false to tr(R.string.so_abro_enderecos_http_https)
                } else {
                    openScreen(
                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        tr(R.string.abrindo_o_endereco),
                    )
                }
            }
            // Discar e mandar SMS abrem o app certo já preenchido: app comum não liga
            // nem envia SMS sozinho sem permissões sensíveis, e a pessoa confirma.
            TASK_DIAL -> openScreen(
                Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:${feature.text.filter { it.isDigit() || it == '+' }}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                tr(R.string.abrindo_o_discador),
            )
            TASK_SMS -> {
                val number = feature.text.substringBefore('|')
                val body = feature.text.substringAfter('|', "")
                openScreen(
                    Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:$number"))
                        .putExtra("sms_body", body)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    tr(R.string.abrindo_as_mensagens),
                )
            }
            TASK_MEDIA_PLAY_PAUSE -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            TASK_MEDIA_NEXT -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            TASK_MEDIA_PREVIOUS -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            TASK_HOME -> press(RemoteButton.HOME)
            TASK_BACK -> press(RemoteButton.BACK)
            TASK_RECENTS -> press(RemoteButton.RECENTS)
            TASK_NOTIFICATIONS -> press(RemoteButton.NOTIFICATIONS)
            TASK_LOCK -> {
                val control = ControlService.current.value
                if (control == null) false to tr(R.string.acessibilidade_do_synand_desligada_neste_apa)
                else {
                    control.lock()
                    true to tr(R.string.tela_bloqueada)
                }
            }
            TASK_OPEN_SETTINGS -> {
                // Só telas de ajustes conhecidas: nada de intent arbitrário vindo da rede.
                val settingsAction = SETTINGS_ACTIONS[feature.text]
                if (settingsAction == null) false to tr(R.string.tela_de_ajustes_desconhecida, feature.text)
                else openScreen(
                    Intent(settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    tr(R.string.abrindo_ajustes),
                )
            }
            TASK_VOLUME_UP, TASK_VOLUME_DOWN -> {
                val step = if (action == TASK_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                context.getSystemService(AudioManager::class.java)
                    .adjustStreamVolume(AudioManager.STREAM_MUSIC, step, AudioManager.FLAG_SHOW_UI)
                true to tr(R.string.volume_ajustado)
            }
            else -> false to tr(R.string.tarefa_desconhecida, action)
        }
        reply(result("task", action, ok, detail))
    }

    private fun press(button: RemoteButton): Pair<Boolean, String> {
        val control = ControlService.current.value
            ?: return false to tr(R.string.acessibilidade_do_synand_desligada_neste_apa)
        control.press(button)
        return true to tr(R.string.feito)
    }

    private fun mediaKey(keyCode: Int): Pair<Boolean, String> {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return true to tr(R.string.tecla_de_midia_enviada)
    }

    /** b: 1 liga, 0 desliga, -1 alterna. */
    private fun setTorch(b: Long): Pair<Boolean, String> {
        val cameras = context.getSystemService(CameraManager::class.java)
        val flashId = runCatching {
            cameras.cameraIdList.firstOrNull { id ->
                cameras.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull() ?: return false to tr(R.string.este_aparelho_nao_tem_lanterna)
        val want = when (b) {
            1L -> true
            0L -> false
            else -> !torchOn
        }
        return runCatching {
            cameras.setTorchMode(flashId, want)
            torchOn = want
            true to if (want) tr(R.string.lanterna_ligada) else tr(R.string.lanterna_desligada)
        }.getOrElse { false to tr(R.string.a_lanterna_esta_ocupada_pela_camera) }
    }

    /**
     * Abre uma tela mesmo com o Synand em segundo plano quando dá: o serviço de
     * Acessibilidade pode; sem ele, só com o app visível — senão vira notificação
     * tocável, que é o limite honesto do Android para app comum.
     */
    /** [done] só quando a tela abriu mesmo; sem poder abrir, fica um aviso, e a resposta diz isso. */
    private fun openScreen(intent: Intent, done: String): Pair<Boolean, String> {
        val control = ControlService.current.value
        val opener = control ?: context.takeIf { isAppVisible() }
        if (opener != null) {
            return if (runCatching { opener.startActivity(intent) }.isSuccess) true to done
            else false to tr(R.string.nenhum_app_daqui_abre_isso)
        }
        notify(TASK_ID, "Synand", tr(R.string.toque_para_continuar_a_tarefa_pedida), high = true, openIntent = intent)
        return true to tr(R.string.deixei_um_aviso_la_falta_alguem)
    }

    /** O nome do pacote ou o nome que aparece embaixo do ícone. */
    private fun findApp(name: String): synand.core.AppEntry? {
        val apps = installedApps(context)
        val wanted = VoiceCommands.normalize(name)
        return apps.firstOrNull { it.packageName == name }
            ?: apps.firstOrNull { VoiceCommands.normalize(it.label) == wanted }
            ?: apps.firstOrNull { wanted.length > 2 && wanted in VoiceCommands.normalize(it.label) }
    }

    // ------------------------------------------------------------------ 17: temporizador

    private fun timerEnd(feature: Message.Feature, reply: (Message) -> Unit) {
        when (feature.a) {
            0L -> {
                timerEndAtMs = 0
                main.removeCallbacksAndMessages(TIMER_TOKEN)
                reply(result("timer-end", 0, true, tr(R.string.temporizador_cancelado)))
            }
            2L -> {
                fireTimerEnd(lock = feature.b != 1L, reply)
            }
            else -> {
                val minutes = feature.b.coerceIn(1, 24 * 60)
                timerEndAtMs = System.currentTimeMillis() + minutes * 60_000
                main.removeCallbacksAndMessages(TIMER_TOKEN)
                // O processo precisa estar vivo na hora (com a Acessibilidade ligada o
                // Android o mantém); sem isso não há como bloquear a tela à distância.
                main.postAtTime(
                    { fireTimerEnd(lock = true, reply) }, TIMER_TOKEN,
                    SystemClock.uptimeMillis() + minutes * 60_000,
                )
                reply(result("timer-end", 1, true, tr(R.string.em_min_a_tela_bloqueia_e, minutes)))
            }
        }
    }

    private fun fireTimerEnd(lock: Boolean, reply: (Message) -> Unit) {
        timerEndAtMs = 0
        val locked = lock && ControlService.current.value?.also { it.lock() } != null
        if (lock) notify(TIMER_ID, tr(R.string.tempo_encerrado), tr(R.string.o_tempo_combinado_acabou), high = true)
        // A resposta sai antes: encerrar a sessão fecha a conexão que a levaria.
        reply(
            result(
                "timer-end", 2, true,
                when {
                    locked -> tr(R.string.tela_bloqueada_e_sessao_encerrada)
                    lock -> tr(R.string.sessao_encerrada_bloquear_pede_a_acessibilid)
                    else -> tr(R.string.sessao_encerrada)
                },
            ),
        )
        main.postDelayed(onTimerEnd, 300)
    }

    // ------------------------------------------------------------------ 67: infravermelho

    private suspend fun ir(feature: Message.Feature, reply: (Message) -> Unit) {
        val manager = context.getSystemService(ConsumerIrManager::class.java)
        if (manager == null || !manager.hasIrEmitter()) {
            reply(result("ir", 0, false, tr(R.string.este_aparelho_nao_tem_emissor_infravermelho)))
            return
        }
        val code = IrCodes.resolve(context, feature.text)
        if (code == null) {
            reply(
                result(
                    "ir", 0, false,
                    tr(R.string.codigo_desconhecido_use_marca_botao_nec, feature.text),
                ),
            )
            return
        }
        val carrier = when {
            feature.a in 20_000..60_000 -> feature.a.toInt()
            else -> code.carrierHz
        }
        // transmit bloqueia pela duração do sinal (dezenas a centenas de ms): fora da principal.
        val sent = runCatching { manager.transmit(carrier, code.pattern) }
        reply(
            result(
                "ir", 1, sent.isSuccess,
                if (sent.isSuccess) tr(R.string.sinal_enviado, feature.text)
                else tr(R.string.o_emissor_recusou, sent.exceptionOrNull()?.message),
            ),
        )
    }

    private fun irLearn(feature: Message.Feature, reply: (Message) -> Unit) {
        // Limite honesto: o Android só expõe emissor (ConsumerIrManager.transmit); quase
        // nenhum celular tem receptor IR nem API para aprender do controle original.
        // O "aprendizado" possível é guardar um padrão colado de uma base de códigos
        // (formato portadora:dur,dur,... em microssegundos) e repeti-lo depois.
        val name = feature.text.substringBefore('\n').trim().lowercase()
        val spec = feature.text.substringAfter('\n', "").trim()
        val parsed = IrCodes.parsePattern(spec)
        if (name.isEmpty() || parsed == null) {
            reply(result("ir-learn", 0, false, tr(R.string.formato_nome_quebra_de_linha_38000)))
            return
        }
        IrCodes.saveCustom(context, name, spec)
        reply(result("ir-learn", 1, true, tr(R.string.codigo_guardado_envie_com_ir_custom, name, name)))
    }

    // ------------------------------------------------------------------ 66: Wi-Fi por QR

    private fun wifiQr(feature: Message.Feature, reply: (Message) -> Unit) {
        val lines = feature.text.lines()
        var ssid = lines.getOrNull(0)?.trim().orEmpty()
        val password = lines.getOrNull(1).orEmpty()
        var security = lines.getOrNull(2)?.trim()?.uppercase().orEmpty()
        val hidden = lines.getOrNull(3)?.trim() == "1"
        if (ssid.isEmpty()) {
            // Sem SSID no pedido, usa o da rede atual. A senha da rede atual o Android
            // não entrega a app nenhum: sem senha no pedido, o QR sai sem senha.
            ssid = currentSsid().orEmpty()
            if (security.isEmpty()) security = if (password.isEmpty()) "nopass" else "WPA"
        }
        if (ssid.isEmpty()) {
            reply(
                result(
                    "wifi-qr", 0, false,
                    tr(R.string.nao_sei_o_nome_da_rede),
                ),
            )
            return
        }
        if (security.isEmpty()) security = if (password.isEmpty()) "nopass" else "WPA"
        val payload = wifiQrPayload(ssid, password, security, hidden)
        onShowWifiQr(payload)
        notify(WIFI_ID, tr(R.string.wi_fi_para_compartilhar), tr(R.string.toque_para_mostrar_o_qr_code, ssid), high = true)
        // A resposta só confirma: payload e senha nunca voltam para quem pediu,
        // nem ficam guardados aqui. O QR aparece na tela deste aparelho.
        reply(result("wifi-qr", 1, true, tr(R.string.o_qr_code_de_esta_no, ssid)))
    }

    @Suppress("DEPRECATION") // connectionInfo é o único caminho síncrono para o SSID atual.
    private fun currentSsid(): String? = runCatching {
        context.getSystemService(WifiManager::class.java).connectionInfo?.ssid
            ?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }.getOrNull()

    // ------------------------------------------------------------------ 71: código de barras

    private fun barcode(feature: Message.Feature, reply: (Message) -> Unit) {
        val value = feature.text.trim()
        if (value.isEmpty()) {
            reply(result("barcode", 0, false, tr(R.string.codigo_vazio)))
            return
        }
        onBarcode(value, feature.a)
        notify(BARCODE_ID, tr(R.string.codigo_lido_2), value.take(120), high = false)
        reply(result("barcode", 1, true, tr(R.string.codigo_recebido)))
    }

    // ------------------------------------------------------------------ 86: brilho ambiente

    private fun brightnessAmbient(feature: Message.Feature, reply: (Message) -> Unit) {
        if (feature.a == 0L) {
            ambient?.stop()
            ambient = null
            ControlService.current.value?.dim(false)
            reply(result("brightness-ambient", 0, true, tr(R.string.brilho_ambiente_desligado)))
            return
        }
        val sensor = context.getSystemService(SensorManager::class.java)
            .getDefaultSensor(Sensor.TYPE_LIGHT)
        if (sensor == null) {
            reply(result("brightness-ambient", 1, false, tr(R.string.este_aparelho_nao_tem_sensor_de)))
            return
        }
        if (ControlService.current.value == null && !Settings.System.canWrite(context)) {
            reply(
                result(
                    "brightness-ambient", 1, false,
                    tr(R.string.sem_acessibilidade_nem_permissao_de_brilho),
                ),
            )
            return
        }
        ambient?.stop()
        ambient = AmbientBrightness(context, feature.b.toInt().coerceIn(-50, 50)).also { it.start() }
        reply(result("brightness-ambient", 1, true, tr(R.string.brilho_seguindo_a_luz_do_ambiente)))
    }

    /** Sensor de luz -> brilho da tela física, com suavização para não ficar piscando. */
    private class AmbientBrightness(
        private val context: Context,
        private val offsetPercent: Int,
    ) : SensorEventListener {
        private val sensors = context.getSystemService(SensorManager::class.java)
        private var smoothedLux = -1f
        private var lastPercent = -1
        private var lastAppliedMs = 0L

        fun start() {
            sensors.getDefaultSensor(Sensor.TYPE_LIGHT)?.let {
                sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }

        fun stop() = sensors.unregisterListener(this)

        override fun onSensorChanged(event: SensorEvent) {
            val lux = event.values.firstOrNull() ?: return
            smoothedLux = if (smoothedLux < 0) lux else smoothedLux * 0.8f + lux * 0.2f
            // Escala logarítmica: 0 lux -> ~15%, 10 -> ~50%, 100 -> ~85%, sol -> 100%.
            val percent = (15 + 35 * log10(smoothedLux + 1.0)).roundToInt()
                .plus(offsetPercent).coerceIn(5, 100)
            val now = SystemClock.uptimeMillis()
            if (kotlin.math.abs(percent - lastPercent) < 3 || now - lastAppliedMs < 1_500) return
            lastPercent = percent
            lastAppliedMs = now
            val control = ControlService.current.value
            if (control != null) {
                control.brightness(percent)
            } else if (Settings.System.canWrite(context)) {
                Settings.System.putInt(
                    context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
                )
                Settings.System.putInt(
                    context.contentResolver, Settings.System.SCREEN_BRIGHTNESS,
                    (percent * 255 / 100).coerceIn(1, 255),
                )
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    // ------------------------------------------------------------------ 175: avião / economia

    private fun airplaneSync(feature: Message.Feature, reply: (Message) -> Unit) {
        val want = feature.a == 1L
        val now = Settings.Global.getInt(
            context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0,
        ) == 1
        if (now == want) {
            reply(result("airplane-sync", feature.a, true, tr(R.string.modo_aviao_ja_esta, if (want) tr(R.string.ligado) else tr(R.string.desligado))))
            return
        }
        // Limite honesto: desde o Android 4.2, app comum não alterna o modo avião
        // (exige WRITE_SECURE_SETTINGS, só de sistema). O que dá: abrir a tela certa
        // e avisar; a pessoa toca uma vez. Fingir que alternou seria mentira — e
        // desligar o rádio derrubaria a própria sessão que pediu.
        val (_, answer) = openScreen(
            Intent(ACTION_AIRPLANE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            tr(R.string.o_android_nao_deixa_um_app),
        )
        reply(result("airplane-sync", feature.a, false, answer))
    }

    private fun batterySaverSync(feature: Message.Feature, reply: (Message) -> Unit) {
        val want = feature.a == 1L
        val power = context.getSystemService(PowerManager::class.java)
        if (power.isPowerSaveMode == want) {
            reply(result("battery-saver-sync", feature.a, true, tr(R.string.economia_de_bateria_ja_esta, if (want) tr(R.string.ligada) else tr(R.string.desligada))))
            return
        }
        // Também não há API pública para ligar a economia de bateria. A parte real:
        // baixar o brilho da tela física agora e abrir a tela do Android para o resto.
        if (want) {
            ControlService.current.value?.brightness(20)
        } else {
            ControlService.current.value?.dim(false)
        }
        val (opened, answer) = openScreen(
            Intent(ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            tr(R.string.o_ajuste_esta_aberto_la_o),
        )
        reply(result("battery-saver-sync", feature.a, opened, answer))
    }

    // ------------------------------------------------------------------ 51: localização / rede

    private suspend fun locationReport(feature: Message.Feature, reply: (Message) -> Unit) {
        // SSID, IPs, operadora e modelo identificam onde o aparelho está: tudo isso
        // só sai com o mesmo opt-in da localização. Sem ele, nem a rede é descrita.
        if (!locationOptIn()) {
            reply(result("location", 0, false, tr(R.string.permitir_onde_esta_esta_desligado_neste)))
            return
        }
        val lines = mutableListOf<String>()
        lines += tr(R.string.aparelho, android.os.Build.MODEL)
        lines += tr(R.string.rede, networkSummary())
        currentSsid()?.let { lines += tr(R.string.wi_fi, it) }
        localAddresses().takeIf { it.isNotEmpty() }?.let { lines += "IP: ${it.joinToString(",")}" }
        runCatching {
            context.getSystemService(TelephonyManager::class.java).networkOperatorName
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { lines += tr(R.string.operadora, it) }

        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        var located = false
        when {
            !fine && !coarse ->
                lines += tr(R.string.lugar_falta_a_permissao_de_localizacao)
            else -> {
                val location = currentLocation()
                if (location == null) {
                    lines += tr(R.string.lugar_indisponivel_agora)
                } else {
                    val at = "${location.latitude},${location.longitude}"
                    located = true
                    lines += tr(R.string.lugar, at)
                    lines += tr(R.string.precisao_de_m_ha_min, location.accuracy.roundToInt(), (System.currentTimeMillis() - location.time) / 60_000)
                }
            }
        }
        reply(Message.Feature("location-result", if (located) 1 else 0, 1, lines.joinToString("\n")))
    }

    private fun networkSummary(): String {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = manager.activeNetwork?.let { manager.getNetworkCapabilities(it) }
            ?: return tr(R.string.sem_rede)
        val kinds = mutableListOf<String>()
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) kinds += tr(R.string.wi_fi_2)
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) kinds += tr(R.string.dados_moveis)
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) kinds += tr(R.string.cabo)
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) kinds += "VPN"
        return kinds.ifEmpty { listOf(tr(R.string.outra)) }.joinToString(" + ")
    }

    private fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .mapNotNull { it.hostAddress?.substringBefore('%') }
            .filter { ':' !in it }
    }.getOrDefault(emptyList())

    /** Última posição conhecida ou uma leitura rápida; nunca fica esperando GPS por minutos. */
    private suspend fun currentLocation(): Location? = withContext(Dispatchers.IO) {
        val manager = context.getSystemService(LocationManager::class.java)
        val providers = listOf(
            LocationManager.FUSED_PROVIDER,
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        ).filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        val lastKnown = providers.mapNotNull { provider ->
            runCatching { @Suppress("MissingPermission") manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
        if (lastKnown != null && System.currentTimeMillis() - lastKnown.time < 5 * 60_000) {
            return@withContext lastKnown
        }
        val provider = providers.firstOrNull() ?: return@withContext lastKnown
        val signal = CancellationSignal()
        val fresh = runCatching {
            val latch = java.util.concurrent.CountDownLatch(1)
            var result: Location? = null
            @Suppress("MissingPermission")
            manager.getCurrentLocation(provider, signal, context.mainExecutor) { location ->
                result = location
                latch.countDown()
            }
            if (!latch.await(8, java.util.concurrent.TimeUnit.SECONDS)) signal.cancel()
            result
        }.getOrNull()
        fresh ?: lastKnown
    }

    // ------------------------------------------------------------------ 23/133: atualização

    private fun updateCheck(feature: Message.Feature, reply: (Message) -> Unit) {
        val updater = context.graph.updater
        when (feature.a) {
            3L -> {
                // Instalar continua pedindo confirmação da pessoa e tela na frente:
                // atualização silenciosa de verdade só para app de sistema/loja.
                val activity = activityRef.get()
                if (activity == null) {
                    notify(
                        UPDATE_ID, tr(R.string.atualizacao_do_synand),
                        tr(R.string.abra_o_synand_para_baixar_e),
                        high = false,
                        openIntent = Intent(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    reply(result("update-check", 3, false, tr(R.string.sem_tela_na_frente_avisei_neste)))
                } else {
                    updater.downloadAndInstall(activity)
                    reply(result("update-check", 3, true, tr(R.string.baixando_a_instalacao_pede_confirmacao_aqui)))
                }
            }
            2L -> {
                // 133: consulta de madrugada. Só a consulta é silenciosa; se houver
                // versão nova, ela espera no cartão para a pessoa decidir de manhã.
                val atMs = if (feature.b > System.currentTimeMillis()) feature.b else nextDawnMs()
                val pending = PendingIntent.getBroadcast(
                    context, UPDATE_ID, Intent(context, NextAlarmReceiver::class.java).setAction(ACTION_UPDATE),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending)
                reply(result("update-check", 2, true, tr(R.string.consulta_marcada_para_as_3_h)))
            }
            else -> {
                updater.check(manual = feature.a == 1L)
                scope.launch {
                    // Espera a consulta terminar (no máximo ~25 s) para responder com fato.
                    var waited = 0
                    while (updater.updates.value.checking && waited < 50) {
                        delay(500)
                        waited++
                    }
                    val state = updater.updates.value
                    val offer = state.offer?.version
                    reply(
                        Message.Feature(
                            "update-result",
                            if (offer != null) 1 else 0,
                            1,
                            when {
                                offer != null -> tr(R.string.tem_a_a_esta_pronta_para, appVersion(context), offer)
                                else -> state.message ?: tr(R.string.ja_esta_na_versao_mais_nova, appVersion(context))
                            },
                        ),
                    )
                }
            }
        }
    }

    /** De madrugada: consulta e, com versão nova, deixa um aviso para a pessoa decidir de manhã. */
    suspend fun checkAtDawn() {
        val updater = context.graph.updater
        updater.check(manual = false)
        withTimeoutOrNull(8_000) { while (updater.updates.value.checking) delay(300) }
        val offer = updater.updates.value.offer ?: return
        notify(UPDATE_ID, "Synand ${offer.version}", tr(R.string.toque_para_ver_as_novidades_e), high = false)
    }

    private fun nextDawnMs(): Long {
        val calendar = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 3)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return calendar.timeInMillis
    }

    // ------------------------------------------------------------------ 55: casa inteligente

    private suspend fun smartHome(feature: Message.Feature, reply: (Message) -> Unit) {
        // Varrer a rede local revela os aparelhos da casa: só com opt-in local,
        // desligado por padrão (a tela para ligar é de outra frente).
        if (!NextPrefs.getBoolean(context, "home_discovery_opt_in", false)) {
            reply(
                result(
                    "smart-home", 0, false,
                    tr(R.string.descoberta_de_casa_inteligente_desligada_nes),
                ),
            )
            return
        }
        val timeoutMs = (if (feature.b > 0) feature.b else 4_000).coerceIn(1_000, 10_000)
        val found = linkedSetOf<String>()
        // SSDP: TVs, lâmpadas, hubs UPnP. Só descoberta — controlar cada marca pede o
        // protocolo dela (Hue, Matter, Tuya...), que não é um padrão único.
        runCatching { ssdpSearch(timeoutMs / 2, found) }
        runCatching { mdnsSearch(timeoutMs / 2, found) }
        val snapshot = synchronized(found) { found.toList() }
        val text = if (snapshot.isEmpty()) {
            tr(R.string.nenhum_aparelho_de_casa_inteligente_responde)
        } else {
            snapshot.joinToString("\n").take(7_000)
        }
        reply(Message.Feature("smart-home-result", snapshot.size.toLong(), 1, text))
    }

    private fun ssdpSearch(timeoutMs: Long, found: MutableSet<String>) {
        val wifi = context.getSystemService(WifiManager::class.java)
        val lock = wifi.createMulticastLock("synand-next-ssdp").apply {
            setReferenceCounted(false)
            acquire()
        }
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs.toInt().coerceAtLeast(500)
                socket.broadcast = true
                val target = InetAddress.getByName("239.255.255.250")
                for (searchTarget in listOf("ssdp:all", "urn:schemas-upnp-org:device:Basic:1")) {
                    val request = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 2\r\n" +
                            "ST: $searchTarget\r\n\r\n"
                        ).toByteArray(Charsets.US_ASCII)
                    repeat(2) { socket.send(DatagramPacket(request, request.size, target, 1900)) }
                }
                val buffer = ByteArray(4096)
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: Exception) {
                        break
                    }
                    val headers = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        .lineSequence()
                        .mapNotNull { line ->
                            val split = line.indexOf(':')
                            if (split <= 0) null
                            else line.substring(0, split).trim().lowercase() to
                                line.substring(split + 1).trim()
                        }
                        .toMap()
                    val host = packet.address.hostAddress.orEmpty()
                    val name = headers["server"]?.take(60).orEmpty()
                    val type = headers["st"]?.take(80).orEmpty()
                    if (host.isNotBlank()) found += "ssdp|$host|$name|$type"
                }
            }
        } finally {
            runCatching { lock.release() }
        }
    }

    private suspend fun mdnsSearch(timeoutMs: Long, found: MutableSet<String>) {
        val nsd = context.getSystemService(NsdManager::class.java)
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        // Tipos que lâmpadas, hubs, caixas de som e TVs costumam anunciar.
        val types = listOf(
            "_hap._tcp", "_matter._tcp", "_googlecast._tcp", "_airplay._tcp",
            "_spotify-connect._tcp", "_hue._tcp", "_http._tcp", "_ipp._tcp",
            "_smb._tcp", "_raop._tcp",
        )
        try {
            for (type in types) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onServiceFound(info: NsdServiceInfo) {
                        synchronized(found) { found += "mdns|${info.serviceName}|$type" }
                    }
                    override fun onServiceLost(info: NsdServiceInfo) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String, error: Int) = Unit
                    override fun onStopDiscoveryFailed(serviceType: String, error: Int) = Unit
                    override fun onDiscoveryStarted(serviceType: String) = Unit
                    override fun onDiscoveryStopped(serviceType: String) = Unit
                }
                listeners += listener
                runCatching {
                    nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, null, context.mainExecutor, listener)
                }
            }
            delay(timeoutMs)
        } finally {
            listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        }
    }

    // ------------------------------------------------------------------ 25: segunda tela

    private fun secondScreen(feature: Message.Feature, reply: (Message) -> Unit) {
        if (feature.a == 0L) {
            presentation?.dismiss()
            presentation = null
            reply(result("second-screen", 0, true, tr(R.string.segunda_tela_fechada)))
            return
        }
        val displays = secondaryDisplays(context)
        val display = displays.firstOrNull()
        if (display == null) {
            reply(
                result(
                    "second-screen", 1, false,
                    tr(R.string.nenhuma_tela_secundaria_hdmi_miracast_ou),
                ),
            )
            return
        }
        // Presentation precisa de uma Activity viva; sem tela na frente o Android
        // recusa a janela. É o limite real da API para app comum.
        val activity = activityRef.get()
        if (activity == null) {
            reply(
                result(
                    "second-screen", 1, false,
                    tr(R.string.ha_tela_secundaria_mas_o_synand, display.name),
                ),
            )
            return
        }
        runCatching {
            presentation?.dismiss()
            presentation = TextPresentation(activity, display, feature.text).also { it.show() }
        }.onSuccess {
            reply(result("second-screen", 1, true, tr(R.string.mostrando_em, display.name)))
        }.onFailure {
            reply(result("second-screen", 1, false, tr(R.string.o_android_recusou_a_segunda_tela, it.message)))
        }
    }

    private class TextPresentation(
        activity: Activity,
        display: Display,
        private val text: String,
    ) : Presentation(activity, display) {
        override fun onCreate(savedInstanceState: android.os.Bundle?) {
            super.onCreate(savedInstanceState)
            setContentView(
                TextView(context).apply {
                    this.text = this@TextPresentation.text.ifBlank { "Synand" }
                    textSize = 40f
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.BLACK)
                    gravity = Gravity.CENTER
                    setPadding(64, 64, 64, 64)
                },
            )
        }
    }

    // ------------------------------------------------------------------ 28: quiosque

    private fun kiosk(feature: Message.Feature, reply: (Message) -> Unit) {
        val activity = activityRef.get()
        if (activity == null) {
            reply(result("kiosk", feature.a, false, tr(R.string.o_synand_precisa_estar_aberto_neste)))
            return
        }
        if (feature.a == 0L) {
            runCatching { activity.stopLockTask() }
            NextPrefs.putString(context, "kiosk_package", "")
            reply(result("kiosk", 0, true, tr(R.string.tela_solta)))
            return
        }
        // A 0.8.0 manda "pacote|hash do PIN"; a fixação de tela do Android não aceita PIN de app, então ele é ignorado.
        val target = feature.text.substringBefore('|').trim().ifBlank { context.packageName }
        if (!PACKAGE_NAME.matches(target)) {
            reply(result("kiosk", 1, false, tr(R.string.nome_de_pacote_invalido, target)))
            return
        }
        val launch = if (target == context.packageName) null else launchIntent(context, target)
        if (target != context.packageName && launch == null) {
            val exists = runCatching { context.packageManager.getPackageInfo(target, 0) }.isSuccess
            reply(
                result(
                    "kiosk", 1, false,
                    if (exists) tr(R.string.o_app_nao_tem_tela_inicial, target)
                    else tr(R.string.app_nao_encontrado_neste_aparelho, target),
                ),
            )
            return
        }
        // É a "fixação de tela" do Android: ele pede confirmação aqui e a pessoa pode sair com os botões.
        val started = runCatching {
            if (launch != null) {
                // O app abre dentro da tarefa do Synand, que é a que fica presa.
                launch.flags = launch.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
                activity.startActivity(launch)
            }
            activity.startLockTask()
        }
        started.onSuccess {
            NextPrefs.putString(context, "kiosk_package", target)
            reply(result("kiosk", 1, true, tr(R.string.pedido_feito_alguem_precisa_confirmar_a)))
        }.onFailure {
            reply(result("kiosk", 1, false, tr(R.string.nao_deu_para_prender, target, it.message)))
        }
    }

    // ------------------------------------------------------------------ utilidades

    private fun result(kind: String, action: Long, ok: Boolean, detail: String): Message =
        Message.Feature("$kind-result", action, if (ok) 1 else 0, detail.take(500))

    private fun notify(
        id: Int,
        title: String,
        text: String,
        high: Boolean,
        openIntent: Intent? = null,
        fullScreen: Boolean = false,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL, tr(R.string.recursos_do_synand),
                if (high) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        val open = PendingIntent.getActivity(
            context, id,
            openIntent ?: Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mirror)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(if (fullScreen) Notification.CATEGORY_ALARM else Notification.CATEGORY_MESSAGE)
        if (fullScreen) builder.addAction(Notification.Action.Builder(null, tr(R.string.parar), stopIntent(context)).build())
        if (fullScreen) {
            // Tela cheia só aparece se o Android permitir (USE_FULL_SCREEN_INTENT e,
            // no Android 14+, app de alarme/ligação). Sem isso, fica a notificação.
            builder.setFullScreenIntent(open, true)
        }
        runCatching { manager.notify(id, builder.build()) }
    }

    companion object {
        const val EXTRA_ALARM_LABEL = "synand_alarm_label"

        const val TASK_OPEN_APP = 1L
        const val TASK_TORCH = 2L
        const val TASK_RING = 3L
        const val TASK_VIBRATE = 4L
        const val TASK_VOLUME = 5L
        const val TASK_BRIGHTNESS = 6L
        const val TASK_OPEN_URL = 7L
        const val TASK_DIAL = 8L
        const val TASK_SMS = 9L
        const val TASK_MEDIA_PLAY_PAUSE = 10L
        const val TASK_MEDIA_NEXT = 11L
        const val TASK_MEDIA_PREVIOUS = 12L
        const val TASK_HOME = 13L
        const val TASK_BACK = 14L
        const val TASK_RECENTS = 15L
        const val TASK_NOTIFICATIONS = 16L
        const val TASK_LOCK = 17L
        const val TASK_OPEN_SETTINGS = 18L
        const val TASK_VOLUME_UP = 19L
        const val TASK_VOLUME_DOWN = 20L

        const val ACTION_STOP = "io.github.nabikendo.synand.STOP_ALARM"
        const val ACTION_UPDATE = "io.github.nabikendo.synand.UPDATE_CHECK"
        private const val ALARMS = "alarms"
        private const val RING_MS = 2 * 60_000L

        private const val CHANNEL = "next"
        private const val HELP_ID = 9101
        private const val TASK_ID = 9102
        private const val TIMER_ID = 9103
        private const val WIFI_ID = 9104
        private const val BARCODE_ID = 9105
        private const val SYNC_ID = 9106
        private const val UPDATE_ID = 9107
        private const val ALARM_REQUEST = 9108
        private const val TIMER_TOKEN = "synand-next-timer"
        private const val RATE_LIMIT_MS = 3_000L
        private val RATE_LIMITED_KINDS = setOf("help", "ir", "task")
        private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*")
        private const val HELP_TOKEN = "synand-next-help"
        private const val MAX_IN_PROCESS_MS = 12L * 60 * 60 * 1000
        private const val ACTION_AIRPLANE_SETTINGS = "android.settings.AIRPLANE_MODE_SETTINGS"
        private const val ACTION_BATTERY_SAVER_SETTINGS = "android.settings.BATTERY_SAVER_SETTINGS"

        private val SETTINGS_ACTIONS = mapOf(
            "wifi" to Settings.ACTION_WIFI_SETTINGS,
            "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "display" to Settings.ACTION_DISPLAY_SETTINGS,
            "sound" to Settings.ACTION_SOUND_SETTINGS,
            "apps" to Settings.ACTION_APPLICATION_SETTINGS,
            "battery" to ACTION_BATTERY_SAVER_SETTINGS,
            "airplane" to ACTION_AIRPLANE_SETTINGS,
            "nfc" to "android.settings.NFC_SETTINGS",
            "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "home" to Settings.ACTION_HOME_SETTINGS,
        )

        private var alarmRingtone: Ringtone? = null
        private var lastRingLabel = ""
        private var lastRingAtMs = 0L

        /** Toca o som de alarme e mostra o aviso. Usado pelo alarme e pela tarefa de tocar. */
        @Synchronized
        fun ringAlarm(context: Context, label: String) {
            // O broadcast e o toque agendado em processo chegam juntos: o segundo
            // toque igual, logo em seguida, é o mesmo alarme — não toca de novo.
            val now = SystemClock.elapsedRealtime()
            if (label == lastRingLabel && now - lastRingAtMs < 5_000) return
            lastRingLabel = label
            lastRingAtMs = now
            val app = context.applicationContext
            runCatching {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                alarmRingtone?.stop()
                // Referência guardada para o toque não morrer com o receiver, e uso
                // de alarme para soar como despertador, não como notificação.
                alarmRingtone = RingtoneManager.getRingtone(app, uri)?.apply {
                    audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    isLooping = true
                    play()
                }
            }
            app.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 250, 500, 750), 0))
            Handler(Looper.getMainLooper()).postDelayed({ if (lastRingAtMs == now) stopAlarm(app) }, RING_MS)
            val manager = app.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, tr(R.string.recursos_do_synand), NotificationManager.IMPORTANCE_HIGH),
            )
            val open = PendingIntent.getActivity(
                app, ALARM_REQUEST,
                Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            runCatching {
                manager.notify(
                    HELP_ID,
                    Notification.Builder(app, CHANNEL)
                        .setSmallIcon(R.drawable.ic_mirror)
                        .setContentTitle("Synand")
                        .setContentText(label)
                        .setContentIntent(open)
                        .setFullScreenIntent(open, true)
                        .setCategory(Notification.CATEGORY_ALARM)
                        .setAutoCancel(true)
                        .setDeleteIntent(stopIntent(app))
                        .addAction(Notification.Action.Builder(null, tr(R.string.parar), stopIntent(app)).build())
                        .build(),
                )
            }
        }

        private fun stopIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, HELP_ID, Intent(context, NextAlarmReceiver::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        @Synchronized
        fun stopAlarm(context: Context) {
            alarmRingtone?.stop()
            alarmRingtone = null
            context.getSystemService(Vibrator::class.java)?.cancel()
            context.getSystemService(NotificationManager::class.java).cancel(HELP_ID)
        }

        /** Telas onde dá para apresentar conteúdo (HDMI, Miracast, monitor USB). */
        fun secondaryDisplays(context: Context): List<Display> =
            context.getSystemService(DisplayManager::class.java)
                .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .filter { it.state != Display.STATE_OFF }
                .toList()

        /** Payload WIFI: que a câmera de qualquer celular entende. */
        fun wifiQrPayload(ssid: String, password: String, security: String, hidden: Boolean): String {
            fun escape(value: String) = value
                .replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
                .replace(":", "\\:").replace("\"", "\\\"")
            val type = when (security.uppercase()) {
                "WEP" -> "WEP"
                "NOPASS", "OPEN", "" -> "nopass"
                else -> "WPA"
            }
            return buildString {
                append("WIFI:T:").append(type)
                append(";S:").append(escape(ssid)).append(';')
                if (type != "nopass" && password.isNotEmpty()) {
                    append("P:").append(escape(password)).append(';')
                }
                if (hidden) append("H:true;")
                append(';')
            }
        }

        /** QR Code do payload, para a tela mostrar. ZXing já é dependência do app. */
        fun qrBitmap(payload: String, sizePx: Int = 720): Bitmap {
            val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
            return bitmap
        }

        /** Este aparelho tem emissor infravermelho? */
        fun hasIrEmitter(context: Context): Boolean =
            context.getSystemService(ConsumerIrManager::class.java)?.hasIrEmitter() == true

        /** Este aparelho tem sensor de luz para o brilho ambiente? */
        fun hasLightSensor(context: Context): Boolean =
            context.getSystemService(SensorManager::class.java)
                .getDefaultSensor(Sensor.TYPE_LIGHT) != null
    }
}

/**
 * Receptor do alarme, declarado no manifesto com exported=false: o PendingIntent
 * do setAlarmClock aponta para cá e toca mesmo com o app fechado.
 */
class NextAlarmReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            NextHost.ACTION_STOP -> {
                NextHost.stopAlarm(context)
                context.graph.nextHost.stopHelp()
            }
            NextHost.ACTION_UPDATE -> {
                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                    try {
                        context.graph.nextHost.checkAtDawn()
                    } finally {
                        pending.finish()
                    }
                }
            }
            else -> NextHost.ringAlarm(context, intent.getStringExtra(NextHost.EXTRA_ALARM_LABEL) ?: tr(R.string.alarme_do_synand))
        }
    }
}

/** Códigos infravermelhos comuns e o formato de padrão guardado à mão. */
object IrCodes {
    class Code(val carrierHz: Int, val pattern: IntArray)

    /**
     * Resolve "marca:botão", "nec:0x........", "samsung:0x........", "sony:0x..."
     * ou "custom:nome" (guardado por [saveCustom]).
     */
    fun resolve(context: Context, spec: String): Code? {
        val clean = spec.trim().lowercase()
        val brand = clean.substringBefore(':', "")
        val button = clean.substringAfter(':', "")
        return when (brand) {
            "custom" -> loadCustom(context, button)?.let { parsePattern(it) }
            "nec" -> button.removePrefix("0x").toLongOrNull(16)?.let { nec(it.toInt()) }
            "samsung" -> button.removePrefix("0x").toLongOrNull(16)?.let { samsung(it.toInt()) }
            "sony" -> button.removePrefix("0x").toIntOrNull(16)?.let { sony(it) }
            else -> TABLE[clean]?.invoke()
        }
    }

    /** Guarda um padrão colado de uma base de códigos: "38000:9000,4500,560,...". */
    fun saveCustom(context: Context, name: String, spec: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("ir:$name", spec).apply()
    }

    fun customNames(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.keys
            .filter { it.startsWith("ir:") }.map { it.removePrefix("ir:") }.sorted()

    private fun loadCustom(context: Context, name: String): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("ir:$name", null)

    /** Lê "portadora:dur,dur,..." (microssegundos, começando aceso). */
    fun parsePattern(spec: String): Code? {
        val carrier = spec.substringBefore(':', "").trim().toIntOrNull()
            ?.takeIf { it in 20_000..60_000 } ?: return null
        val durations = spec.substringAfter(':', "")
            .split(',', ' ', ';')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 100..200_000 }
        if (durations.size < 4 || durations.size > 1024) return null
        return Code(carrier, durations.toIntArray())
    }

    /** NEC de 32 bits (LG, TCL, Philco e muitos genéricos): 38 kHz. */
    fun nec(frame: Int): Code = Code(38_000, framePattern(frame, leaderMark = 9_000, leaderSpace = 4_500))

    /** Samsung: igual ao NEC, mas o líder é 4,5 ms / 4,5 ms. */
    fun samsung(frame: Int): Code = Code(38_000, framePattern(frame, leaderMark = 4_500, leaderSpace = 4_500))

    private fun framePattern(frame: Int, leaderMark: Int, leaderSpace: Int): IntArray {
        val pattern = mutableListOf(leaderMark, leaderSpace)
        // Do bit mais significativo ao menos, como as bases publicam o quadro.
        for (bit in 31 downTo 0) {
            pattern += 560
            pattern += if ((frame ushr bit) and 1 == 1) 1_690 else 560
        }
        pattern += 560
        return pattern.toIntArray()
    }

    /** Sony SIRC de 12 bits: 40 kHz, repetido 3 vezes como o controle faz. */
    fun sony(code12: Int): Code {
        val frame = mutableListOf(2_400, 600)
        for (bit in 0 until 12) {
            frame += if ((code12 ushr bit) and 1 == 1) 1_200 else 600
            frame += 600
        }
        val pattern = mutableListOf<Int>()
        repeat(3) { index ->
            if (index > 0) pattern += 30_000
            pattern += frame
        }
        return Code(40_000, pattern.toIntArray())
    }

    /**
     * Botões comuns das marcas mais vendidas no Brasil. Ar-condicionado fica de fora
     * de propósito: ele manda o estado inteiro (temperatura, modo, vento) num quadro
     * longo e diferente por marca/modelo — um "power" genérico quase nunca funciona.
     * Para AC, guarde o padrão do modelo com ir-learn. Códigos de TV variam por
     * linha; se um não responder, o caminho é nec:0x........ da base do modelo.
     */
    private val TABLE: Map<String, () -> Code> = mapOf(
        // Samsung (quadros publicados nas bases LIRC/Flipper).
        "samsung-tv:power" to { samsung(0xE0E040BF.toInt()) },
        "samsung-tv:volume-up" to { samsung(0xE0E0E01F.toInt()) },
        "samsung-tv:volume-down" to { samsung(0xE0E0D02F.toInt()) },
        "samsung-tv:mute" to { samsung(0xE0E0F00F.toInt()) },
        "samsung-tv:channel-up" to { samsung(0xE0E048B7.toInt()) },
        "samsung-tv:channel-down" to { samsung(0xE0E008F7.toInt()) },
        "samsung-tv:source" to { samsung(0xE0E0807F.toInt()) },
        "samsung-tv:menu" to { samsung(0xE0E058A7.toInt()) },
        // LG (NEC).
        "lg-tv:power" to { nec(0x20DF10EF) },
        "lg-tv:volume-up" to { nec(0x20DF40BF) },
        "lg-tv:volume-down" to { nec(0x20DFC03F) },
        "lg-tv:mute" to { nec(0x20DF906F) },
        "lg-tv:channel-up" to { nec(0x20DF00FF) },
        "lg-tv:channel-down" to { nec(0x20DF807F) },
        "lg-tv:source" to { nec(0x20DFD02F) },
        "lg-tv:menu" to { nec(0x20DFC23D) },
        // Sony (SIRC 12 bits: comando + endereço da TV).
        "sony-tv:power" to { sony(0xA90) },
        "sony-tv:volume-up" to { sony(0x490) },
        "sony-tv:volume-down" to { sony(0xC90) },
        "sony-tv:mute" to { sony(0x290) },
        "sony-tv:channel-up" to { sony(0x090) },
        "sony-tv:channel-down" to { sony(0x890) },
    )

    /** Nomes "marca:botão" prontos, para a tela montar os botões. */
    val knownButtons: List<String> get() = TABLE.keys.sorted()

    private const val PREFS = "next-host"
}
