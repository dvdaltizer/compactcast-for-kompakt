package app.clearcast.android.feeds

import app.clearcast.android.model.asTime
import app.clearcast.android.model.Line
import app.clearcast.android.model.Published
import app.clearcast.android.model.Speaker
import app.clearcast.android.model.Turn
import app.clearcast.android.model.TranscriptLink
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A transcript a show publishes with its episodes (Podcasting 2.0 podcast:transcript), as in
 * ClearcastKit's PublishedTranscript.swift. Only timed formats are usable: HTML and plain text
 * have no timestamps (TWiT's links, for example, go to an article).
 */
object PublishedTranscript {
    // "text/vtt; charset=utf-8" is text/vtt (review 8.15).
    private fun rank(type: String): Int? = when (type.substringBefore(';').trim().lowercase()) {
        "application/json", "application/json+transcript" -> 0
        "text/vtt" -> 1
        "application/x-subrip", "application/srt", "text/srt" -> 2
        else -> null
    }

    /** Downloads and reads the best timed transcript among [links]; null when none works. */
    fun fetch(links: List<TranscriptLink>): List<Line>? {
        for (link in links.filter { rank(it.type) != null }.sortedBy { rank(it.type) }) {
            val text = runCatching { Net.getText(link.url) }.getOrNull() ?: continue
            val lines = runCatching { parse(text, link.type) }.getOrDefault(emptyList())
            if (lines.size >= 5) return lines
        }
        return null
    }

    fun parse(text: String, type: String): List<Line> = when (rank(type)) {
        0 -> phrases(json(text))
        1, 2 -> phrases(cues(text))
        else -> emptyList()
    }

    private data class Cue(val start: Double, val end: Double, val text: String, val speaker: String?)

    private val voice = Regex("""<v(?:\.[^ >]*)? ([^>]+)>""")
    private val tag = Regex("<[^>]+>")

    /** WebVTT and SRT share the "start --> end" cue shape. */
    private fun cues(text: String): List<Cue> {
        val out = mutableListOf<Cue>()
        for (block in text.replace("\r\n", "\n").split("\n\n")) {
            val lines = block.split("\n").filter { it.isNotEmpty() }
            val timing = lines.indexOfFirst { it.contains("-->") }
            if (timing < 0) continue
            val parts = lines[timing].split("-->")
            if (parts.size != 2) continue
            val a = clock(parts[0]) ?: continue
            val b = clock(parts[1].trim().split(" ").first()) ?: continue
            var body = lines.drop(timing + 1).joinToString(" ")
            var speaker = voice.find(body)?.groupValues?.get(1)
            body = body.replace(tag, "").trim()
            // "Speaker: text"
            val colon = body.indexOf(':')
            if (speaker == null && colon in 1..30 && body.substring(0, colon).split(" ").size <= 3 && body[0].isUpperCase()) {
                speaker = body.substring(0, colon)
                body = body.substring(colon + 1).trim()
            }
            if (body.isNotEmpty()) out += Cue(a, b, body, speaker)
        }
        return out
    }

    /** {"segments":[{"startTime":…,"endTime":…,"body":…,"speaker":…}]} */
    private fun json(text: String): List<Cue> {
        val segs = (Json.parseToJsonElement(text) as? JsonObject)?.get("segments")?.jsonArray ?: return emptyList()
        return segs.mapNotNull { el ->
            val s = el.jsonObject
            val start = (s["startTime"] ?: s["start"])?.jsonPrimitive?.doubleOrNull.asTime() ?: return@mapNotNull null
            val end = (s["endTime"] ?: s["end"])?.jsonPrimitive?.doubleOrNull.asTime() ?: start
            val body = (s["body"] ?: s["text"])?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Cue(start, maxOf(start, end), body, s["speaker"]?.jsonPrimitive?.contentOrNull)
        }
    }

    /** Joins word- or fragment-level cues into phrases (ending at punctuation, a speaker change, or ~10 s), labeled with the speaker. */
    private fun phrases(cues: List<Cue>): List<Line> {
        val out = mutableListOf<Line>()
        var cur: Cue? = null
        fun flush() {
            val c = cur ?: return
            out += Line(c.start, c.end, (c.speaker?.let { "$it: " } ?: "") + c.text)
            cur = null
        }
        for (q in cues.sortedBy { it.start }) {
            val c = cur
            if (c != null && (q.speaker == null || q.speaker == c.speaker) && q.start - c.start < 10 && c.text.last() !in ".?!") {
                cur = Cue(c.start, maxOf(c.end, q.end), c.text + " " + q.text, c.speaker)
            } else {
                flush()
                cur = q
            }
        }
        flush()
        return out
    }

    private val label = Regex("""^([A-Z][\w.'\- ]{0,30}): """)
    /** Labels that only number a voice: "SPEAKER_00", "Speaker 1", "spk_0", "S2", "Unknown". */
    private val numbered = Regex("""(?i)(speaker|spkr?|s)[ _-]?\d+|unknown( speaker)?""")

    /**
     * Lines labeled "Name: …" (most of them, so a stray "Note:" isn't taken for a name) become plain lines and
     * speaker turns, so the transcript shows a name once where the speaker changes, as it does the AI's. Numbered
     * labels have no name, so they read Speaker 1, 2… in order of appearance and can be renamed.
     */
    fun withSpeakers(p: Published): Published {
        if (p.speakers.isNotEmpty() || p.transcript.isEmpty()) return p
        val found = p.transcript.map { label.find(it.text) }
        if (found.count { it != null } <= p.transcript.size / 3) return p
        val ids = LinkedHashMap<String, Int>()
        val speakers = mutableListOf<Speaker>()
        val turns = mutableListOf<Turn>()
        val lines = p.transcript.mapIndexed { i, line ->
            val m = found[i] ?: return@mapIndexed line
            val raw = m.groupValues[1].trim()
            val id = ids.getOrPut(raw) { (ids.size + 1).also { speakers += Speaker(it, if (numbered.matches(raw)) "" else raw) } }
            if (turns.lastOrNull()?.speaker != id) turns += Turn(line.start, id)
            line.copy(text = line.text.substring(m.range.last + 1).trim())
        }
        return p.copy(transcript = lines, speakers = speakers, turns = turns)
    }

    /** "01:02:03.456", "02:03,456" or "3.5". */
    private fun clock(s: String): Double? {
        val parts = s.trim().replace(",", ".").split(":").map { it.toDoubleOrNull().asTime() ?: return null }
        if (parts.isEmpty()) return null
        return parts.fold(0.0) { acc, v -> acc * 60 + v }.asTime()
    }

    /**
     * The show's transcript fits this audio only if it covers the same length. Ads inserted into
     * a download shift every later timestamp, and usually make the file longer than the transcript.
     */
    fun fits(lines: List<Line>, duration: Double): Boolean {
        val last = lines.maxOfOrNull { it.end } ?: return false
        return duration > 0 && last <= duration + 2 && duration - last <= 25
    }
}
