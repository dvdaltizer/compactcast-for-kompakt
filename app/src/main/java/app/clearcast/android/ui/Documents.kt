package app.clearcast.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Screen
import app.clearcast.android.Words
import com.mudita.mmd.components.text.TextMMD

/**
 * The documents Settings › About › Privacy and terms shows in full, shipped inside the app so they read with no
 * connection. The privacy policy and terms are the very files the store and
 * slowpixels.com have (`docs/inkapps/`, held equal by DocumentsTest). They're legal texts, in English only: their rows
 * and screen titles are in the phone's language, and in any other language their first line says so.
 */
enum class Document(val id: String, val asset: String, private val labelId: Int, private val titleId: Int) {
    Privacy("privacy", "docs/privacy-policy.md", R.string.settings_doc_privacy, R.string.settings_doc_privacy_title),
    Terms("terms", "docs/terms-of-use.md", R.string.settings_doc_terms, R.string.settings_doc_terms_title),
    Licences("licences", "licenses/NOTICES.txt", R.string.settings_doc_licences, R.string.settings_doc_licences_title);

    /** Its row in the list. */
    val label: String get() = Words.of(labelId)
    /** Its screen's title, which has to fit the header: a shorter word where the row's is long. */
    val title: String get() = Words.of(titleId)

    companion object {
        fun of(id: String): Document? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Privacy and terms: the three documents, then who made CompactCast and where to write (what a store's reviewer looks
 * for, and what a listener with a question needs). One row in About opens it, in the place Welcome had, so About stays
 * one page.
 */
@Composable
fun SettingsLegalScreen(nav: Nav) {
    SettingsPage(Words.of(R.string.settings_legal_title), nav) {
        for (d in Document.entries) item(d.id) { SettingsLink(d.label, null) { nav.open(Screen.LegalDoc(d.id)) } }
        item { ValueRow(Words.of(R.string.settings_made_by), Words.of(R.string.settings_made_by_value)) }
        item { ValueRow(Words.of(R.string.settings_questions), Words.of(R.string.settings_questions_value)) }
    }
}

/**
 * One document, a page at a time. Running text read as one piece, so no scroll bar and the full width (as the
 * Transcript and Mudita's SMS conversations); swipes and a screen reader turn its pages. Read and cut into blocks as
 * the screen is first drawn (a few milliseconds for the longest, the licences), so it's one draw, not two.
 */
@Composable
fun DocumentScreen(nav: Nav, doc: Document) {
    val context = LocalContext.current
    val blocks = remember(doc) {
        Doc.parse(runCatching { context.assets.open(doc.asset).bufferedReader().use { it.readText() } }.getOrDefault(""))
    }
    val english = LocalConfiguration.current.locales[0].language == "en"
    Column(Modifier.fillMaxSize()) {
        Bar(doc.title, nav)
        PagedColumn(Modifier.fillMaxSize(), scrollBar = false) {
            if (!english) item("english") { DocBlock(Doc.Block.Note(Words.of(R.string.settings_doc_in_english))) }
            blocks.forEachIndexed { i, b -> item("b$i", heading = b is Doc.Block.Heading) { DocBlock(b) } }
        }
    }
}

@Composable
private fun DocBlock(b: Doc.Block) {
    // The size show notes are read at.
    val reading = MaterialTheme.typography.bodySmall
    val side = Modifier.fillMaxWidth().padding(horizontal = Space.Margin)
    when (b) {
        is Doc.Block.Heading -> SectionTitle(b.text)
        is Doc.Block.Note -> PagedText(androidx.compose.ui.text.AnnotatedString(b.text), reading, top = 12.dp, bottom = 4.dp, side = side)
        is Doc.Block.Para -> {
            val text = remember(b) {
                buildAnnotatedString {
                    for ((piece, bold) in Doc.spans(Doc.breakable(b.text))) if (bold || b.lead) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(piece) } else append(piece)
                }
            }
            PagedText(text, reading, top = if (!b.first) 0.dp else if (b.lead) 14.dp else 4.dp, bottom = if (b.last) 4.dp else 0.dp, side = side)
        }
        is Doc.Block.Bullet -> Row(side) {
            // Only a bullet's first piece has the dot; the rest line up under its words.
            val top = if (b.first) 3.dp else 0.dp
            TextMMD(if (b.first) "•" else "", style = reading, modifier = Modifier.padding(top = top).width(16.dp))
            PagedText(remember(b) { androidx.compose.ui.text.AnnotatedString(Doc.breakable(b.text)) }, reading, top = top, bottom = if (b.last) 3.dp else 0.dp, side = Modifier)
        }
    }
}

/**
 * The documents that ship inside the app, cut into blocks to show a page at a time. Written for the three kinds of
 * text they come in: short Markdown (# titles, ## sections, - bullets, **bold**, *a note in italics*), a Markdown table
 * (the privacy policy's "what leaves your phone"), and plain licence text, whose hard-wrapped lines are joined back
 * into paragraphs so they fill the Kompakt's narrow screen. From CompactButtons', CompactCamera's and App Grid's.
 *
 * A page shows whole rows only, and a row here is a block. So a long paragraph comes as several blocks, cut where a
 * sentence ends ([pieces]): otherwise one of the Apache licence's paragraphs, taller than the screen, would be stepped
 * through with a line cut in half, and a long one that didn't fit would leave most of a page white.
 */
object Doc {
    sealed class Block {
        abstract val text: String
        data class Heading(override val text: String) : Block()
        /**
         * A paragraph, or one piece of a long one: only its [first] and [last] pieces get a paragraph's space. [lead]:
         * a table row's first cell, in bold with room above it, so each row reads as an entry.
         */
        data class Para(override val text: String, val first: Boolean = true, val last: Boolean = true, val lead: Boolean = false) : Block()
        data class Bullet(override val text: String, val first: Boolean = true, val last: Boolean = true) : Block()
        /** A line set apart, such as who made it and when it took effect. */
        data class Note(override val text: String) : Block()
    }

    /** A paragraph up to this long is one block: eight lines of the screen or so, of the 28 a page holds. */
    const val WHOLE = 320
    /** About as much of a longer paragraph as each of its blocks holds. */
    const val PIECE = 240

    private val spaces = Regex("\\s+")
    private val tableRule = Regex(":?-+:?")

    fun parse(source: String): List<Block> {
        val out = mutableListOf<Block>()
        val lines = mutableListOf<String>()
        var bullet = false
        /** The table being read: its column names, or null outside one. */
        var columns: List<String>? = null
        fun paras(text: String, lead: Boolean = false, label: String? = null) {
            val parts = pieces(text)
            parts.forEachIndexed { i, p ->
                out += Block.Para(if (i == 0 && label != null) "**$label:** $p" else p, first = i == 0, last = i == parts.lastIndex, lead = lead)
            }
        }
        fun flush() {
            if (lines.isEmpty()) return
            val text = lines.joinToString(" ") { it.trim() }.replace(spaces, " ").trim()
            lines.clear()
            val wasBullet = bullet
            bullet = false
            if (text.isEmpty()) return
            when {
                wasBullet -> pieces(text).let { parts -> parts.forEachIndexed { i, p -> out += Block.Bullet(p, first = i == 0, last = i == parts.lastIndex) } }
                text.length > 2 && text.startsWith("*") && !text.startsWith("**") && text.endsWith("*") -> out += Block.Note(text.trim('*').trim())
                else -> paras(text)
            }
        }
        for (raw in source.lines()) {
            val t = raw.trim()
            if (t.startsWith("|")) {
                // A table row: "| What | Where it goes | When |". Each row becomes an entry: its first cell in bold,
                // then each other cell after its column's name.
                flush()
                val cells = t.trim('|').split("|").map { it.trim() }
                val names = columns
                when {
                    names == null -> columns = cells
                    cells.all { tableRule.matches(it) } -> {}
                    else -> cells.forEachIndexed { i, cell ->
                        if (cell.isEmpty()) return@forEachIndexed
                        if (i == 0) paras(cell, lead = true) else paras(cell, label = names.getOrNull(i))
                    }
                }
                continue
            }
            columns = null
            when {
                t.isEmpty() -> flush()
                // The document's own title: the screen's header says it.
                t.startsWith("# ") -> flush()
                t.startsWith("## ") -> { flush(); out += Block.Heading(t.removePrefix("## ").trim()) }
                // Licence sections, "==== Apache License 2.0 ====".
                t.startsWith("====") && t.endsWith("====") -> { flush(); out += Block.Heading(t.trim('=').trim()) }
                t.startsWith("- ") -> { flush(); bullet = true; lines += t.removePrefix("- ") }
                // A short line in capitals that starts a paragraph is its title (the font licence's "TERMINATION",
                // with its text on the next line): on a line of its own, not run into the sentence after it.
                lines.isEmpty() && capsTitle(t) -> out += Block.Para(t, last = false)
                else -> lines += t
            }
        }
        flush()
        return out
    }

    /**
     * [text] whole when it's no longer than [WHOLE]; a longer one in pieces of about [PIECE] characters, each a run of
     * whole sentences, so the cut reads as a sentence starting a new line. A single sentence longer than [WHOLE] (the
     * licences have some of 900 characters) is cut at a semicolon, colon or comma, and failing that between words.
     * Text with **bold** in it is left whole, so a piece never ends inside it.
     */
    internal fun pieces(text: String): List<String> {
        if (text.length <= WHOLE || "**" in text) return listOf(text)
        // Where each sentence ends: after ". ", "? " or "! ", a closing bracket or quotation mark between them allowed.
        val sentences = ArrayList<String>()
        var from = 0
        for (i in 1 until text.length - 1) {
            if (text[i] != ' ') continue
            val c = text[i - 1]
            val ends = c == '.' || c == '?' || c == '!' || ((c == ')' || c == '"' || c == '”') && i >= 2 && text[i - 2] == '.')
            if (ends && i - from >= 12) { sentences += text.substring(from, i); from = i + 1 }
        }
        sentences += text.substring(from)
        val out = ArrayList<String>()
        val run = StringBuilder()
        fun end() { if (run.isNotEmpty()) { out += run.toString(); run.setLength(0) } }
        for (sentence in sentences) {
            if (sentence.length > WHOLE) { end(); out += clauses(sentence); continue }
            if (run.isNotEmpty() && run.length + 1 + sentence.length > PIECE) end()
            if (run.isNotEmpty()) run.append(' ')
            run.append(sentence)
        }
        end()
        return out
    }

    /** One very long sentence in even pieces of about [PIECE] characters, each ending at a clause's end where one is near. */
    private fun clauses(sentence: String): List<String> {
        val count = (sentence.length + PIECE - 1) / PIECE
        val out = ArrayList<String>()
        var start = 0
        for (k in 1 until count) {
            val aim = start + (sentence.length - start) / (count - k + 1)
            val reach = PIECE / 3
            // The clause mark nearest the even cut, a semicolon or colon before a comma; else the nearest space.
            fun nearest(marks: String): Int {
                var best = -1
                for (i in maxOf(start + 20, aim - reach)..minOf(sentence.length - 20, aim + reach)) {
                    if (i < 1 || i >= sentence.length || sentence[i] != ' ' || sentence[i - 1] !in marks) continue
                    if (best < 0 || kotlin.math.abs(i - aim) < kotlin.math.abs(best - aim)) best = i
                }
                return best
            }
            var cut = nearest(";:")
            if (cut < 0) cut = nearest(",")
            if (cut < 0) cut = sentence.lastIndexOf(' ', aim).takeIf { it > start } ?: continue
            out += sentence.substring(start, cut)
            start = cut + 1
        }
        out += sentence.substring(start)
        return out
    }

    private fun capsTitle(line: String) = line.length in 4..40 && !line.endsWith(",") && line.any { it.isLetter() } &&
        line.none { it.isLowerCase() || it == '.' }

    /**
     * [text] for drawing: a web address may break after a slash in its path. Without it, an address as wide as the
     * screen takes a line to itself and pushes the full stop after it onto the next.
     */
    fun breakable(text: String): String = if ("/" !in text) text else webPath.replace(text, "/\u200B")
    private val webPath = Regex("(?<=[A-Za-z0-9])/(?=[A-Za-z0-9])")

    /** [text] in pieces, each bold or not, from Markdown's **bold**. */
    fun spans(text: String): List<Pair<String, Boolean>> {
        val parts = text.split("**")
        // An odd count of ** leaves the last one as written.
        if (parts.size % 2 == 0) return listOf(text to false)
        return parts.mapIndexedNotNull { i, s -> if (s.isEmpty()) null else s to (i % 2 == 1) }
    }
}
