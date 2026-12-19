package app.clearcast.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/*
 * The line icons at the start of Settings' rows (1.0.67), as MuditaOS K 2.0 draws its own Settings (measured on the author's
 * phone, Dec 11, 2026; the mudita-mindful-design skill, "Settings lists"): a bare glyph, no tile or box, 22 dp with a
 * 2 dp line and round ends, the same weight on every one, drawn here and never as an emoji or a font symbol.
 *
 * Where a setting means what one of Mudita's does, it has Mudita's glyph: ⓘ for About, the sun with dotted rays for
 * Display. Otherwise it's the one plain object that is the setting: ▶ for Playback, a list for My Feed, headphones for
 * Clean listening, the app's own scissors for AI editing (they mark editing on an episode's row too), a bookmark for
 * Snips (a moment kept), and an eye struck through for Hidden tabs.
 */

private val Glyph = 22.dp
private val Line = 2.dp

private fun DrawScope.ink() = Stroke(width = Line.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

/** ▶ drawn in line: Playback. */
@Composable
fun PlaybackGlyph() = Canvas(Modifier.size(Glyph)) {
    val s = size.width
    // A little right of the middle, as a triangle's weight sits toward its flat side.
    drawPath(Path().apply { moveTo(s * 0.22f, s * 0.12f); lineTo(s * 0.86f, s * 0.5f); lineTo(s * 0.22f, s * 0.88f); close() },
        Color.Black, style = ink())
}

/** A list: three rows, each a dot and a line. My Feed. */
@Composable
fun FeedGlyph() = Canvas(Modifier.size(Glyph)) {
    val s = size.width
    val w = Line.toPx()
    for (y in floatArrayOf(0.2f, 0.5f, 0.8f)) {
        drawCircle(Color.Black, w * 0.8f, Offset(s * 0.12f, s * y))
        drawLine(Color.Black, Offset(s * 0.34f, s * y), Offset(s * 0.92f, s * y), w, StrokeCap.Round)
    }
}

/** Mudita's Display: a sun, its eight rays short dashes. 26 dp across, as its rays reach past the others' 22. */
@Composable
fun DisplayGlyph() = Canvas(Modifier.size(26.dp)) {
    val s = size.width
    val c = Offset(s / 2, s / 2)
    drawCircle(Color.Black, s * 0.27f, c, style = ink())
    for (i in 0 until 8) {
        val a = Math.toRadians(i * 45.0)
        val dx = kotlin.math.cos(a).toFloat()
        val dy = kotlin.math.sin(a).toFloat()
        drawLine(Color.Black, Offset(c.x + dx * s * 0.41f, c.y + dy * s * 0.41f), Offset(c.x + dx * s * 0.45f, c.y + dy * s * 0.45f),
            Line.toPx(), StrokeCap.Round)
    }
}

/** Headphones in line: Clean listening. */
@Composable
fun HeadphonesGlyph() = Canvas(Modifier.size(Glyph)) {
    val s = size.width
    val w = Line.toPx()
    // The band over the top, down to the cups.
    drawArc(Color.Black, 180f, 180f, false, Offset(s * 0.1f, s * 0.12f), Size(s * 0.8f, s * 0.8f), style = ink())
    drawLine(Color.Black, Offset(s * 0.1f, s * 0.52f), Offset(s * 0.1f, s * 0.6f), w, StrokeCap.Round)
    drawLine(Color.Black, Offset(s * 0.9f, s * 0.52f), Offset(s * 0.9f, s * 0.6f), w, StrokeCap.Round)
    // Two cups, outlined.
    for (x in floatArrayOf(0.1f, 0.68f)) drawRoundRect(Color.Black, Offset(s * x, s * 0.56f), Size(s * 0.22f, s * 0.34f), CornerRadius(s * 0.07f), style = ink())
}

/** The app's scissors (an episode's edit button), at Settings' size and weight: AI editing. */
@Composable
fun ScissorsGlyph() = Canvas(Modifier.size(Glyph)) {
    val s = size.width
    val w = Line.toPx()
    val r = s * 0.15f
    drawCircle(Color.Black, r, Offset(s * 0.26f, s * 0.78f), style = ink())
    drawCircle(Color.Black, r, Offset(s * 0.74f, s * 0.78f), style = ink())
    drawLine(Color.Black, Offset(s * 0.35f, s * 0.65f), Offset(s * 0.78f, s * 0.07f), w, StrokeCap.Round)
    drawLine(Color.Black, Offset(s * 0.65f, s * 0.65f), Offset(s * 0.22f, s * 0.07f), w, StrokeCap.Round)
}

/** A bookmark ribbon in line: Snips, the moments kept. */
@Composable
fun BookmarkGlyph() = Canvas(Modifier.size(Glyph)) {
    val s = size.width
    drawPath(Path().apply {
        moveTo(s * 0.24f, s * 0.06f); lineTo(s * 0.76f, s * 0.06f); lineTo(s * 0.76f, s * 0.94f)
        lineTo(s * 0.5f, s * 0.7f); lineTo(s * 0.24f, s * 0.94f); close()
    }, Color.Black, style = ink())
}

/** An eye struck through: Hidden tabs. */
@Composable
fun HiddenGlyph() = Canvas(Modifier.size(Glyph)) {
    val s = size.width
    val w = Line.toPx()
    drawPath(Path().apply {
        moveTo(s * 0.04f, s * 0.5f); quadraticTo(s * 0.5f, s * 0.04f, s * 0.96f, s * 0.5f)
        quadraticTo(s * 0.5f, s * 0.96f, s * 0.04f, s * 0.5f); close()
    }, Color.Black, style = ink())
    drawCircle(Color.Black, s * 0.13f, Offset(s * 0.5f, s * 0.5f), style = ink())
    drawLine(Color.Black, Offset(s * 0.14f, s * 0.1f), Offset(s * 0.86f, s * 0.9f), w, StrokeCap.Round)
}

/** Mudita's About: ⓘ, a circle round a dot and an i with a foot. */
@Composable
fun InfoGlyph() = Canvas(Modifier.size(Glyph)) {
    val s = size.width
    val w = Line.toPx()
    drawCircle(Color.Black, s / 2 - w / 2, style = ink())
    drawCircle(Color.Black, w * 0.75f, Offset(s * 0.5f, s * 0.29f))
    drawPath(Path().apply { moveTo(s * 0.42f, s * 0.44f); lineTo(s * 0.5f, s * 0.44f); lineTo(s * 0.5f, s * 0.73f) }, Color.Black, style = ink())
    drawLine(Color.Black, Offset(s * 0.39f, s * 0.73f), Offset(s * 0.61f, s * 0.73f), w, StrokeCap.Round)
}

/**
 * The › that ends a row which opens a screen, as MuditaOS 2.0's Settings draws it: 11 × 22 px with a 3 px line and
 * round ends (1.0.67; it was the font's ›, 5 × 12 px). Drawn, as the icons are.
 */
@Composable
fun Chevron(modifier: Modifier = Modifier) = Canvas(modifier.size(width = 8.25.dp, height = 16.5.dp)) {
    val w = 2.25.dp.toPx()
    val h = w / 2
    drawPath(Path().apply { moveTo(h, h); lineTo(size.width - h, size.height / 2); lineTo(h, size.height - h) },
        Color.Black, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
