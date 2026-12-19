package app.clearcast.android.edit

import app.clearcast.android.model.Snip
import org.junit.Assert.assertTrue
import org.junit.Test

/** A snip's note for Obsidian: titles with quote marks, new lines or backslashes keep its details valid (review 8.12). */
class SnipMarkdownTest {
    @Test fun titlesWithQuotesStayValidYaml() {
        val s = Snip(id = "1", episodeId = "e", showTitle = "The \"Best\" Show", episodeTitle = "Say \"Hi\"\nBack\\slash",
            start = 10.0, end = 20.0, quote = "Words", title = "A title", createdAt = 0L)
        val md = SnipExport.markdown(listOf(s))
        assertTrue(md, md.contains("show: \"The \\\"Best\\\" Show\""))
        assertTrue(md, md.contains("episode: \"Say \\\"Hi\\\" Back\\\\slash\""))
    }
}
