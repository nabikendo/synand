package io.github.nabikendo.synand

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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
