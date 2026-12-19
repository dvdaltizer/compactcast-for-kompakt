package app.clearcast.android.feeds

import app.clearcast.android.model.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublishedTest {
    @Test fun showNotesKeepLinks() {
        val html = "<p>Thanks to <a href=\"https://example.com/a?x=1&amp;y=2\">Example</a> for sponsoring.</p>" +
            "<p>More at https://atp.fm/600, and <b>bold</b>.</p>"
        val paras = Html.paragraphs(html)
        assertEquals(2, paras.size)
        assertEquals(listOf(Html.Piece("Thanks to "), Html.Piece("Example", "https://example.com/a?x=1&y=2"), Html.Piece(" for sponsoring.")), paras[0])
        assertEquals(listOf(Html.Piece("More at "), Html.Piece("https://atp.fm/600", "https://atp.fm/600"), Html.Piece(", and bold.")), paras[1])
        assertEquals(Html.plain(html).split(Regex("\n\\s*\n")).map { it.trim() }, paras.map { p -> p.joinToString("") { it.text } })
    }

    @Test fun newestGoesByDateNotFeedOrder() {
        val feed = ParsedFeed(items = mutableListOf(ParsedItem(title = "Old", pubDate = 1), ParsedItem(title = "No date"), ParsedItem(title = "New", pubDate = 3), ParsedItem(title = "Middle", pubDate = 2)))
        assertEquals(listOf("New", "Middle"), feed.newest(2).map { it.title })
        assertEquals(listOf("New", "Middle", "Old", "No date"), feed.newest(10).map { it.title })
    }

    @Test fun vttAndSrtAndJson() {
        val vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:02.500\n<v Marco>Hello there.\n\n00:00:03.000 --> 00:00:04.000\n<v John>Hi Marco."
        assertEquals(listOf(Line(1.0, 2.5, "Marco: Hello there."), Line(3.0, 4.0, "John: Hi Marco.")), PublishedTranscript.parse(vtt, "text/vtt"))
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nCasey: One\n\n2\n00:00:02,000 --> 00:00:03,000\nCasey: two."
        assertEquals(listOf(Line(1.0, 3.0, "Casey: One two.")), PublishedTranscript.parse(srt, "application/x-subrip"))
        val json = """{"version":"1.0.0","segments":[{"speaker":"A","startTime":0,"endTime":1.5,"body":"Hi."},{"startTime":2,"endTime":3,"body":"Bye"}]}"""
        assertEquals(listOf(Line(0.0, 1.5, "A: Hi."), Line(2.0, 3.0, "Bye")), PublishedTranscript.parse(json, "application/json"))
        assertTrue(PublishedTranscript.parse("<html>", "text/html").isEmpty())
    }

    @Test fun labelsBecomeSpeakers() {
        val lines = listOf(Line(0.0, 2.0, "SPEAKER_00: Welcome."), Line(2.0, 4.0, "SPEAKER_00: Today."),
            Line(4.0, 6.0, "SPEAKER_01: Thanks."), Line(6.0, 8.0, "Marco: Hi."), Line(8.0, 9.0, "SPEAKER_00: Back."))
        val p = PublishedTranscript.withSpeakers(app.clearcast.android.model.Published(transcript = lines))
        assertEquals(listOf("Welcome.", "Today.", "Thanks.", "Hi.", "Back."), p.transcript.map { it.text })
        assertEquals(listOf("Speaker 1", "Speaker 2", "Marco"), p.speakers.map { it.label })
        assertEquals(listOf(0.0 to 1, 4.0 to 2, 6.0 to 3, 8.0 to 1), p.turns.map { it.start to it.speaker })
        // A stray "Note:" isn't a speaker.
        val plain = listOf(Line(0.0, 1.0, "Note: this."), Line(1.0, 2.0, "And that."), Line(2.0, 3.0, "More."))
        assertEquals(plain, PublishedTranscript.withSpeakers(app.clearcast.android.model.Published(transcript = plain)).transcript)
    }

    @Test fun fitsOnlySameLength() {
        assertTrue(PublishedTranscript.fits(listOf(Line(0.0, 3590.0, "x")), 3600.0))
        assertFalse(PublishedTranscript.fits(listOf(Line(0.0, 3400.0, "x")), 3600.0))
    }
}
