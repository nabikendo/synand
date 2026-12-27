package io.github.nabikendo.synand

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class AppStyle { EXPRESSIVE, GLASS }

/** Qualidade da imagem que este aparelho pede ao assistir. */
enum class PictureQuality { SHARP, LIGHT }

/** Escolhas feitas nas Configurações do app. */
class Preferences(context: Context) {
    private val prefs = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)
    private val styleState = MutableStateFlow(prefs.getEnum("style", AppStyle.EXPRESSIVE))
    private val qualityState = MutableStateFlow(prefs.getEnum("quality", PictureQuality.SHARP))

    val style: StateFlow<AppStyle> = styleState
    val quality: StateFlow<PictureQuality> = qualityState

    fun setStyle(value: AppStyle) {
        prefs.edit { putString("style", value.name) }
        styleState.value = value
    }

    fun setQuality(value: PictureQuality) {
        prefs.edit { putString("quality", value.name) }
        qualityState.value = value
    }

    private inline fun <reified T : Enum<T>> SharedPreferences.getEnum(key: String, default: T): T =
        enumValues<T>().find { it.name == getString(key, null) } ?: default
}
