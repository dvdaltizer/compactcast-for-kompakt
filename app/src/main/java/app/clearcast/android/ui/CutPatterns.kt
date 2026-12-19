package app.clearcast.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.play.Skip
import com.mudita.mmd.components.text.TextMMD

/*
 * The iPhone shows cuts in colour; the Kompakt's screen is black and white,
 * so each colour becomes a pattern: ads (red there) are diagonal stripes,
 * theme music, intros and outros (purple) a zigzag, and everything else
 * (yellow: housekeeping, your instructions, unticked chapters) dots.
 */

enum class CutPattern { Stripes, Zigzag, Dots }

fun cutPattern(kind: String?): CutPattern = when (kind) {
    "ad", "selfPromotion" -> CutPattern.Stripes
    "themeSong", "intro", "outro" -> CutPattern.Zigzag
    else -> CutPattern.Dots
}

/** One cut as its pattern, in black on white, filling the rectangle (which covers whatever was drawn there). */
fun DrawScope.drawCut(pattern: CutPattern, topLeft: Offset, size: Size, ink: Color = Color.Black) {
    if (size.width <= 0f || size.height <= 0f) return
    drawRect(Color.White, topLeft, size)
    val line = 1.3.dp.toPx()
    clipRect(topLeft.x, topLeft.y, topLeft.x + size.width, topLeft.y + size.height) {
        when (pattern) {
            CutPattern.Stripes -> {
                // Diagonal stripes, close enough to read as a solid band at a glance.
                val gap = 3.5.dp.toPx()
                var x = topLeft.x - size.height
                while (x < topLeft.x + size.width) {
                    drawLine(ink, Offset(x, topLeft.y + size.height), Offset(x + size.height, topLeft.y), line)
                    x += gap
                }
            }
            CutPattern.Zigzag -> {
                // A zigzag along the longer side, like a sound wave.
                val along = size.width >= size.height
                val len = if (along) size.width else size.height
                val depth = (if (along) size.height else size.width) - line * 1.5f
                val step = maxOf(2.5.dp.toPx(), depth * 0.8f)
                val p = Path()
                var t = 0f
                var up = true
                fun pt(a: Float, d: Float) = if (along) Offset(topLeft.x + a, topLeft.y + line * 0.75f + d) else Offset(topLeft.x + line * 0.75f + d, topLeft.y + a)
                pt(0f, depth).let { p.moveTo(it.x, it.y) }
                while (t < len) {
                    t += step
                    pt(t, if (up) 0f else depth).let { p.lineTo(it.x, it.y) }
                    up = !up
                }
                drawPath(p, ink, style = Stroke(line, cap = StrokeCap.Round))
            }
            CutPattern.Dots -> {
                // Dots in rows, the quietest of the three.
                val r = 0.9.dp.toPx()
                val gap = 3.2.dp.toPx()
                var y = topLeft.y + gap / 2
                var row = 0
                while (y < topLeft.y + size.height) {
                    var x = topLeft.x + gap / 2 + if (row % 2 == 1) gap / 2 else 0f
                    while (x < topLeft.x + size.width) {
                        drawCircle(ink, r, Offset(x, y))
                        x += gap
                    }
                    y += gap
                    row++
                }
            }
        }
    }
}

/**
 * A chapter's cuts, each drawn as its pattern where it falls in the chapter
 * (left edge = the chapter's start, right edge = its end). No line runs
 * between them, so the row stays clean; nothing is drawn for a chapter with no cuts.
 */
@Composable
fun CutStrip(start: Double, end: Double, cuts: List<Skip>, modifier: Modifier = Modifier) {
    val span = maxOf(0.1, end - start)
    val inside = cuts.filter { it.end > start && it.start < end }
    if (inside.isEmpty()) return
    Canvas(modifier.fillMaxWidth().height(7.dp)) {
        val min = 9.dp.toPx() // the same smallest width as in the bar below, so short cuts look alike
        for (c in inside) {
            var x0 = (((maxOf(c.start, start) - start) / span) * size.width).toFloat()
            var x1 = (((minOf(c.end, end) - start) / span) * size.width).toFloat()
            if (x1 - x0 < min) { val m = (x0 + x1) / 2; x0 = maxOf(0f, m - min / 2); x1 = minOf(size.width, x0 + min) }
            drawCut(cutPattern(c.kind), Offset(x0, 0f), Size(x1 - x0, size.height))
            drawRect(Color.Black, Offset(x0, 0f), Size(x1 - x0, size.height), style = Stroke(0.8.dp.toPx()))
        }
    }
}

/** The key to the patterns: "Ads · Music · Other". */
@Composable
fun CutKey(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        for ((pattern, label) in listOf(CutPattern.Stripes to Words.of(R.string.player_cut_key_sponsors),
                CutPattern.Zigzag to Words.of(R.string.player_cut_key_music), CutPattern.Dots to Words.of(R.string.player_cut_key_other))) {
            Canvas(Modifier.size(width = 26.dp, height = 10.dp)) {
                drawCut(pattern, Offset.Zero, size)
                drawRect(Color.Black, Offset.Zero, size, style = Stroke(0.8.dp.toPx()))
            }
            TextMMD(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 6.dp, end = 16.dp))
        }
    }
}
