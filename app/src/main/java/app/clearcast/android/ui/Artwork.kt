package app.clearcast.android.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.clearcast.android.ClearcastApp
import app.clearcast.android.feeds.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Show artwork, fetched once into the cache folder and shown in grey, which
 * is all the E Ink screen can show anyway.
 */
object ArtCache {
    // Measured in bytes, not pictures: a page of My Feed's artwork is nine small ones (1.0.30), the player's is one big one.
    private val memory = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val grey = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

    fun filter() = grey

    /** Already in memory: drawn straight away, rather than an empty square and a second draw a moment later. */
    fun cached(url: String, maxPx: Int): ImageBitmap? = memory.get("$url@$maxPx")

    /** One fetch per picture at a time: two rows asking for the same show's art wrote into one ".part" together (review 1.8). */
    private val fetching = java.util.concurrent.ConcurrentHashMap<String, Any>()

    suspend fun load(url: String, maxPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "$url@$maxPx"
        memory.get(key)?.let { return@withContext it }
        runCatching {
            val name = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
            val file = File(File(ClearcastApp.app.cacheDir, "art").apply { mkdirs() }, name)
            synchronized(fetching.getOrPut(name) { Any() }) {
                if (!file.exists() || file.length() == 0L) {
                    val tmp = File(file.path + ".part")
                    runCatching { tmp.writeBytes(Net.getBytes(url)); if (!tmp.renameTo(file)) tmp.delete() }.onFailure { tmp.delete() }
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxPx) sample *= 2
            // Not a picture (a server's error page answered with 200): fetched again next time, not kept forever.
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                ?: run { file.delete(); null }
        }.getOrNull()?.also { memory.put(key, it) }
    }
}

/**
 * Square artwork with a thin black outline; an empty outlined square until
 * it loads. Art that isn't square is fitted on black, never cropped.
 */
@Composable
fun Artwork(url: String?, modifier: Modifier, corner: Dp = 8.dp, maxPx: Int = 600) {
    // The producer does set value; lint's check misreads it under the K2 compiler.
    @android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
    val image by produceState(url?.let { ArtCache.cached(it, maxPx) }, url) { value = url?.let { ArtCache.load(it, maxPx) } }
    val shape = RoundedCornerShape(corner)
    Box(modifier.clip(shape).border(1.dp, Color.Black, shape)) {
        image?.let {
            val square = kotlin.math.abs(it.width - it.height) <= maxOf(it.width, it.height) / 50
            Image(it, contentDescription = null, contentScale = if (square) ContentScale.Crop else ContentScale.Fit, colorFilter = ArtCache.filter(),
                modifier = Modifier.matchParentSize().then(if (square) Modifier else Modifier.background(Color.Black)))
        }
    }
}
