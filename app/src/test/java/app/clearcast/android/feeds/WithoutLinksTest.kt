package app.clearcast.android.feeds

import app.clearcast.android.feeds.Html.Piece
import org.junit.Assert.assertEquals
import org.junit.Test

/** Settings › Display › Links in show notes, off (1.0.58): plain text, web addresses left out. */
class WithoutLinksTest {
    private fun text(paragraphs: List<List<Piece>>) = Html.withoutLinks(paragraphs).map { p -> p.joinToString("") { it.text } }

    @Test fun aBareAddressGoesWithItsParagraph() = assertEquals(listOf("Episode 255 goes back to the Texas Brigade."),
        text(listOf(listOf(Piece("Episode 255 goes back to the Texas Brigade.")),
            listOf(Piece("https://cwweeklypod.wixsite.com/my-site", "https://cwweeklypod.wixsite.com/my-site")))))

    @Test fun aLinksOwnWordsStay() = assertEquals(listOf("Get the book today."),
        text(listOf(listOf(Piece("Get "), Piece("the book", "https://example.com/b"), Piece(" today.")))))

    @Test fun addressesInsideTextGo() = assertEquals(listOf("Visit for more, or write in."),
        text(listOf(listOf(Piece("Visit https://example.com/x for more, or write in.")))))

    @Test fun shortAddressesGoToo() = assertEquals(listOf("Follow us:"),
        text(listOf(listOf(Piece("Follow us: "), Piece("example.com", "https://example.com")), listOf(Piece("www.example.org")))))

    @Test fun nothingIsTappable() = assertEquals(listOf(null), Html.withoutLinks(listOf(listOf(Piece("A "), Piece("link", "https://a.com")))).flatten().map { it.url })
}
