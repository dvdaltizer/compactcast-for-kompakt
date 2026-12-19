package app.clearcast.android.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.edit.CloudTranscribe
import app.clearcast.android.edit.Gemini
import app.clearcast.android.edit.WorkService
import app.clearcast.android.model.SetupQr
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Scan setup QR (1.0.46): the Groq and Gemini keys from the code slowpixels.com/setup draws on a computer's screen,
 * so nothing long is typed on E Ink. The camera is asked for here only, when the listener opens this screen, and
 * stops when they leave it. The code is read on the phone (ZXing, no Google services), and neither it nor the keys
 * are ever logged; the keys are checked, then kept sealed like typed ones. Pasting each key still works as before.
 */
@Composable
fun ScanSetupScreen(nav: Nav) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var allowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var message by remember { mutableStateOf(AIM) }
    // While the keys are checked, further frames are ignored; a code that isn't ours is said once, not every frame.
    var checking by remember { mutableStateOf(false) }
    var lastOther by remember { mutableStateOf<String?>(null) }
    // A code that was turned down isn't checked again while it's still in view: it was re-read every quarter second,
    // asking Groq and Google each time and redrawing the panel twice a cycle (review 2.2). A key a service refused
    // waits for a different code; one that couldn't be checked (no connection) is tried again after 10 s.
    var failedCode by remember { mutableStateOf<String?>(null) }
    var failedUntil by remember { mutableStateOf(0L) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        allowed = ok
        if (!ok) message = Words.of(R.string.settings_scan_camera_needed)
    }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

    fun found(text: String) {
        if (checking) return
        if (text == failedCode && System.currentTimeMillis() < failedUntil) return
        val keys = SetupQr.parse(text)
        if (keys == null) {
            if (text != lastOther) { lastOther = text; message = Words.of(R.string.settings_scan_not_ours) }
            return
        }
        checking = true
        message = Words.of(R.string.settings_scan_checking)
        scope.launch {
            val groq = keys.groq?.let { k -> withContext(Dispatchers.IO) { runCatching { CloudTranscribe.checkKey(k) } } }
            val gemini = keys.gemini?.let { k -> withContext(Dispatchers.IO) { runCatching { Gemini.loadModels(k) } } }
            val groqOk = groq?.isSuccess == true
            val geminiOk = gemini?.isSuccess == true
            if (groqOk || geminiOk) ClearcastApp.settings.update { v ->
                v.copy(
                    groqKey = if (groqOk) keys.groq!! else v.groqKey,
                    transcriber = if (groqOk) "groq" else v.transcriber,
                    geminiKey = if (geminiOk) keys.gemini!! else v.geminiKey,
                    editor = if (geminiOk) "gemini" else v.editor,
                )
            }
            if (groqOk) WorkService.restartIfOnDevice()
            val saved = listOfNotNull(if (groqOk) "Groq" else null, if (geminiOk) "Gemini" else null)
            val failed = listOfNotNull(
                groq?.exceptionOrNull()?.let { problem("Groq", it) },
                gemini?.exceptionOrNull()?.let { problem("Gemini", it) },
            )
            // With its full stop, as the message below wants it; the banner leaves a lone sentence's off.
            val savedText = when (saved.size) {
                2 -> Words.of(R.string.settings_scan_both_saved)
                1 -> Words.of(R.string.settings_key_saved, saved[0])
                else -> null
            }
            if (failed.isEmpty()) {
                Feedback.show(savedText ?: Words.of(R.string.settings_scan_keys_saved))
                nav.back()
            } else {
                // Stay, so the code can be scanned again once it's fixed; what did work is kept.
                message = (listOfNotNull(savedText) + failed).joinToString(" ")
                val offline = listOfNotNull(groq?.exceptionOrNull(), gemini?.exceptionOrNull()).all {
                    it is java.net.UnknownHostException || it is java.net.ConnectException || it is java.net.SocketTimeoutException
                }
                failedCode = text
                failedUntil = if (offline) System.currentTimeMillis() + 10_000 else Long.MAX_VALUE
                checking = false
                lastOther = null
            }
        }
    }

    val view = remember {
        PreviewView(context).apply {
            // Compatible mode draws through a TextureView, which can be shown in grey for the panel (as in Kamera Plus).
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            setBackgroundColor(android.graphics.Color.WHITE)
            greyForInk(this)
        }
    }
    val worker = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { worker.shutdown() } }
    DisposableEffect(allowed) {
        var provider: ProcessCameraProvider? = null
        // Left before the camera was ready: it mustn't start then, bound to the app with nothing to show it (review 2.2).
        var disposed = false
        if (allowed) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (disposed) return@addListener
                val p = runCatching { future.get() }.getOrNull()
                if (p == null) { message = Words.of(R.string.settings_scan_camera_unavailable); return@addListener }
                provider = p
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(android.util.Size(640, 480),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                val main = ContextCompat.getMainExecutor(context)
                analysis.setAnalyzer(worker, SetupScanner { text -> main.execute { found(text) } })
                runCatching {
                    p.unbindAll()
                    p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }.onFailure { message = Words.of(R.string.settings_scan_camera_failed) }
            }, ContextCompat.getMainExecutor(context))
        }
        onDispose { disposed = true; provider?.unbindAll() }
    }

    Column(Modifier.fillMaxSize()) {
        Bar(Words.of(R.string.settings_scan_setup_qr), nav)
        Note(message)
        // Clipped: the camera's picture is drawn larger than its box (filled to the centre) and would cover the words.
        if (allowed) Box(Modifier.fillMaxWidth().padding(horizontal = Space.Margin).aspectRatio(1f).clipToBounds()
            .semantics { contentDescription = Words.of(R.string.settings_scan_camera_description) }) {
            AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        }
        Note(Words.of(R.string.settings_scan_where))
    }
}

private val AIM: String get() = Words.of(R.string.settings_scan_aim)

/** A short, plain reason a key wasn't saved. No key text is ever part of it. */
private fun problem(service: String, e: Throwable): String = when (e) {
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
        Words.of(R.string.settings_scan_no_connection, service)
    else -> Words.of(R.string.settings_scan_refused, service)
}

/**
 * The live picture in grey, stretched so a dim screen reaches black and white: the panel shows a camera's raw,
 * low-contrast picture as dark mush (Kamera Plus's Viewfinder, with its fixed levels).
 */
private fun greyForInk(view: PreviewView) {
    val low = 12f
    val a = 255f / (215f - low)
    val off = -a * low
    val r = 0.299f * a
    val g = 0.587f * a
    val b = 0.114f * a
    val paint = Paint().apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            r, g, b, 0f, off,
            r, g, b, 0f, off,
            r, g, b, 0f, off,
            0f, 0f, 0f, 1f, 0f,
        )))
    }
    view.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
        override fun onChildViewAdded(parent: View?, child: View?) { (child as? TextureView)?.setLayerPaint(paint) }
        override fun onChildViewRemoved(parent: View?, child: View?) {}
    })
}

/** QR codes in the camera's small analysis frames, read from the brightness plane a few times a second (Kamera Plus's). */
private class SetupScanner(private val found: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val reader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))) }
    private var last = 0L

    override fun analyze(image: ImageProxy) { image.use { scan(it) } }

    private fun scan(it: ImageProxy) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - last < 250) return
        last = now
        val plane = it.planes[0]
        val stride = plane.rowStride
        val bytes = ByteArray(stride * it.height)
        val buffer = plane.buffer
        buffer.rewind()
        buffer.get(bytes, 0, minOf(bytes.size, buffer.remaining()))
        val text = try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(bytes, stride, it.height, 0, 0, it.width, it.height, false))))
                .text?.takeIf { t -> t.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
        if (text != null) found(text)
    }
}
