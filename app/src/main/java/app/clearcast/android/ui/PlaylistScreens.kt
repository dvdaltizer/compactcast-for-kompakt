package app.clearcast.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Screen
import app.clearcast.android.Words
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.text_field.TextFieldMMD

/**
 * A playlist, in your order: Play from the top (the rest wait in Up Next).
 * Press and hold to select episodes, then move them to the top or remove them
 * (the episodes themselves stay).
 */
@Composable
fun PlaylistScreen(nav: Nav, id: String) {
    val data by ClearcastApp.lib.state.collectAsState()
    val pl = data.playlists.firstOrNull { it.id == id }
    if (pl == null) { androidx.compose.runtime.LaunchedEffect(Unit) { nav.back() }; return }
    val eps = pl.episodeIds.mapNotNull { data.episodes[it] }
    val picking = rememberPicking()
    androidx.activity.compose.BackHandler(enabled = picking.on) { picking.stop() }
    Column(Modifier.fillMaxSize()) {
        // Taking an episode off a playlist loses nothing, so it needs no sheet.
        if (picking.on) PickHeader(picking, action = Words.of(R.string.common_remove)) {
            ClearcastApp.lib.removeFromPlaylist(id, picking.picked)
            Feedback.show(Words.of(R.string.home_removed_from, pl.name))
            picking.stop()
        } else Bar(pl.name, nav)
        PagedLazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (eps.isEmpty()) item { Note(Words.of(R.string.home_playlist_empty)) }
            // It stays while selecting, faded, so the rows under it don't move.
            else item {
                ButtonMMD(enabled = !picking.on, onClick = {
                    // From the first not yet played, downloaded or not (it streams): it used to do nothing when none was
                    // downloaded (review 3.4). The rest follow in order.
                    val first = eps.firstOrNull { !it.played } ?: eps.first()
                    val rest = eps.map { it.id }.let { ids -> ids.drop(ids.indexOf(first.id) + 1) }
                    ClearcastApp.lib.edit { d -> d.copy(upNext = rest) }
                    app.clearcast.android.Actions.play(first, inPlaylist = true)
                    nav.open(Screen.Playing)
                }, modifier = Modifier.fillMaxWidth().padding(16.dp)) { TextMMD(Words.of(R.string.common_play)) }
            }
            items(eps, key = { it.id }) { EpisodeRow(it, nav, showPodcast = true, picking = picking) }
        }
        if (picking.on) PickActions(picking, eps.map { it.id }, playedLabel = Words.of(R.string.home_to_top), onPlayed = { ClearcastApp.lib.toTopOfPlaylist(id, it) })
    }
}

/** Adding the selected episodes to a playlist: tap one, or name a new one. */
@Composable
fun AddToPlaylistScreen(nav: Nav, ids: List<String>) {
    val data by ClearcastApp.lib.state.collectAsState()
    var name by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Bar(Words.many(R.plurals.home_add_to_playlist, ids.size, Words.number(ids.size)), nav)
        PagedLazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(data.playlists, key = { it.id }) { pl ->
                Row(Modifier.fillMaxWidth().clickable {
                    ClearcastApp.lib.addToPlaylist(pl.id, ids)
                    Feedback.show(Words.of(R.string.home_added_to, pl.name))
                    nav.back()
                }.padding(horizontal = Space.Margin, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextMMD(pl.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    TextMMD("${pl.episodeIds.size}", style = MaterialTheme.typography.labelMedium)
                }
                Hairline()
            }
            item(contentType = PageHeading) { SectionTitle(Words.of(R.string.home_new_playlist)) }
            item {
                TextFieldMMD(value = name, onValueChange = { name = it }, singleLine = true,
                    placeholder = { TextMMD(Words.of(R.string.home_playlist_name)) }, modifier = Modifier.fillMaxWidth().padding(horizontal = Space.Margin))
            }
            item {
                ButtonMMD(onClick = {
                    ClearcastApp.lib.newPlaylist(name, ids)
                    Feedback.show(if (name.isBlank()) Words.of(R.string.home_added_to_new) else Words.of(R.string.home_added_to, name))
                    nav.back()
                }, modifier = Modifier.fillMaxWidth().padding(16.dp)) { TextMMD(Words.of(R.string.home_create_playlist)) }
            }
        }
    }
}
