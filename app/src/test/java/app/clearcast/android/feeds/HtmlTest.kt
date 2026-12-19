package app.clearcast.android.feeds

import org.junit.Assert.assertEquals
import org.junit.Test

/** The same cases as the iPhone and Mac self-test's `feed:` checks. */
class HtmlTest {
    @Test fun numberedSymbols() = assertEquals("One•two • three’s", Html.plain("One&#149;two &#x2022; three&#8217;s"))
    @Test fun eachSymbolReadOnce() = assertEquals("a &lt; b &bogus; c", Html.plain("a &amp;lt; b &bogus; c"))
    @Test fun indentedMarkupLeavesNoGaps() = assertEquals("One\n\nTwo\nthree\n\n• A\n• B",
        Html.plain("<p>One</p>\n   \n      <p>Two<br>\n   three</p>\n\n\n<ul>\n  <li>A</li>\n  <li>B</li>\n</ul>"))
    @Test fun noDoubleSpaces() = assertEquals("Word • noun", Html.plain("<p>Word&nbsp; &#149; noun</p>"))
    @Test fun plainTextKeepsItsLines() = assertEquals("Line one\nLine two\n\nMore here",
        Html.plain("Line one\nLine two\n\nMore <a href=\"x\">here</a>"))
}
