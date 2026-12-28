package io.github.nabikendo.synand

import android.content.Context
import androidx.annotation.StringRes

private lateinit var words: Context

/** Precisa rodar antes do primeiro texto; [SynandApp] chama ao nascer. */
internal fun startTexts(context: Context) {
    words = context.applicationContext
}

/** O texto no idioma do aparelho, também fora das telas (serviços, avisos e respostas ao outro aparelho). */
fun tr(@StringRes id: Int, vararg args: Any?): String =
    if (args.isEmpty()) words.getString(id) else words.getString(id, *args)
