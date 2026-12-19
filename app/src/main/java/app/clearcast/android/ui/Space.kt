package app.clearcast.android.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Spacing measured from MuditaOS's own apps on the Kompakt (480 × 800 px at 213 dpi, so 1 dp = 1.33 px).
 * Change these together: the screens line up with Mudita's only while they agree.
 */
object Space {
    /** Text and icons from the screen's edge: 22 px. */
    val Margin = 16.dp
    /** The header row; its thick rule starts 133 px down. */
    val Header = 64.dp
    /** The header's thick rule: 4 px. */
    val Rule = 3.dp
    /** Where a header's title starts after ←: 85 px. */
    val BackSlot = 64.dp
    /** A one-line row, divider to divider: 85 px. */
    val Row = 64.dp
    /** Above and below a row's text; a two-line row comes to about 96 px, as in SMS. */
    val RowPad = 14.dp
    /**
     * A row's artwork, when rows show it (Settings › Look): App Layout's icon rows have a 48 dp tile at the margin and the
     * words at 80 dp; a podcast's picture needs a little more to be told apart, so 56 dp, and the words at 88 dp.
     */
    val RowArt = 56.dp
    val RowArtText = 88.dp
    /** Where a row's text starts after its icon (and where its dotted divider starts): 86 px. */
    val IconColumn = 64.dp
    /** A choice row's text after its radio circle, as in Mudita's System Language list: 80 px. */
    val ChoiceText = 60.dp
    /** Where a choice row's dotted divider starts there: 76 px. */
    val ChoiceDivider = 57.dp
    /** Dotted dividers stop this far short of the scroll bar, or of the screen's edge without one. */
    val DividerEnd = 8.dp
    /** White space above a section's title. */
    val Section = 28.dp
    /** The mini player's height, or what takes its place, until it's been measured. */
    val Slot = 65.dp
    /** The line along the top of a sheet or the banner: 3 px. */
    val SheetRule = 2.dp
    /** A sheet's and the banner's side margin: 16 px, a little less than a list's. */
    val Sheet = 12.dp
    /** A sheet's and the banner's text, measured from SMS's. */
    val BannerText = 20.5.sp
    /** Room after the scroll bar, so its track is centred 442 px across. */
    val GutterEnd = 4.dp
}
