package io.github.nabikendo.synand.ui

import android.Manifest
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import io.github.nabikendo.synand.net.localAddresses
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.DeniedException
import synand.core.Endpoint
import synand.core.PairingCode
import java.io.IOException
import java.util.concurrent.Executors

/** Mostra o QR Code. A senha contida nele deixa de valer assim que a pessoa sai desta tela. */
@Composable
fun ShowCodeScreen(onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val window = LocalActivity.current?.window
    val code = remember {
        val addresses = localAddresses()
        if (addresses.isEmpty()) {
            null
        } else {
            val token = graph.pairingTokens.issue()
            PairingCode(graph.deviceName(), addresses, graph.server.port, graph.identity.fingerprint, token).toUri()
        }
    }
    DisposableEffect(Unit) {
        // Impede que o código vaze numa captura de tela enquanto está valendo.
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            graph.pairingTokens.revoke()
        }
    }
    PairingPage(R.string.show_code, if (code == null) R.string.no_wifi else R.string.show_code_help, onBack) {
        if (code != null) {
            Image(
                remember(code) { qrBitmap(code).asImageBitmap() },
                stringResource(R.string.qr_code),
                Modifier.sizeIn(maxWidth = 320.dp, maxHeight = 320.dp).fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.large),
                filterQuality = FilterQuality.None,
            )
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

@Composable
fun ScanScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var allowed by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var pairing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

    val message = problem ?: when {
        pairing -> R.string.pairing
        allowed -> R.string.scan_help
        else -> R.string.camera_needed
    }
    PairingPage(R.string.scan_code, message, onBack) {
        when {
            problem != null -> Button({ problem = null }) { Text(stringResource(R.string.retry)) }
            pairing -> CircularProgressIndicator()
            allowed -> CodeCamera { code ->
                pairing = true
                scope.launch {
                    problem = pair(context.graph, code)
                    pairing = false
                }
            }
            else -> Button({ ask.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.allow)) }
        }
    }
}

/** Devolve null se deu certo, ou a mensagem de erro. */
private suspend fun pair(graph: Graph, code: PairingCode): Int? = withContext(Dispatchers.IO) {
    if (code.fingerprint == graph.identity.fingerprint) return@withContext R.string.pair_self
    try {
        val link = graph.client.connect(
            code.hosts.map { Endpoint(it, code.port) }, code.fingerprint, graph.server.port, code.token,
        )
        link.close()
        graph.peers.save(link.peer)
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
        Modifier.sizeIn(maxWidth = 360.dp, maxHeight = 360.dp).fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.large),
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
    Scaffold { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(message), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                content()
                TextButton(onBack) { Text(stringResource(R.string.back)) }
            }
        }
    }
}
