package io.github.nabikendo.synand.ui

import android.Manifest
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nabikendo.synand.net.Cable
import synand.core.DirectNetwork
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import io.github.nabikendo.synand.Graph
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.shareText
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.net.NfcPairing
import io.github.nabikendo.synand.net.localAddresses
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.DeniedException
import synand.core.Endpoint
import synand.core.PairingCode
import java.io.IOException
import java.util.concurrent.Executors

/** Endereço que o Android dá ao dono da rede no Wi-Fi Direct. */
private const val DIRECT_OWNER = "192.168.49.1"

/** Mostra o QR Code. A senha contida nele vale uma vez só e expira em poucos minutos. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ShowCodeScreen(onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val window = LocalActivity.current?.window
    val token = remember { graph.pairingTokens.issue() }
    val scope = rememberCoroutineScope()
    val cable by graph.cable.state.collectAsStateWithLifecycle()
    var network by remember { mutableStateOf<DirectNetwork?>(null) }
    var directProblem by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    val onCable = cable is Cable.State.Connected
    val code = remember(network, onCable) {
        val hosts = buildList {
            addAll(localAddresses())
            if (network != null) add(DIRECT_OWNER)
            // Pelo cabo, quem lê já sabe o caminho: o endereço só completa o código.
            if (isEmpty() && onCable) add("127.0.0.1")
        }.distinct()
        if (hosts.isEmpty()) null else PairingCode(graph.deviceName(), hosts, graph.server.port, graph.identity.fingerprint, token, direct = network).toUri()
    }
    val startDirect = rememberDirectAccess {
        starting = true
        scope.launch {
            network = graph.direct.host()
            directProblem = network == null
            starting = false
        }
    }
    DisposableEffect(Unit) {
        // Impede que o código vaze numa captura de tela enquanto está valendo.
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            // O código compartilhado precisa continuar valendo até expirar (poucos minutos,
            // uma vez só); revogar ao sair mataria o link que a pessoa acabou de mandar.
        }
    }
    // Encostar os dois vale o mesmo que ler o QR Code.
    DisposableEffect(code) {
        NfcPairing.shown = code
        onDispose { NfcPairing.shown = null }
    }
    val help = when {
        network != null -> R.string.direct_code_help
        directProblem -> R.string.direct_failed
        code == null -> R.string.no_wifi
        else -> R.string.show_code_help
    }
    PairingPage(R.string.show_code, help, onBack) {
        if (code != null) {
            Image(
                remember(code) { qrBitmap(code).asImageBitmap() },
                stringResource(R.string.qr_code),
                Modifier.sizeIn(maxWidth = 320.dp, maxHeight = 320.dp).fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.extraLargeIncreased),
                filterQuality = FilterQuality.None,
            )
            TouchHint()
            val context = LocalContext.current
            FilledTonalButton(
                { shareText(context, tr(R.string.share_code), tr(R.string.share_code_text, code)) },
                ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.share_code)) }
            Text(
                stringResource(R.string.share_code_help),
                Modifier.widthIn(max = 480.dp).padding(horizontal = 8.dp),
                MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        if (starting) {
            ContainedLoadingIndicator()
        } else if (network == null && graph.direct.supported) {
            FilledTonalButton(startDirect, ButtonDefaults.shapes()) { Text(stringResource(R.string.direct_use)) }
        }
    }
}

private fun qrBitmap(text: String): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix.get(i % matrix.width, i / matrix.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ScanScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var allowed by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var pairing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    // Código com rede direta, à espera da permissão de aparelhos por perto.
    var waiting by remember { mutableStateOf<PairingCode?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

    fun start(code: PairingCode) {
        waiting = null
        pairing = true
        scope.launch {
            problem = pair(context.graph, code)
            pairing = false
        }
    }
    fun found(code: PairingCode) {
        if (code.direct != null && context.graph.direct.supported && !context.graph.direct.allowed) waiting = code else start(code)
    }
    val activity = LocalActivity.current
    val ready = problem == null && waiting == null && !pairing
    LifecycleResumeEffect(ready) {
        if (ready && activity != null) NfcPairing.startReading(activity, ::found)
        onPauseOrDispose { activity?.let(NfcPairing::stopReading) }
    }
    val joinWaiting = rememberDirectAccess { waiting?.let(::start) }

    val message = problem ?: when {
        waiting != null -> R.string.direct_permission
        pairing -> R.string.pairing
        allowed -> R.string.scan_help
        else -> R.string.camera_needed
    }
    PairingPage(R.string.scan_code, message, onBack) {
        when {
            problem != null -> MainButton(R.string.retry, { problem = null })
            waiting != null -> MainButton(R.string.allow, joinWaiting)
            pairing -> ContainedLoadingIndicator()
            allowed -> CodeCamera(::found)
            else -> MainButton(R.string.allow, { ask.launch(Manifest.permission.CAMERA) })
        }
        if (ready) TouchHint()
    }
}

/** Só aparece com a NFC ligada: sem ela, encostar não faz nada. */
@Composable
private fun TouchHint() {
    val activity = LocalActivity.current ?: return
    if (NfcPairing.isOn(activity)) {
        Text(
            stringResource(R.string.nfc_hint), Modifier.widthIn(max = 480.dp).padding(horizontal = 8.dp),
            MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        )
    }
}

/** Devolve null se deu certo, ou a mensagem de erro. */
internal suspend fun pair(graph: Graph, code: PairingCode): Int? = withContext(Dispatchers.IO) {
    if (code.fingerprint == graph.identity.fingerprint) return@withContext R.string.pair_self
    if (code.guest) {
        // Convidado não pareia: abre direto a tela de só ver com a senha temporária.
        val host = code.hosts.firstOrNull() ?: return@withContext R.string.pair_unreachable
        withContext(Dispatchers.Main) {
            val context = graph.appContext()
            context.startActivity(
                io.github.nabikendo.synand.viewer.ViewerActivity.guestIntent(
                    context, code.fingerprint, host, code.port, code.token, code.name,
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return@withContext null
    }
    var owner: String? = null
    try {
        val cable = graph.cable.endpointOf(code.fingerprint)
        // Entrar na rede direta demora: só se não houver cabo.
        if (cable == null && code.direct != null) owner = withContext(Dispatchers.Main) { graph.direct.join(code.direct!!) }
        val hosts = (listOfNotNull(owner) + code.hosts).distinct()
        val link = graph.client.connect(
            listOfNotNull(cable) + hosts.map { Endpoint(it, code.port) }, code.fingerprint, graph.server.port, code.token,
        )
        link.close()
        graph.peers.save(link.peer)
        code.direct?.let { graph.direct.saveNetwork(code.fingerprint, it) }
        owner?.let { graph.direct.remember(code.fingerprint, it) }
        graph.justPaired.emit(link.peer)
        null
    } catch (_: DeniedException) {
        R.string.pair_expired
    } catch (_: IOException) {
        R.string.pair_unreachable
    }
}

@Composable
private fun CodeCamera(onCode: (PairingCode) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val controller = remember { codeController(context, onCode) }
    DisposableEffect(owner) {
        controller.bindToLifecycle(owner)
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
        }
    }
    AndroidView(
        { PreviewView(it).apply { this.controller = controller } },
        Modifier.sizeIn(maxWidth = 360.dp, maxHeight = 360.dp).fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.extraLargeIncreased),
    )
}

private fun codeController(context: Context, onCode: (PairingCode) -> Unit): LifecycleCameraController {
    val controller = LifecycleCameraController(context)
    controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
    controller.setEnabledUseCases(LifecycleCameraController.IMAGE_ANALYSIS)
    val executor = Executors.newSingleThreadExecutor()
    var found = false
    controller.setImageAnalysisAnalyzer(executor, ImageAnalysis.Analyzer { image ->
        val code = image.use(::readCode)
        if (code != null) {
            context.mainExecutor.execute {
                if (!found) {
                    found = true
                    executor.shutdown()
                    controller.clearImageAnalysisAnalyzer()
                    onCode(code)
                }
            }
        }
    })
    return controller
}

private fun readCode(image: ImageProxy): PairingCode? {
    val plane = image.planes[0]
    val bytes = ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
    // A última linha pode vir mais curta que as outras; descartá-la evita ler fora do limite.
    val rows = minOf(image.height, bytes.size / plane.rowStride)
    val source = PlanarYUVLuminanceSource(bytes, plane.rowStride, rows, 0, 0, image.width, rows, false)
    return try {
        PairingCode.parse(QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text)
    } catch (_: ReaderException) {
        null
    }
}

@Composable
private fun PairingPage(title: Int, message: Int, onBack: () -> Unit, content: @Composable () -> Unit) {
    Page(stringResource(title), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            verticalArrangement = Arrangement.spacedBy(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(message),
                Modifier.widthIn(max = 480.dp).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            content()
        }
    }
}

/** Código de convidado: quem ler vê esta tela por 15 minutos, sem tocar e sem parear. */
@Composable
fun GuestCodeScreen(onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val window = LocalActivity.current?.window
    var revoked by remember { mutableStateOf(false) }
    val code = remember {
        val addresses = localAddresses()
        if (addresses.isEmpty()) {
            null
        } else {
            val token = graph.guestTokens.issue()
            PairingCode(graph.deviceName(), addresses, graph.server.port, graph.identity.fingerprint, token, guest = true).toUri()
        }
    }
    DisposableEffect(Unit) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    PairingPage(R.string.guest_code, if (code == null) R.string.no_wifi else R.string.guest_help, onBack) {
        if (code != null && !revoked) {
            Image(
                remember(code) { qrBitmap(code).asImageBitmap() },
                stringResource(R.string.qr_code),
                Modifier.sizeIn(maxWidth = 320.dp, maxHeight = 320.dp).fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.extraLargeIncreased),
                filterQuality = FilterQuality.None,
            )
            Text(
                stringResource(
                    R.string.guest_expires,
                    java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
                        .format(java.util.Date(graph.guestTokens.expiresAtMs)),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            val context = LocalContext.current
            FilledTonalButton(
                { shareText(context, tr(R.string.share_code), tr(R.string.share_code_text, code)) },
                ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.share_code)) }
            MainButton(R.string.guest_revoke, {
                graph.guestTokens.revoke()
                graph.host.stopGuest()
                revoked = true
                onBack()
            })
        }
    }
}
