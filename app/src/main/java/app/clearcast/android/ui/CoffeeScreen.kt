package app.clearcast.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Words
import com.mudita.mmd.components.text.TextMMD

/** Where every tip goes (the author, Nov 28: "add a buy me a coffee link in the apps too"). The website forwards it to his
 *  Ko-fi page, so the address can change in one place. */
const val COFFEE_URL = "https://www.slowpixels.com/coffee"

/**
 * Settings › About › Buy me a coffee: one plain line, the address as a QR code to scan with another phone, and the
 * address in plain words. Nothing here can be tapped: people who pressed the Open here it once had were surprised to
 * land in a web browser. Nothing asks for a tip anywhere else in the app.
 */
@Composable
fun CoffeeScreen(nav: Nav) {
    Column(Modifier.fillMaxSize()) {
        Bar(Words.of(R.string.settings_buy_coffee), nav)
        PagedColumn(Modifier.fillMaxSize(), scrollBar = false) {
            item { Note(Words.of(R.string.settings_coffee_note),
                Modifier.padding(top = 12.dp)) }
            item {
                Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    QrCode(COFFEE_URL, 225.dp)
                    TextMMD(Words.of(R.string.settings_coffee_scan), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 12.dp))
                    // Plain words to type elsewhere, never a link.
                    TextMMD("slowpixels.com/coffee", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/**
 * [text] as a QR code, pure black and white on whole pixels, so the E Ink panel's dithering leaves it sharp: each module
 * is the same whole number of pixels, at most [size] across, with the quiet zone the scanner needs around it.
 */
@Composable
fun QrCode(text: String, size: androidx.compose.ui.unit.Dp) {
    val matrix = remember(text) {
        com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 2, com.google.zxing.EncodeHintType.ERROR_CORRECTION to
                com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M))
    }
    val bitmap = remember(matrix) {
        val w = matrix.width
        android.graphics.Bitmap.createBitmap(w, w, android.graphics.Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until w) for (x in 0 until w) setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }.asImageBitmap()
    }
    val density = LocalDensity.current
    // A whole number of pixels per module: scaled by anything else, some modules come out a pixel wider than others.
    val px = with(density) { size.toPx() }
    val module = (px / matrix.width).toInt().coerceAtLeast(1)
    val side = with(density) { (module * matrix.width).toDp() }
    Box(Modifier.size(side).semantics { contentDescription = Words.of(R.string.settings_qr_description, text) }) {
        Image(bitmap, contentDescription = null, filterQuality = FilterQuality.None, modifier = Modifier.size(side))
    }
}
