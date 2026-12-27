package io.github.nabikendo.synand

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.ReleaseOffer
import synand.core.ReleasePolicy
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** O que a tela precisa saber sobre atualização. [message] só aparece depois de uma busca manual ou de um erro. */
data class UpdateState(
    val offer: ReleaseOffer? = null,
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val progress: Float? = null,
    val message: String? = null,
)

/**
 * Atualização pelo GitHub, como nos outros apps: consulta a Release mais recente no máximo a cada
 * 12 horas, oferece no cartão da tela inicial e, se a pessoa aceitar, baixa o APK, confere tamanho,
 * resumo e assinatura (a mesma do app instalado) e abre o instalador do Android. Nada instala sozinho
 * e qualquer falha vira só uma mensagem, sem travar o app.
 */
class Updater(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val state = MutableStateFlow(UpdateState(offer = cachedOffer()))
    val updates: StateFlow<UpdateState> = state

    val installedVersion: String
        get() = packageInfo(context.packageName)?.versionName.orEmpty()

    /** Consulta automática respeita o intervalo e o "Mais tarde"; a manual, não. */
    fun check(manual: Boolean = false) {
        val current = state.value
        if (current.checking || current.downloading) return
        val now = System.currentTimeMillis()
        if (!manual && !ReleasePolicy.shouldCheck(prefs.getLong(LAST_CHECK, 0), now)) {
            if (current.offer == null) cachedOffer()?.let { state.value = current.copy(offer = it) }
            return
        }
        // Grava antes de ir à rede: sem internet, não fica tentando a cada abertura.
        prefs.edit { putLong(LAST_CHECK, now) }
        state.value = current.copy(checking = true, message = null)
        scope.launch {
            val result: Result<ReleaseOffer?> = try {
                Result.success(withContext(Dispatchers.IO) { fetchLatest() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Não foi possível consultar a atualização", e)
                Result.failure(e)
            }
            state.value = result.fold(
                onSuccess = { offer -> onOffer(offer, manual) },
                onFailure = { error ->
                    // Falha não é "está atualizado": mantém a oferta guardada e só avisa quem pediu a busca.
                    state.value.copy(
                        checking = false,
                        message = if (manual) failureMessage(error) else null,
                    )
                },
            )
        }
    }

    /** "Mais tarde": cala o aviso desta versão por um dia. */
    fun dismiss() {
        val offer = state.value.offer ?: return
        prefs.edit {
            putString(DISMISSED_VERSION, offer.version)
            putLong(DISMISSED_AT, System.currentTimeMillis())
        }
        state.value = state.value.copy(offer = null, message = null)
    }

    /**
     * Baixa o APK da oferta, confere e abre o instalador. Precisa de uma tela na frente, por isso
     * recebe o contexto dela; a permissão de instalar é pedida ao Android na primeira vez.
     */
    fun downloadAndInstall(screen: Context) {
        val offer = state.value.offer ?: return
        if (state.value.downloading || state.value.checking) return
        if (!context.packageManager.canRequestPackageInstalls()) {
            state.value = state.value.copy(message = context.getString(R.string.update_allow_install))
            screen.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null)),
            )
            return
        }
        state.value = state.value.copy(downloading = true, progress = 0f, message = null)
        scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) { download(offer) }
                install(screen, apk)
                state.value = state.value.copy(downloading = false, progress = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Não foi possível baixar a atualização", e)
                state.value = state.value.copy(
                    downloading = false,
                    progress = null,
                    message = e.message ?: context.getString(R.string.update_download_failed),
                )
            }
        }
    }

    private fun onOffer(offer: ReleaseOffer?, manual: Boolean): UpdateState {
        if (offer == null) {
            clearCache()
            return UpdateState(message = if (manual) context.getString(R.string.update_up_to_date) else null)
        }
        cache(offer)
        val dismissed = ReleasePolicy.isDismissed(
            prefs.getString(DISMISSED_VERSION, null),
            prefs.getLong(DISMISSED_AT, 0),
            offer.version,
            System.currentTimeMillis(),
        )
        return UpdateState(offer = if (dismissed && !manual) null else offer)
    }

    private fun fetchLatest(): ReleaseOffer? {
        val connection = open(LATEST_RELEASE_URL)
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw UpdateHttpException(code)
            val json = connection.inputStream.use { it.readBytesLimited(MAX_RESPONSE_BYTES).decodeToString() }
            return ReleasePolicy.parseLatestRelease(json, installedVersion)
        } finally {
            connection.disconnect()
        }
    }

    private fun download(offer: ReleaseOffer): File {
        val folder = File(context.cacheDir, "updates").apply { mkdirs() }
        val temporary = File(folder, "Synand-${offer.version}.apk.tmp")
        val apk = File(folder, "Synand-${offer.version}.apk")
        try {
            val connection = open(offer.apkUrl)
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    throw IOException(context.getString(R.string.update_download_failed))
                }
                // O GitHub redireciona para a rede de entrega dele; qualquer outro destino é recusado.
                if (connection.url.host !in DOWNLOAD_HOSTS) {
                    throw IOException(context.getString(R.string.update_download_failed))
                }
                connection.inputStream.use { input ->
                    temporary.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            copied += read
                            if (copied > offer.apkSize) {
                                throw IOException(context.getString(R.string.update_integrity_failed))
                            }
                            output.write(buffer, 0, read)
                            state.value = state.value.copy(progress = copied.toFloat() / offer.apkSize)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            verify(offer, temporary)
            if (apk.exists()) apk.delete()
            check(temporary.renameTo(apk)) { context.getString(R.string.update_download_failed) }
            return apk
        } catch (e: Exception) {
            temporary.delete()
            throw e
        }
    }

    /** Tamanho, resumo (quando o GitHub informa) e assinatura igual à do app instalado. */
    private fun verify(offer: ReleaseOffer, file: File) {
        if (file.length() != offer.apkSize) throw IOException(context.getString(R.string.update_integrity_failed))
        if (offer.sha256 != null && sha256(file) != offer.sha256) {
            throw IOException(context.getString(R.string.update_integrity_failed))
        }
        val archive = packageInfo(file.path) ?: throw IOException(context.getString(R.string.update_integrity_failed))
        val installed = packageInfo(context.packageName)
        val sameApp = archive.packageName == context.packageName &&
            archive.versionName == offer.version &&
            archive.longVersionCode > (installed?.longVersionCode ?: 0)
        if (!sameApp) throw IOException(context.getString(R.string.update_integrity_failed))
        val allowed = ReleasePolicy.signatureAllowed(
            certificates(installed),
            certificates(archive),
            certificateHistory(archive),
        )
        if (!allowed) throw IOException(context.getString(R.string.update_signature_failed))
    }

    private fun install(screen: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        screen.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Synand/$installedVersion")
        }

    private fun failureMessage(error: Throwable): String = when {
        error is UpdateHttpException && error.code in listOf(403, 429) ->
            context.getString(R.string.update_rate_limited)
        error is UpdateHttpException && error.code >= 500 ->
            context.getString(R.string.update_github_down)
        else -> context.getString(R.string.update_check_failed)
    }

    private fun cachedOffer(): ReleaseOffer? {
        val version = prefs.getString(CACHED_VERSION, null) ?: return null
        if (!ReleasePolicy.isNewerVersion(version, installedVersion)) {
            clearCache()
            return null
        }
        val dismissed = ReleasePolicy.isDismissed(
            prefs.getString(DISMISSED_VERSION, null),
            prefs.getLong(DISMISSED_AT, 0),
            version,
            System.currentTimeMillis(),
        )
        if (dismissed) return null
        return ReleaseOffer(
            version = version,
            notes = prefs.getString(CACHED_NOTES, "").orEmpty(),
            apkUrl = prefs.getString(CACHED_URL, "").orEmpty(),
            apkSize = prefs.getLong(CACHED_SIZE, 0),
            sha256 = prefs.getString(CACHED_SHA256, null),
        ).takeIf { it.apkUrl.isNotEmpty() && it.apkSize > 0 }
    }

    private fun cache(offer: ReleaseOffer) = prefs.edit {
        putString(CACHED_VERSION, offer.version)
        putString(CACHED_NOTES, offer.notes)
        putString(CACHED_URL, offer.apkUrl)
        putLong(CACHED_SIZE, offer.apkSize)
        putString(CACHED_SHA256, offer.sha256)
    }

    private fun clearCache() = prefs.edit {
        remove(CACHED_VERSION)
        remove(CACHED_NOTES)
        remove(CACHED_URL)
        remove(CACHED_SIZE)
        remove(CACHED_SHA256)
    }

    private fun packageInfo(nameOrPath: String): PackageInfo? = try {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        if (nameOrPath.startsWith("/")) {
            context.packageManager.getPackageArchiveInfo(nameOrPath, flags)
        } else {
            context.packageManager.getPackageInfo(nameOrPath, flags)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun certificates(info: PackageInfo?): Set<String> =
        info?.signingInfo?.apkContentsSigners.orEmpty().map { sha256(it.toByteArray()) }.toSet()

    private fun certificateHistory(info: PackageInfo?): Set<String> =
        info?.signingInfo?.signingCertificateHistory.orEmpty().map { sha256(it.toByteArray()) }.toSet()

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class UpdateHttpException(val code: Int) : IOException("HTTP $code")

    private companion object {
        const val TAG = "SynandUpdate"
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/nabikendo/synand/releases/latest"
        const val MAX_RESPONSE_BYTES = 512 * 1024
        val DOWNLOAD_HOSTS = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")

        const val LAST_CHECK = "last_check"
        const val DISMISSED_VERSION = "dismissed_version"
        const val DISMISSED_AT = "dismissed_at"
        const val CACHED_VERSION = "cached_version"
        const val CACHED_NOTES = "cached_notes"
        const val CACHED_URL = "cached_url"
        const val CACHED_SIZE = "cached_size"
        const val CACHED_SHA256 = "cached_sha256"
    }
}

private fun java.io.InputStream.readBytesLimited(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        if (out.size() + read > limit) throw IOException("Resposta grande demais")
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
