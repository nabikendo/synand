package io.github.nabikendo.synand

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import synand.core.EcoMode
import synand.core.SessionAction

enum class AppStyle { EXPRESSIVE, GLASS }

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
}
