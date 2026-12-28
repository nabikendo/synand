package io.github.nabikendo.synand.paper

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.nabikendo.synand.R
import io.github.nabikendo.synand.graph
import io.github.nabikendo.synand.tr
import io.github.nabikendo.synand.ui.LockGate
import io.github.nabikendo.synand.ui.MainButton
import io.github.nabikendo.synand.ui.Page
import io.github.nabikendo.synand.ui.SynandTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import synand.core.Peer
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Fotografa folhas e manda o PDF para o aparelho pareado que pediu. Nada fica guardado aqui. */
class PaperActivity : ComponentActivity() {
    private val scanned by lazy { ScannedPages(this) }
    private val pages = mutableStateListOf<File>()
    private var sending by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val peer = graph.peers.find(intent.getStringExtra(EXTRA_PEER).orEmpty())
        if (peer == null) {
            finish()
            return
        }
        scanned.clear()
        enableEdgeToEdge()
        setContent {
            LaunchedEffect(Unit) {
                graph.inbox.events.collect { android.widget.Toast.makeText(this@PaperActivity, it, android.widget.Toast.LENGTH_LONG).show() }
            }
            SynandTheme { LockGate { PaperScreen(peer) } }
        }
    }

    override fun onDestroy() {
        if (isFinishing) scanned.clear()
        super.onDestroy()
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun PaperScreen(peer: Peer) {
        val transfer by graph.inbox.transfer.collectAsStateWithLifecycle()
        var blackAndWhite by remember { mutableStateOf(true) }
        var allowed by remember { mutableStateOf(checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
        val ask = rememberLauncherForActivityResult(RequestPermission()) { allowed = it }
        LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

        Page(stringResource(R.string.scan_title), stringResource(R.string.scan_for, peer.displayName), onBack = ::finish) { padding ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
                Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally,
            ) {
                when {
                    sending -> {
                        ContainedLoadingIndicator(Modifier.padding(top = 48.dp))
                        val progress = transfer?.takeIf { it.sending && !it.done && it.progress > 0 }?.progress
                        Text(
                            if (progress == null) stringResource(R.string.scan_waiting, peer.displayName) else stringResource(R.string.scan_sending, (progress * 100).toInt()),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    !allowed -> {
                        Text(stringResource(R.string.scan_camera_needed), style = MaterialTheme.typography.bodyLarge)
                        MainButton(R.string.allow, { ask.launch(Manifest.permission.CAMERA) })
                    }
                    else -> {
                        Text(stringResource(R.string.scan_help_pages), style = MaterialTheme.typography.bodyLarge)
                        PaperCamera()
                        if (pages.isNotEmpty()) {
                            Thumbnails()
                            Row(
                                Modifier.fillMaxWidth().toggleable(blackAndWhite, role = Role.Switch) { blackAndWhite = it }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.scan_bw), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                Switch(blackAndWhite, onCheckedChange = null)
                            }
                            MainButton(R.string.scan_send, { send(peer, blackAndWhite) }, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun PaperCamera() {
        val context = LocalContext.current
        val owner = LocalLifecycleOwner.current
        var taking by remember { mutableStateOf(false) }
        // Antes disso, pedir a foto derruba o app.
        var ready by remember { mutableStateOf(false) }
        val controller = remember {
            LifecycleCameraController(context).apply {
                setEnabledUseCases(LifecycleCameraController.IMAGE_CAPTURE)
                imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            }
        }
        LaunchedEffect(controller) {
            controller.initializationFuture.addListener({
                try {
                    // Alguns tablets só têm a câmera da frente.
                    if (!controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) controller.cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
                    controller.bindToLifecycle(owner)
                    ready = true
                } catch (e: IllegalStateException) {
                    Log.w("Synand", "A câmera não abriu", e)
                    tell(R.string.scan_photo_failed)
                }
            }, mainExecutor)
        }
        Box(Modifier.fillMaxWidth().height(420.dp).clip(MaterialTheme.shapes.extraLarge)) {
            AndroidView(
                { PreviewView(it).apply { this.controller = controller; scaleType = PreviewView.ScaleType.FIT_CENTER } },
                Modifier.fillMaxSize(),
            )
        }
        MainButton(
            R.string.scan_take,
            {
                taking = true
                controller.takePicture(mainExecutor, object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        lifecycleScope.launch {
                            val page = withContext(Dispatchers.IO) {
                                runCatching { image.use { scanned.add(it.toBitmap(), it.imageInfo.rotationDegrees) } }.getOrNull()
                            }
                            taking = false
                            if (page != null) pages += page else tell(R.string.scan_photo_failed)
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        Log.w("Synand", "Foto da página não saiu", exception)
                        taking = false
                        tell(R.string.scan_photo_failed)
                    }
                })
            },
            Modifier.fillMaxWidth(),
            enabled = ready && !taking,
        )
    }

    @Composable
    private fun Thumbnails() {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            pages.forEachIndexed { index, file ->
                val picture = remember(file) {
                    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 8 })?.asImageBitmap()
                }
                Box {
                    if (picture != null) {
                        Image(picture, stringResource(R.string.scan_page, index + 1), Modifier.height(132.dp).clip(MaterialTheme.shapes.medium))
                    }
                    FilledTonalIconButton({ pages -= file }, Modifier.align(Alignment.TopEnd)) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.scan_remove, index + 1))
                    }
                }
            }
        }
    }

    private fun send(peer: Peer, blackAndWhite: Boolean) {
        sending = true
        lifecycleScope.launch {
            val name = tr(R.string.digitalizado) + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss")) + ".pdf"
            val pdf = withContext(Dispatchers.IO) { runCatching { scanned.toPdf(pages.toList(), name, blackAndWhite) }.getOrNull() }
            val link = pdf?.let { graph.connectForFile(peer) }
            val sent = when {
                pdf == null -> false.also { tell(R.string.scan_pdf_failed) }
                link == null -> false.also { graph.inbox.events.tryEmit(getString(R.string.ended_unreachable, peer.displayName)) }
                else -> {
                    val ownLink = graph.sessionWith(peer.fingerprint) !== link
                    val done = CompletableDeferred<Boolean>()
                    graph.inbox.sendFile(link, FileProvider.getUriForFile(this@PaperActivity, "$packageName.fileprovider", pdf), done = done::complete)
                    done.await().also { if (ownLink) link.close() }
                }
            }
            // Se não foi, as páginas continuam aqui para tentar de novo.
            if (sent) finish() else sending = false
        }
    }

    private fun tell(message: Int) {
        graph.inbox.events.tryEmit(getString(message))
    }

    companion object {
        private const val EXTRA_PEER = "peer"

        fun intent(context: Context, fingerprint: String): Intent = Intent(context, PaperActivity::class.java).putExtra(EXTRA_PEER, fingerprint)
    }
}
