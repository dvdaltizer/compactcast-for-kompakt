package app.clearcast.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clearcast.android.ClearcastApp
import com.mudita.mmd.components.text.TextMMD
import kotlin.math.cos
import kotlin.math.sin

/*
 * Overcast's player symbols, drawn in black lines so they stay crisp on
 * E Ink (Material's core icon set has no pause or skip symbols).
 */

private fun DrawScope.line(w: Dp = 2.dp) = Stroke(width = w.toPx(), cap = StrokeCap.Round)

/** A circular arrow with the number of seconds inside, like Overcast's −15 / +30. */
@Composable
fun SkipIcon(seconds: Int, forward: Boolean, size: Dp = 44.dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = 2.5.dp.toPx()
            val r = this.size.minDimension / 2 - stroke * 1.5f
            val c = center
            // The arc starts at the top and runs almost all the way round, leaving a gap beside the arrowhead.
            drawArc(Color.Black, startAngle = -90f, sweepAngle = if (forward) -320f else 320f, useCenter = false,
                topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2), style = Stroke(stroke, cap = StrokeCap.Round))
            val tip = Offset(c.x + (if (forward) 1 else -1) * r * 0.45f, c.y - r)
            val back = if (forward) -1 else 1
            val head = Path().apply {
                moveTo(tip.x, tip.y)
                lineTo(tip.x + back * r * 0.42f, tip.y - r * 0.32f)
                lineTo(tip.x + back * r * 0.42f, tip.y + r * 0.32f)
                close()
            }
            drawPath(head, Color.Black)
            drawLine(Color.Black, Offset(c.x, c.y - r), Offset(tip.x + back * r * 0.2f, tip.y), stroke)
        }
        TextMMD(seconds.toString(), fontSize = (size.value * 0.3f).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun PlayPauseIcon(playing: Boolean, size: Dp = 52.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        if (playing) {
            val w = s * 0.22f
            val h = s * 0.7f
            val top = (s - h) / 2
            drawRoundRect(Color.Black, Offset(s * 0.2f, top), Size(w, h), CornerRadius(w * 0.2f))
            drawRoundRect(Color.Black, Offset(s * 0.58f, top), Size(w, h), CornerRadius(w * 0.2f))
        } else {
            val p = Path().apply {
                moveTo(s * 0.25f, s * 0.12f)
                lineTo(s * 0.88f, s * 0.5f)
                lineTo(s * 0.25f, s * 0.88f)
                close()
            }
            drawPath(p, Color.Black)
        }
    }
}

/** Circle with list lines: opens the chapter list. [active] (list open) draws it solid black with white lines. */
@Composable
fun ChapterListIcon(size: Dp = 32.dp, active: Boolean = false) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val st = line()
        val ink = if (active) Color.White else Color.Black
        if (active) drawCircle(Color.Black, s / 2) else drawCircle(Color.Black, s / 2 - st.width, style = st)
        for (i in -1..1) {
            val y = s / 2 + i * s * 0.17f
            drawCircle(ink, s * 0.035f, Offset(s * 0.32f, y))
            drawLine(ink, Offset(s * 0.42f, y), Offset(s * 0.7f, y), st.width, StrokeCap.Round)
        }
    }
}

/** A speech bubble with lines: the transcript. [active] (transcript showing) draws it solid black with white lines. */
@Composable
fun TranscriptIcon(size: Dp = 24.dp, active: Boolean = false) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val st = line()
        val ink = if (active) Color.White else Color.Black
        val bubble = Path().apply {
            val l = s * 0.1f; val t = s * 0.14f; val r = s * 0.9f; val b = s * 0.72f; val k = s * 0.12f
            moveTo(l + k, t); lineTo(r - k, t); quadraticTo(r, t, r, t + k); lineTo(r, b - k); quadraticTo(r, b, r - k, b)
            lineTo(s * 0.42f, b); lineTo(s * 0.26f, s * 0.9f); lineTo(s * 0.28f, b); lineTo(l + k, b); quadraticTo(l, b, l, b - k)
            lineTo(l, t + k); quadraticTo(l, t, l + k, t); close()
        }
        if (active) drawPath(bubble, Color.Black) else drawPath(bubble, Color.Black, style = st)
        drawLine(ink, Offset(s * 0.26f, s * 0.34f), Offset(s * 0.74f, s * 0.34f), st.width, StrokeCap.Round)
        drawLine(ink, Offset(s * 0.26f, s * 0.52f), Offset(s * 0.6f, s * 0.52f), st.width, StrokeCap.Round)
    }
}

/** An open book: the transcript's reading mode. */
@Composable
fun BookIcon(size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val page = { side: Float ->
            fun x(v: Float) = s * (0.5f + side * v)
            Path().apply {
                moveTo(s * 0.5f, s * 0.25f)
                quadraticTo(x(0.2f), s * 0.12f, x(0.42f), s * 0.17f)
                lineTo(x(0.42f), s * 0.77f)
                quadraticTo(x(0.2f), s * 0.72f, s * 0.5f, s * 0.85f)
            }
        }
        val st = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        drawPath(page(-1f), Color.Black, style = st)
        drawPath(page(1f), Color.Black, style = st)
        drawLine(Color.Black, Offset(s * 0.5f, s * 0.25f), Offset(s * 0.5f, s * 0.85f), 2.dp.toPx(), StrokeCap.Round)
    }
}

/** Circle with ▶| : next chapter. */
@Composable
fun NextChapterIcon(size: Dp = 32.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val st = line()
        drawCircle(Color.Black, s / 2 - st.width, style = st)
        val p = Path().apply {
            moveTo(s * 0.34f, s * 0.3f)
            lineTo(s * 0.6f, s * 0.5f)
            lineTo(s * 0.34f, s * 0.7f)
            close()
        }
        drawPath(p, Color.Black)
        drawLine(Color.Black, Offset(s * 0.66f, s * 0.3f), Offset(s * 0.66f, s * 0.7f), st.width * 1.2f, StrokeCap.Round)
    }
}

@Composable
fun ChevronDownIcon(size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val w = 2.5.dp.toPx()
        drawLine(Color.Black, Offset(s * 0.18f, s * 0.36f), Offset(s * 0.5f, s * 0.66f), w, StrokeCap.Round)
        drawLine(Color.Black, Offset(s * 0.5f, s * 0.66f), Offset(s * 0.82f, s * 0.36f), w, StrokeCap.Round)
    }
}

/** Sound bars: the Audio panel (speed, Smart Speed). */
@Composable
fun AudioIcon(size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val w = 2.dp.toPx()
        val heights = listOf(0.3f, 0.6f, 0.9f, 0.6f, 0.3f)
        heights.forEachIndexed { i, h ->
            val x = s * (0.14f + i * 0.18f)
            drawLine(Color.Black, Offset(x, s * (0.5f - h / 2)), Offset(x, s * (0.5f + h / 2)), w, StrokeCap.Round)
        }
    }
}

/** A clock face: the sleep timer. */
@Composable
fun TimerIcon(size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val st = line()
        val r = s / 2 - st.width
        drawArc(Color.Black, -60f, 300f, false, Offset(center.x - r, center.y - r), Size(r * 2, r * 2), style = st)
        val a = Math.toRadians(-60.0)
        drawLine(Color.Black, center, Offset(center.x + (r * 0.6f * cos(a)).toFloat(), center.y + (r * 0.6f * sin(a)).toFloat()), st.width, StrokeCap.Round)
    }
}

@Composable
fun MoreIcon(size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        for (i in -1..1) drawCircle(Color.Black, s * 0.08f, Offset(s / 2 + i * s * 0.28f, s / 2))
    }
}

/**
 * Overcast's chapter tick: a filled circle with a white check, or an empty circle when skipped. The playing
 * chapter's has a ▶ in place of the check (white on the filled circle, black in the empty one); the row
 * itself keeps its colors.
 */
@Composable
fun ChapterCheck(on: Boolean, playing: Boolean = false, size: Dp = 22.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val w = 2.dp.toPx()
        if (on) drawCircle(Color.Black, s / 2) else drawCircle(Color.Black, s / 2 - w / 2, style = Stroke(w))
        val ink = if (on) Color.White else Color.Black
        if (playing) {
            val p = Path().apply {
                moveTo(s * 0.38f, s * 0.28f)
                lineTo(s * 0.75f, s * 0.5f)
                lineTo(s * 0.38f, s * 0.72f)
                close()
            }
            drawPath(p, ink)
        } else if (on) {
            val p = Path().apply {
                moveTo(s * 0.28f, s * 0.52f)
                lineTo(s * 0.44f, s * 0.68f)
                lineTo(s * 0.73f, s * 0.36f)
            }
            drawPath(p, ink, style = Stroke(w, cap = StrokeCap.Round))
        }
    }
}

/** ■ : stop an edit or download. */
@Composable
fun StopIcon(size: Dp = 14.dp) {
    Canvas(Modifier.size(size)) {
        drawRoundRect(Color.Black, cornerRadius = CornerRadius(this.size.minDimension * 0.15f))
    }
}

/** An arrow down onto a line: get (download) an episode played as is. */
@Composable
fun DownloadIcon(size: Dp = 18.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val w = 2.dp.toPx()
        drawLine(Color.Black, Offset(s / 2, s * 0.08f), Offset(s / 2, s * 0.68f), w, StrokeCap.Round)
        drawLine(Color.Black, Offset(s * 0.24f, s * 0.44f), Offset(s / 2, s * 0.7f), w, StrokeCap.Round)
        drawLine(Color.Black, Offset(s * 0.76f, s * 0.44f), Offset(s / 2, s * 0.7f), w, StrokeCap.Round)
        drawLine(Color.Black, Offset(s * 0.14f, s * 0.92f), Offset(s * 0.86f, s * 0.92f), w, StrokeCap.Round)
    }
}

/** Scissors: edit an episode (cutting is what Clearcast does). */
@Composable
fun ScissorsIcon(size: Dp = 18.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val w = 1.8.dp.toPx()
        val r = s * 0.15f
        // Two finger loops at the bottom, blades crossing to the top.
        drawCircle(Color.Black, r, Offset(s * 0.27f, s * 0.78f), style = Stroke(w))
        drawCircle(Color.Black, r, Offset(s * 0.73f, s * 0.78f), style = Stroke(w))
        drawLine(Color.Black, Offset(s * 0.35f, s * 0.66f), Offset(s * 0.78f, s * 0.06f), w, StrokeCap.Round)
        drawLine(Color.Black, Offset(s * 0.65f, s * 0.66f), Offset(s * 0.22f, s * 0.06f), w, StrokeCap.Round)
    }
}

/** Two chain links on a slant: Mudita's Connect glyph. */
@Composable
fun LinkIcon(tint: Color = Color.Black, size: Dp = 20.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = Stroke(width = s * 0.1f, cap = StrokeCap.Round)
        val w = s * 0.56f
        val h = s * 0.3f
        rotate(-45f) {
            for (dx in listOf(-s * 0.17f, s * 0.17f)) {
                drawRoundRect(tint, topLeft = Offset(center.x + dx - w / 2, center.y - h / 2), size = Size(w, h),
                    cornerRadius = CornerRadius(h / 2), style = stroke)
            }
        }
    }
}

/** A highlighter over its stroke, as in the Bible; [struck] through, it takes one off. */
@Composable
fun HighlightGlyph(struck: Boolean = false, size: Dp = 20.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.width
        val w = 1.7.dp.toPx()
        val ink = Stroke(width = w, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        drawRoundRect(Color.Black, Offset(s * 0.04f, s * 0.82f), Size(s * 0.92f, s * 0.15f), CornerRadius(s * 0.04f))
        drawPath(Path().apply { moveTo(s * 0.40f, s * 0.44f); lineTo(s * 0.72f, s * 0.08f); lineTo(s * 0.94f, s * 0.28f); lineTo(s * 0.60f, s * 0.62f); close() }, Color.Black, style = ink)
        drawPath(Path().apply { moveTo(s * 0.40f, s * 0.44f); lineTo(s * 0.60f, s * 0.62f); lineTo(s * 0.44f, s * 0.74f); lineTo(s * 0.24f, s * 0.74f); close() }, Color.Black, style = ink)
        if (struck) {
            // White either side of the line, so it reads as struck through and not as part of the pen.
            drawLine(Color.White, Offset(s * 0.08f, s * 0.06f), Offset(s * 0.92f, s * 0.9f), w * 2.6f, StrokeCap.Round)
            drawLine(Color.Black, Offset(s * 0.08f, s * 0.06f), Offset(s * 0.92f, s * 0.9f), w, StrokeCap.Round)
        }
    }
}

/** Two sheets, one over the other: copy. */
@Composable
fun CopyGlyph(size: Dp = 20.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.width
        val ink = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val r = CornerRadius(s * 0.1f)
        drawRoundRect(Color.Black, Offset(s * 0.3f, s * 0.06f), Size(s * 0.6f, s * 0.64f), r, style = ink)
        drawRoundRect(Color.White, Offset(s * 0.1f, s * 0.3f), Size(s * 0.6f, s * 0.64f), r)
        drawRoundRect(Color.Black, Offset(s * 0.1f, s * 0.3f), Size(s * 0.6f, s * 0.64f), r, style = ink)
    }
}
