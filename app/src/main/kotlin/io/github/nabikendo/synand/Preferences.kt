package io.github.nabikendo.synand

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import synand.core.EcoMode
import synand.core.SessionAction

enum class AppStyle { EXPRESSIVE, GLASS }

/** Claro, escuro ou preto puro (AMOLED). SYSTEM segue o Android e o papel de parede por horário. */
enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }

/** Tamanho do texto dentro do app, por cima do tamanho que o Android já usa. */
enum class TextSize(val scale: Float) { NORMAL(1f), LARGE(1.15f), XLARGE(1.3f) }

/** Qualidade da imagem que este aparelho pede ao assistir. AUTO ajusta sozinho conforme a rede. */
enum class PictureQuality { SHARP, LIGHT, AUTO }

/** Escolhas feitas nas Configurações do app. */
class Preferences(context: Context) {
    private val prefs = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)
    private val styleState = MutableStateFlow(prefs.getEnum("style", AppStyle.EXPRESSIVE))
    private val qualityState = MutableStateFlow(prefs.getEnum("quality", PictureQuality.AUTO))
    private val biometricState = MutableStateFlow(prefs.getBoolean("biometric_lock", false))
    private val clipboardState = MutableStateFlow(prefs.getBoolean("clipboard_sync", false))
    private val soundState = MutableStateFlow(prefs.getBoolean("sound_on", false))
    private val blackoutState = MutableStateFlow(prefs.getBoolean("privacy_blackout", false))

    val style: StateFlow<AppStyle> = styleState
    val quality: StateFlow<PictureQuality> = qualityState

    /** Trava com digital/rosto para abrir o app. Desligada por padrão. */
    val biometricLock: StateFlow<Boolean> = biometricState

    /** Copiar e colar entre aparelhos. Desligado por padrão, por privacidade. */
    val clipboardSync: StateFlow<Boolean> = clipboardState

    /** Pedir o som do outro aparelho ao conectar. */
    val soundOn: StateFlow<Boolean> = soundState

    /** Apagar a tela do aparelho controlado durante a sessão. */
    val privacyBlackout: StateFlow<Boolean> = blackoutState

    private val shareNotificationsState = MutableStateFlow(prefs.getBoolean("share_notifications", false))
    private val peerNotificationsState = MutableStateFlow(prefs.getBoolean("peer_notifications", true))
    private val cursorState = MutableStateFlow(prefs.getBoolean("cursor_there", false))
    private val barState = MutableStateFlow(SessionAction.decodeBar(prefs.getString("session_bar", null)))

    /** Mandar as notificações deste aparelho para quem o controla. Desligado por padrão, por privacidade. */
    val shareNotifications: StateFlow<Boolean> = shareNotificationsState

    /** Mostrar aqui as notificações do aparelho controlado, se ele permitir. */
    val peerNotifications: StateFlow<Boolean> = peerNotificationsState

    /** Desenhar o cursor na tela do aparelho controlado. */
    val cursorThere: StateFlow<Boolean> = cursorState

    /** Botões da barra da sessão, na ordem. */
    val sessionBar: StateFlow<List<SessionAction>> = barState

    private val ecoState = MutableStateFlow(prefs.getEnum("eco", EcoMode.AUTO))

    /** Quando pedir imagem mais leve para poupar bateria. */
    val eco: StateFlow<EcoMode> = ecoState

    private val deviceNameState = MutableStateFlow(prefs.getString("device_name", null).orEmpty())

    /** Nome escolhido no perfil. Vazio: vale o nome que o aparelho tem no Android. */
    val deviceName: StateFlow<String> = deviceNameState

    private val sidebarState = MutableStateFlow(prefs.getBoolean("sidebar", true))

    /** Em telas largas, navegar pela barra lateral em vez das abas no topo. */
    val sidebar: StateFlow<Boolean> = sidebarState

    private val bluetoothState = MutableStateFlow(prefs.getBoolean("bluetooth", false))
    private val focusState = MutableStateFlow(prefs.getBoolean("focus_sync", false))
    private val lookState = MutableStateFlow(prefs.getBoolean("look_sync", false))

    /** Comandos pelo Bluetooth quando o Wi-Fi cair. */
    val bluetooth: StateFlow<Boolean> = bluetoothState

    /** Não Perturbe igual nos aparelhos pareados. */
    val focusSync: StateFlow<Boolean> = focusState

    /** Aceitar o papel de parede que outro aparelho pareado mandar. */
    val lookSync: StateFlow<Boolean> = lookState

    private val themeModeState = MutableStateFlow(prefs.getEnum("theme_mode", ThemeMode.SYSTEM))
    private val highRefreshState = MutableStateFlow(prefs.getBoolean("high_refresh", true))
    private val reduceAnimationsState = MutableStateFlow(prefs.getBoolean("reduce_animations", false))
    private val textSizeState = MutableStateFlow(prefs.getEnum("text_size", TextSize.NORMAL))
    private val highContrastState = MutableStateFlow(prefs.getBoolean("high_contrast", false))
    private val screenPrivacyState = MutableStateFlow(prefs.getBoolean("screen_privacy", false))
    private val hapticsState = MutableStateFlow(prefs.getBoolean("haptics", true))
    private val soundsState = MutableStateFlow(prefs.getBoolean("ui_sounds", false))

    /** Claro, escuro, AMOLED ou o do Android. */
    val themeMode: StateFlow<ThemeMode> = themeModeState

    /** Pedir 90/120 Hz à tela quando o aparelho oferece. A economia de bateria vence. */
    val highRefresh: StateFlow<Boolean> = highRefreshState

    /** Trocar as animações por cortes secos, além do que o Android já pede. */
    val reduceAnimations: StateFlow<Boolean> = reduceAnimationsState

    /** Texto maior dentro do app. */
    val textSize: StateFlow<TextSize> = textSizeState

    /** Contraste alto dentro do app, além do ajuste do Android. */
    val highContrast: StateFlow<Boolean> = highContrastState

    /** Esconder o app das capturas e da lista de recentes. Desligado por padrão. */
    val screenPrivacy: StateFlow<Boolean> = screenPrivacyState

    /** Vibrar ao parear e ao conectar. */
    val haptics: StateFlow<Boolean> = hapticsState

    /** Som curto ao parear e ao conectar. Desligado por padrão. */
    val uiSounds: StateFlow<Boolean> = soundsState

    fun setThemeMode(value: ThemeMode) = save(themeModeState, "theme_mode", value.name, value)
    fun setHighRefresh(value: Boolean) = save(highRefreshState, "high_refresh", value, value)
    fun setReduceAnimations(value: Boolean) = save(reduceAnimationsState, "reduce_animations", value, value)
    fun setTextSize(value: TextSize) = save(textSizeState, "text_size", value.name, value)
    fun setHighContrast(value: Boolean) = save(highContrastState, "high_contrast", value, value)
    fun setScreenPrivacy(value: Boolean) = save(screenPrivacyState, "screen_privacy", value, value)
    fun setHaptics(value: Boolean) = save(hapticsState, "haptics", value, value)
    fun setUiSounds(value: Boolean) = save(soundsState, "ui_sounds", value, value)

    fun setBluetooth(value: Boolean) = save(bluetoothState, "bluetooth", value, value)
    fun setFocusSync(value: Boolean) = save(focusState, "focus_sync", value, value)
    fun setLookSync(value: Boolean) = save(lookState, "look_sync", value, value)
    fun setSidebar(value: Boolean) = save(sidebarState, "sidebar", value, value)
    fun setDeviceName(value: String) = save(deviceNameState, "device_name", value, value)
    fun setEco(value: EcoMode) = save(ecoState, "eco", value.name, value)
    fun setShareNotifications(value: Boolean) = save(shareNotificationsState, "share_notifications", value, value)
    fun setPeerNotifications(value: Boolean) = save(peerNotificationsState, "peer_notifications", value, value)
    fun setCursorThere(value: Boolean) = save(cursorState, "cursor_there", value, value)
    fun setSessionBar(value: List<SessionAction>) = save(barState, "session_bar", SessionAction.encodeBar(value), value)

    fun setStyle(value: AppStyle) = save(styleState, "style", value.name, value)
    fun setQuality(value: PictureQuality) = save(qualityState, "quality", value.name, value)
    fun setBiometricLock(value: Boolean) = save(biometricState, "biometric_lock", value, value)
    fun setClipboardSync(value: Boolean) = save(clipboardState, "clipboard_sync", value, value)
    fun setSoundOn(value: Boolean) = save(soundState, "sound_on", value, value)
    fun setPrivacyBlackout(value: Boolean) = save(blackoutState, "privacy_blackout", value, value)

    /**
     * Os ajustes que podem sair num arquivo de backup: aparência, qualidade, economia,
     * acessibilidade e afins. Identidade, aparelhos pareados e os opt-ins sensíveis
     * (biometria, área de transferência e notificações compartilhadas) ficam de fora,
     * na exportação e na importação.
     */
    fun exportSettings(): Map<String, String> = EXPORT_KEYS.mapNotNull { key ->
        when (val value = prefs.all[key]) {
            null -> null
            else -> key to value.toString()
        }
    }.toMap()

    /** Aplica um backup exportado por [exportSettings]. Devolve quantos ajustes valeram. */
    fun importSettings(settings: Map<String, String>): Int {
        var applied = 0
        for ((key, value) in settings) {
            if (key !in EXPORT_KEYS) continue
            val ok = runCatching {
                when (key) {
                    "style" -> setStyle(enumValueOf<AppStyle>(value))
                    "quality" -> setQuality(enumValueOf<PictureQuality>(value))
                    "eco" -> setEco(enumValueOf<EcoMode>(value))
                    "theme_mode" -> setThemeMode(enumValueOf<ThemeMode>(value))
                    "text_size" -> setTextSize(enumValueOf<TextSize>(value))
                    "device_name" -> setDeviceName(value.take(48))
                    "session_bar" -> setSessionBar(SessionAction.decodeBar(value))
                    "sound_on" -> setSoundOn(value.toBooleanStrict())
                    "privacy_blackout" -> setPrivacyBlackout(value.toBooleanStrict())
                    "peer_notifications" -> setPeerNotifications(value.toBooleanStrict())
                    "cursor_there" -> setCursorThere(value.toBooleanStrict())
                    "sidebar" -> setSidebar(value.toBooleanStrict())
                    "bluetooth" -> setBluetooth(value.toBooleanStrict())
                    "focus_sync" -> setFocusSync(value.toBooleanStrict())
                    "look_sync" -> setLookSync(value.toBooleanStrict())
                    "high_refresh" -> setHighRefresh(value.toBooleanStrict())
                    "reduce_animations" -> setReduceAnimations(value.toBooleanStrict())
                    "high_contrast" -> setHighContrast(value.toBooleanStrict())
                    "screen_privacy" -> setScreenPrivacy(value.toBooleanStrict())
                    "haptics" -> setHaptics(value.toBooleanStrict())
                    "ui_sounds" -> setUiSounds(value.toBooleanStrict())
                    else -> return@runCatching false
                }
                true
            }.getOrDefault(false)
            if (ok) applied++
        }
        return applied
    }

    private fun <T> save(state: MutableStateFlow<T>, key: String, stored: Any, value: T) {
        prefs.edit {
            when (stored) {
                is Boolean -> putBoolean(key, stored)
                else -> putString(key, stored.toString())
            }
        }
        state.value = value
    }

    private inline fun <reified T : Enum<T>> SharedPreferences.getEnum(key: String, default: T): T =
        enumValues<T>().find { it.name == getString(key, null) } ?: default

    private companion object {
        val EXPORT_KEYS = setOf(
            "style", "quality", "eco", "theme_mode", "text_size", "device_name", "session_bar",
            "sound_on", "privacy_blackout", "peer_notifications", "cursor_there", "sidebar",
            "bluetooth", "focus_sync", "look_sync", "high_refresh", "reduce_animations",
            "high_contrast", "screen_privacy", "haptics", "ui_sounds",
        )
    }
}
