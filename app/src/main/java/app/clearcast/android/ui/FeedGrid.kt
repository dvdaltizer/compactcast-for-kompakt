package app.clearcast.android.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Screen
import app.clearcast.android.Words
import app.clearcast.android.model.Podcast
import com.mudita.mmd.components.text.TextMMD

/**
 * Shows as a grid of their artwork (the author, Nov 23: "shows makes the most sense to do this"), three across like Mudita's
 * own app screen, each name under its picture in 18 sp regular as there. A tap opens the show; press and hold opens its
 * settings, where a swipe on the list's row would.
 */
object ShowGrid {
    const val COLUMNS = 3
    /** The pictures' size in pixels, for the cache: a tile is about 85 dp across, 113 px. */
    const val ART_PX = 128
}

/**
 * One row of show tiles. The tiles are sized as if the scroll bar were there, whether it is or not: sized from the room
 * left, a tile's height depended on the bar and the bar on the rows' height, so on a list that only just needed it the
 * bar came and went every frame (60 frames a second on a still screen, found on the emulator with 1.0.30's grid).
 *
 * Two rows make a page, spread evenly down it (the author, Nov 24: "more centered and balanced"): each row takes half the
 * list's height ([pageHeight], read as it's laid out, so it composes nothing), and its tiles sit so the white space
 * above the first row, between the two and below the second is the same. With whole rows only, two rows at the top
 * left all the white space pooled under them. Where half a page is too short for a row, it keeps its own height.
 */
@Composable
fun ShowTileRow(row: List<Podcast>, nav: Nav, index: Int, pageHeight: () -> Int) {
    val columns = ShowGrid.COLUMNS
    val gap = 10.dp
    val screen = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp
    val tile = (screen - ScrollBarRoom - Space.Margin * 2 - gap * (columns - 1)) / columns
    Row(Modifier.fillMaxWidth().layout { measurable, constraints ->
        val tiles = measurable.measure(constraints.copy(minHeight = 0))
        val half = pageHeight() / 2
        if (half <= tiles.height) layout(tiles.width, tiles.height) { tiles.place(0, 0) }
        else {
            // The same white space three times down a page: above, between and below its two rows.
            val space = (half * 2 - tiles.height * 2) / 3
            layout(tiles.width, half) { tiles.place(0, if (index % 2 == 0) space else half - tiles.height - space) }
        }
    }.padding(start = Space.Margin), horizontalArrangement = Arrangement.spacedBy(gap)) {
        row.forEach { ShowTile(it, nav, Modifier.width(tile)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShowTile(p: Podcast, nav: Nav, modifier: Modifier) {
    val name = shortShowName(p.title)
    Column(modifier
        .combinedClickable(
            onClickLabel = Words.of(R.string.common_open),
            onLongClickLabel = Words.of(R.string.home_show_settings),
            onLongClick = { nav.open(Screen.ShowSettings(p.id)) },
            onClick = { nav.open(Screen.Show(p.id)) },
        )
        .semantics(mergeDescendants = true) { contentDescription = if (p.explicit) Words.of(R.string.home_title_explicit, p.title) else p.title }) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Artwork(p.artworkUrl, Modifier.fillMaxSize(), corner = 8.dp, maxPx = ShowGrid.ART_PX)
        }
        // Room for two lines whether the name takes them or not, so every tile is the same height and the rows keep their places.
        Box(Modifier.padding(top = 8.dp).height(with(androidx.compose.ui.platform.LocalDensity.current) { 44.sp.toDp() })) {
            // A show that marks itself explicit has the E before its name, as its episodes do.
            TextMMD(withExplicit(name, p.explicit), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 18.sp, lineHeight = 22.sp), maxLines = 2,
                overflow = TextOverflow.Ellipsis, inlineContent = ExplicitMark)
        }
    }
}
