package app.clearcast.android.ui


import app.clearcast.android.model.mode
import app.clearcast.android.model.withMode
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Delete
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.clearcast.android.Actions
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Screen
import app.clearcast.android.Words
import app.clearcast.android.edit.WorkService
import app.clearcast.android.feeds.Html
import app.clearcast.android.feeds.ParsedFeed
import app.clearcast.android.feeds.SearchResult
import app.clearcast.android.model.Clock
import app.clearcast.android.model.Kinds
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import androidx.compose.ui.text.style.TextOverflow
import com.mudita.mmd.components.chips.FilterChipMMD
import com.mudita.mmd.components.divider.HorizontalDividerMMD
import com.mudita.mmd.components.lazy.LazyColumnMMD
import com.mudita.mmd.components.radio_button.RadioButtonMMD
import com.mudita.mmd.components.switcher.SwitchMMD
import com.mudita.mmd.components.tabs.PrimaryTabRowMMD
import com.mudita.mmd.components.tabs.TabMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.text_field.TextFieldMMD
import kotlinx.coroutines.launch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role

/**
 * The home screen and its tabs. With [only], one tab on its own screen, with ← and the tab's name: a tab switched off in
 * Settings › Tabs, opened from Settings › Hidden tabs.
 */
@Composable
fun HomeScreen(nav: Nav, only: Int? = null) {
    val data by ClearcastApp.lib.state.collectAsState()
    // My Feed first, unless it's switched off (Settings › Tabs).
    var homeTab by rememberSaveable { mutableIntStateOf(ClearcastApp.settings.v.let { s -> if (s.tabOn(0)) 0 else s.tabOrder.firstOrNull { it !in setOf(3, 4) && s.tabOn(it) } ?: 0 }) }
    val tab = only ?: homeTab
    val checking by Actions.checking.collectAsState()
    val lib = ClearcastApp.lib
    val picking = rememberPicking()
    val listHeight = remember { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(tab) { picking.stop() }
    androidx.activity.compose.BackHandler(enabled = picking.on) { picking.stop() }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        // Derived from the observed library state, so the lists redraw whenever any
        // episode's status changes (not only when something else redraws the screen).
        val hidden by lib.hiddenShows.collectAsState()
        val feed = remember(data, hidden) { lib.myFeed() }
        val settings by ClearcastApp.settings.values.collectAsState()
        val fresh = remember(data, hidden, settings.feedLimit) { lib.newEpisodes(settings.feedLimit) }
        val inProgressAll = remember(data, hidden) { lib.inProgress() }
        // A to Z without a leading "The", as Apple Podcasts sorts: the grid shows "The Diary Of A CEO" as "Diary Of A CEO",
        // and it sat after SmartLess (1.0.31).
        val shows = remember(data, hidden) { lib.shows().sortedBy { it.title.trim().lowercase().removePrefix("the ") } }
        val downloads = remember(data, hidden) { lib.downloads() }
        // Only worked out while its tab is open.
        val newest = remember(data, hidden, tab == 5) { if (tab == 5) lib.newReleases() else emptyList() }
        val sizes = if (tab == 2) lib.downloadSizes() else emptyMap()
        // My Feed's four groups: edited and ready to play, being edited (or waiting), started but unedited, and
        // this week's new episodes waiting for Edit.
        val ready = lib.sortFeed(feed.filter { it.state.isDone }, settings.feedSort)
        val editing = lib.sortFeed(feed.filter { !it.state.isDone }, settings.feedSort)
        val inProgress = inProgressAll.filter { e -> feed.none { it.id == e.id } }
        val freshSorted = lib.sortFeed(fresh, settings.feedSort)
        // Artwork beside My Feed's and New's rows, and Shows as a grid of it (Settings › Look).
        val rowArt = settings.feedLook == "art"
        val showArt = settings.showsLook == "art"
        // The pictures read into memory ahead, small, so a page draws once with its pictures in it.
        val artUrls = when {
            rowArt && (tab == 0 || tab == 5) -> (if (tab == 0) ready + editing + inProgress + freshSorted else newest)
                .mapNotNull { it.artworkUrl ?: lib.podcast(it.podcastId)?.artworkUrl }.distinct() to ROW_ART_PX
            showArt && tab == 1 -> shows.mapNotNull { it.artworkUrl }.distinct() to ShowGrid.ART_PX
            else -> null
        }
        if (artUrls != null) LaunchedEffect(artUrls) {
            withContext(Dispatchers.IO) { artUrls.first.forEach { ArtCache.load(it, artUrls.second) } }
        }
        // A Playlists tab only once you've made one: people who don't use playlists never see it.
        val playlists = data.playlists
        // The last playlist deleted while its tab was open: back to My Feed (after drawing, not during).
        // Snips likewise once you've snipped something (unless turned off in Settings).
        val snips by ClearcastApp.snips.all.collectAsState()
        // The tabs switched on (Settings › Tabs). The one open going off, or emptying, opens the first one left.
        val order = app.clearcast.android.model.Settings.shownTabs(
            app.clearcast.android.model.Settings.availableTabs(settings.tabOrder, playlists.isNotEmpty(), snips.isNotEmpty())) { settings.tabOn(it) }
        if (only == null) androidx.compose.runtime.LaunchedEffect(tab, order) { if (tab !in order) homeTab = order.first() }
        val labels = app.clearcast.android.model.Settings.TAB_NAMES
        // Selecting takes the header's place, the same height, so nothing under it moves.
        if (picking.on) PickHeader(picking) { picking.asking = true }
        else if (only != null) Bar(labels[only], nav) {
            if (only == 0 || only == 5) IconButton(onClick = { Actions.checkForNew() }) { RefreshIcon(checking) }
        }
        else {
            Bar(Words.of(R.string.app_label), null) {
                // Search your shows (1.0.58): the magnifier Settings and Mudita's Notes have.
                PressIcon(Words.of(R.string.home_search_hint), { nav.open(Screen.EpisodeSearch) }) { Magnifier(24.dp) }
                // Fades while it checks: a banner would take the mini player's place for as long as that took.
                IconButton(onClick = { Actions.checkForNew() }) { RefreshIcon(checking) }
                IconButton(onClick = { nav.open(Screen.Settings) }) { Icon(SlidersIcon, contentDescription = Words.of(R.string.common_settings)) }
                AddSquare(Words.of(R.string.home_add_podcast)) { nav.open(Screen.Add) }
            }
        }
        // One tab left (the rest hidden in Settings › Tabs): no tab bar, just its list under the header.
        if (only == null && order.size > 1) Tabs(order.map { labels[it] }, order.indexOf(tab).coerceAtLeast(0)) { homeTab = order[it] }
        // A list of its own per tab: each opens at the top, and the scroll bar measures only that tab's rows.
        androidx.compose.runtime.key(tab) { PagedLazyColumn(Modifier.weight(1f).fillMaxWidth()
            // The list's height, for rows that share a page out between them (the Shows grid). Noted as it's laid out and
            // read the same way, so it composes nothing.
            .layout { measurable, constraints ->
                if (constraints.hasBoundedHeight) listHeight.intValue = constraints.maxHeight
                val list = measurable.measure(constraints)
                layout(list.width, list.height) { list.place(0, 0) }
            }) {
            when (tab) {
                0 -> {
                    // Empty feed: one short line (none when New has something to show).
                    if (feed.isEmpty() && fresh.isEmpty()) item {
                        Note(when {
                            data.podcasts.none { it.followed } -> Words.of(R.string.home_empty_add)
                            data.episodes.values.any { it.state.isDone || it.played } -> Words.of(R.string.home_feed_caught_up)
                            else -> Words.of(R.string.home_feed_nothing_edited)
                        })
                    }
                    var first = true
                    fun section(label: String, list: List<app.clearcast.android.model.Episode>, keyPrefix: String) {
                        if (list.isEmpty()) return
                        val isFirst = first
                        first = false
                        item(key = "label-$keyPrefix", contentType = PageHeading) { SectionBreak(label, isFirst) }
                        items(list, key = { keyPrefix + it.id }) { EpisodeRow(it, nav, showPodcast = true, swipe = true, picking = picking, art = rowArt) }
                    }
                    if (settings.groupFeed) {
                        section(Words.of(R.string.home_group_ready), ready, "r")
                        section(Words.of(R.string.home_group_editing), editing, "e")
                        section(Words.of(R.string.home_group_in_progress), inProgress, "p")
                        section(Words.of(R.string.home_group_not_edited), freshSorted, "n")
                    } else {
                        // One list in the chosen order (Settings › Group by status off).
                        val all = lib.sortFeed(ready + editing + inProgress + freshSorted, settings.feedSort)
                        items(all, key = { "a" + it.id }) { EpisodeRow(it, nav, showPodcast = true, swipe = true, picking = picking, art = rowArt) }
                    }
                }
                4 -> snipRows(snips, nav)
                5 -> {
                    // What came out lately, newest release first, whatever's on the phone (one plain list).
                    if (newest.isEmpty()) item { Note(if (data.podcasts.none { it.followed }) Words.of(R.string.home_empty_add) else Words.of(R.string.home_new_empty)) }
                    items(newest, key = { "w" + it.id }) { EpisodeRow(it, nav, showPodcast = true, swipe = true, picking = picking, showDay = true, art = rowArt) }
                }
                3 -> {
                    items(playlists, key = { "pl" + it.id }) { pl ->
                        SwipeRow(
                            key = "playlist:" + pl.id, enabled = true, title = pl.name,
                            onDelete = { lib.deletePlaylistWithUndo(pl.id) },
                            onClick = { nav.open(Screen.PlaylistView(pl.id)) },
                            buttons = { SwipeButton(Words.of(R.string.common_delete), filled = true, icon = Icons.Default.Delete) { RowSwipe.openId = null; lib.deletePlaylistWithUndo(pl.id) } },
                            trailing = {},
                        ) {
                            Column(Modifier.weight(1f)) {
                                TextMMD(pl.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2)
                                TextMMD(Words.many(R.plurals.home_episodes, pl.episodeIds.size, Words.number(pl.episodeIds.size)), style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                }
                2 -> {
                    // Everything on the phone, with its size: play from here, or swipe left to delete.
                    if (downloads.isEmpty()) item { Note(Words.of(R.string.home_downloads_empty)) }
                    else item { ListLabel("${Words.many(R.plurals.home_episodes, downloads.size, Words.number(downloads.size))} · ${sizeText(sizes.values.sum())}") }
                    items(downloads, key = { "d" + it.id }) {
                        EpisodeRow(it, nav, showPodcast = true, swipe = true, note = sizeText(sizes[it.id] ?: 0), picking = picking)
                    }
                }
                else -> {
                    if (shows.isEmpty()) item { Note(Words.of(R.string.home_empty_add)) }
                    // Their artwork, three across (Settings › Look): a tap opens the show, a hold its settings.
                    if (showArt) {
                        val rows = shows.chunked(ShowGrid.COLUMNS)
                        items(rows.withIndex().toList(), key = { (_, row) -> "sg" + row.first().id }) { (i, row) -> ShowTileRow(row, nav, i) { listHeight.intValue } }
                        return@PagedLazyColumn
                    }
                    // Swipe left on a show for its settings, or to unsubscribe and delete its downloads.
                    items(shows, key = { it.id }) { p ->
                        SwipeRow(
                            key = "show:" + p.id, enabled = true, title = p.title,
                            onDelete = { Actions.deleteShow(p) },
                            onClick = { nav.open(Screen.Show(p.id)) },
                            buttons = {
                                SwipeButton(Words.of(R.string.common_settings), filled = false, icon = SlidersIcon) { RowSwipe.openId = null; nav.open(Screen.ShowSettings(p.id)) }
                                Spacer(Modifier.width(6.dp))
                                SwipeButton(Words.of(R.string.common_delete), filled = true, icon = Icons.Default.Delete) { RowSwipe.openId = null; Actions.deleteShow(p) }
                            },
                            trailing = {},
                        ) {
                            Column(Modifier.weight(1f)) {
                                TextMMD(p.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                // Quiet facts: what's done to it (named as in Settings), how new episodes arrive, and how many came out this month.
                                val n = lib.unplayedRecent(p.id)
                                val mode = modeNow(p)
                                TextMMD(withExplicit(listOf(modeName(mode), policyLabel(p.rules.newEpisodes, mode),
                                    if (n > 0) Words.many(R.plurals.home_show_new_count, n, Words.number(n)) else "").filter { it.isNotBlank() }.joinToString(" · "), p.explicit),
                                    style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(top = 2.dp),
                                    inlineContent = ExplicitMark)
                            }
                        }
                    }
                }
            }
        } }
        if (picking.on) PickActions(picking, when (tab) { 2 -> downloads; 5 -> newest; else -> ready + editing + inProgress + freshSorted }.map { it.id },
            onPlayed = { Actions.markPlayedMany(it) },
            onPlaylist = { ids -> nav.open(Screen.AddToPlaylist((ready + editing + inProgress + freshSorted + downloads + newest).map { it.id }.distinct().filter { it in ids })) })
    }
    PickSheet(picking) { Actions.deleteMany(it) }
    }
}

/** The check-for-new-episodes icon, faded while it checks. */
@Composable
private fun RefreshIcon(checking: Boolean) {
    Icon(Icons.Default.Refresh, contentDescription = if (checking) Words.of(R.string.home_checking_new) else Words.of(R.string.home_check_new),
        tint = if (checking) Color.Black.copy(alpha = 0.3f) else androidx.compose.material3.LocalContentColor.current)
}

/** "3" or "All", for the most episodes of a show in My Feed. */
fun limitLabel(n: Int) = if (n < 0) Words.of(R.string.home_limit_all) else "$n"

/** The new-episode rule's name, the same for every kind of show: what's done to it is named beside it (AI edits, As is). */
@Suppress("UNUSED_PARAMETER")
fun policyLabel(p: String, mode: String = "edit") = when (p) {
    "autoEdit" -> Words.of(R.string.home_policy_automatic)
    "ignore" -> Words.of(R.string.home_policy_ignore)
    else -> Words.of(R.string.home_policy_ask)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShowScreen(nav: Nav, id: String) {
    val data by ClearcastApp.lib.state.collectAsState()
    val p = data.podcasts.firstOrNull { it.id == id } ?: return GonePage(Words.of(R.string.home_show_title), nav)
    val lib = ClearcastApp.lib
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    val picking = rememberPicking()
    androidx.activity.compose.BackHandler(enabled = picking.on) { picking.stop() }
    val settings by ClearcastApp.settings.values.collectAsState()
    // Explicit ones are left out while they're hidden (Settings › Clean listening), with a row saying how many.
    val episodes = remember(data, settings.hideExplicit) { lib.shownEpisodes(id) }
    val hiddenExplicit = remember(data, settings.hideExplicit) { lib.hiddenExplicit(id) }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        // Check for new episodes and the show's settings sit in the header, as on the home screen.
        if (picking.on) PickHeader(picking) { picking.asking = true } else Bar(p.title, nav) {
            IconButton(onClick = {
                if (!checking) scope.launch {
                    checking = true
                    val r = runCatching { lib.refresh(id) }
                    val checked = app.clearcast.android.model.Library.Checked(r.getOrDefault(0), shows = 1, failed = if (r.isFailure) 1 else 0)
                    Feedback.show(checkedText(checked, Actions.online(ClearcastApp.app)))
                    WorkService.kick(ClearcastApp.app)
                    checking = false
                }
            }) { RefreshIcon(checking) }
            IconButton(onClick = { nav.open(Screen.ShowSettings(id)) }) { Icon(SlidersIcon, contentDescription = Words.of(R.string.home_show_settings)) }
        }
        PagedLazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            // How the show is handled, in one line; the choices themselves are in Show settings.
            item {
                TextMMD(withExplicit(showSummary(p), p.explicit), style = MaterialTheme.typography.labelMedium, inlineContent = ExplicitMark,
                    modifier = Modifier.padding(start = Space.Margin, end = Space.Margin, top = 12.dp, bottom = 12.dp))
                Hairline()
            }
            if (hiddenExplicit > 0) item { ExplicitHiddenRow(hiddenExplicit, nav) }
            items(episodes, key = { it.id }) {
                EpisodeRow(it, nav, showPodcast = false, picking = picking)
            }
        }
        if (picking.on) PickActions(picking, episodes.map { it.id }, onPlayed = { Actions.markPlayedMany(it) },
            onPlaylist = { ids -> nav.open(Screen.AddToPlaylist(episodes.map { it.id }.filter { it in ids })) })
    }
    PickSheet(picking) { Actions.deleteMany(it) }
    }
}

/** What a show's details page takes from its feed, worked out off the main thread: a long-running show has thousands of episodes. */
private class ShowDetails(feed: ParsedFeed) {
    val artworkUrl = feed.artworkUrl
    val count = feed.items.size
    val about = Html.paragraphs(feed.summary)
    val latest = feed.newest(LATEST_EPISODES).map { it to feed.explicitOf(it) }
    val explicit = feed.explicit == true
}

private const val LATEST_EPISODES = 20

/**
 * A show found by search, before it's added: what it's about and what it has put out lately. What the search knew is on
 * screen at once and stays put, and the feed's details join it below, so Add never moves. Adding uses the feed read
 * here rather than fetching it again, and the show's own page takes over from this one.
 */
@Composable
fun ShowPreviewScreen(nav: Nav, show: SearchResult) {
    val read = remember(show.feedUrl) { Actions.readFeed(show.feedUrl) }
    // The producer does set value; lint's check misreads it under the K2 compiler.
    @android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
    val details by produceState<Result<ShowDetails>?>(null, read) {
        value = read.await().map { withContext(Dispatchers.Default) { ShowDetails(it) } }
    }
    val d = details?.getOrNull()
    // Links in show notes (Settings › Display) go for a show's description too.
    val linksOn = ClearcastApp.settings.values.collectAsState().value.notesLinks
    val about = remember(d, linksOn) { d?.about?.let { if (linksOn) it else Html.withoutLinks(it) }.orEmpty() }
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    val data by ClearcastApp.lib.state.collectAsState()
    val settings by ClearcastApp.settings.values.collectAsState()
    // What one of its episodes would get, the way following it would handle them (As is until AI is set up).
    // A show kept for an episode you took earlier has rules of its own already.
    val kept = data.podcasts.firstOrNull { it.feedUrl == show.feedUrl }
    val newMode = remember(settings, kept) { WorkService.rulesNow(kept?.rules ?: app.clearcast.android.model.ShowRules().withMode(settings.newShowMode)).mode }
    // Its latest episodes, without explicit ones while they're hidden (a row says how many).
    val latest = d?.latest?.let { all -> if (settings.hideExplicit) all.filterNot { it.second } else all }.orEmpty()
    val hiddenLatest = (d?.latest?.size ?: 0) - latest.size
    Column(Modifier.fillMaxSize()) {
        // A short title, as on an episode's page; the show's whole name goes with its facts below.
        Bar(Words.of(R.string.home_show_title), nav)
        PagedColumn(Modifier.fillMaxSize(), expectBar = true, settled = details != null) {
            item {
                Column(Modifier.padding(start = Space.Margin, end = Space.Margin, top = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row {
                        Artwork(show.artworkUrl ?: d?.artworkUrl, Modifier.size(96.dp), maxPx = 256)
                        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextMMD(show.title, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (show.author.isNotBlank()) TextMMD(show.author, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TextMMD(withExplicit(when {
                                details == null -> Words.of(R.string.home_loading)
                                d == null -> Words.of(R.string.home_feed_load_failed)
                                else -> Words.many(R.plurals.home_episodes, d.count, Words.number(d.count))
                            }, show.explicit || d?.explicit == true), style = MaterialTheme.typography.labelMedium, inlineContent = ExplicitMark)
                        }
                    }
                    // The one filled button is the main thing to do here.
                    ButtonMMD(onClick = {
                        adding = true
                        scope.launch {
                            val added = Actions.follow(show.feedUrl, read).await().first
                            adding = false
                            if (added != null) nav.replace(Screen.Show(added.id))
                        }
                    }, enabled = !adding, modifier = Modifier.fillMaxWidth()) { TextMMD(Words.of(R.string.common_add)) }
                }
            }
            if (d != null) {
                // One item per paragraph, so a page can turn between them.
                items(about) { para ->
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    PagedText(remember(para) { notesText(para) { url -> openLink(ctx, url) } }, MaterialTheme.typography.bodySmall, top = 4.dp, bottom = 4.dp)
                }
                if (d.latest.isNotEmpty()) item(heading = true) {
                    Hairline(Modifier.padding(top = 8.dp))
                    SectionTitle(Words.of(R.string.home_latest_episodes))
                }
                if (hiddenLatest > 0) item { ExplicitHiddenRow(hiddenLatest, nav) }
                // One episode without following the show (the author, Nov 23): its round button gets it for My Feed, as on
                // a My Feed row, and a tap on the row opens its page. Once it's in the library, the row is that episode's.
                items(latest) { (item, explicit) ->
                    val id = remember(item, data.podcasts) { ClearcastApp.lib.episodeId(show.feedUrl, item) }
                    val e = id?.let { data.episodes[it] }
                    Row(Modifier.fillMaxWidth().heightIn(min = Space.Row)
                        .clickable(enabled = id != null) {
                            if (e != null) nav.open(Screen.Episode(e.id))
                            else Actions.takeOne(show.feedUrl, read, item, get = false) { nav.open(it) }
                        }
                        .padding(start = Space.Margin, end = Space.Margin, top = Space.RowPad, bottom = Space.RowPad),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            TextMMD(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TextMMD(withExplicit(listOfNotNull(item.pubDate?.let { longDate(it) }, e?.let { brief(it).ifBlank { null } }
                                ?: item.duration?.takeIf { it > 0 }?.let { Clock.minutes(it) }).joinToString(" · "), explicit),
                                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                                inlineContent = ExplicitMark)
                        }
                        Spacer(Modifier.width(10.dp))
                        if (e != null) RowAction(e, nav)
                        else if (id != null) {
                            val get = { Actions.takeOne(show.feedUrl, read, item, get = true) { nav.open(it) } }
                            when (newMode) {
                                "asIs", "transcript" -> RoundButton(Words.of(R.string.home_row_get), get) { DownloadIcon() }
                                "chapters" -> RoundButton(Words.of(R.string.home_row_add_chapters), get) { ChapterListIcon(20.dp) }
                                else -> RoundButton(Words.of(R.string.home_row_edit), get) { ScissorsIcon() }
                            }
                        }
                    }
                    RowDivider()
                }
            }
        }
    }
}

/**
 * "12 explicit episodes hidden", at the top of a show's episodes while Settings › Clean listening hides them. It opens
 * that setting, so a show that's all explicit doesn't just look empty.
 */
@Composable
private fun ExplicitHiddenRow(n: Int, nav: Nav) {
    Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).clickable(role = androidx.compose.ui.semantics.Role.Button) { nav.open(Screen.SettingsClean) }
        .padding(start = Space.Margin, end = Space.DividerEnd), verticalAlignment = Alignment.CenterVertically) {
        TextMMD(Words.many(R.plurals.home_explicit_hidden, n, Words.number(n)),
            style = MaterialTheme.typography.bodyMedium)
    }
    RowDivider()
}

/** "AI edits · Ask me · up to 3 in My Feed", for the top of a show's page. */
fun showSummary(p: app.clearcast.android.model.Podcast): String {
    val mode = modeNow(p)
    val limit = p.rules.feedLimit ?: ClearcastApp.settings.v.feedLimit
    return listOfNotNull(
        modeName(mode),
        policyLabel(p.rules.newEpisodes, mode),
        if (p.rules.newEpisodes == "ignore") null else if (limit < 0) Words.of(R.string.home_feed_no_limit) else Words.many(R.plurals.home_feed_up_to, limit, Words.number(limit)),
    ).joinToString(" · ")
}

/** How the show's episodes are handled now: as is until its AI is set up, whatever its Editing choice (it keeps that). */
private fun modeNow(p: app.clearcast.android.model.Podcast) = app.clearcast.android.edit.WorkService.rulesNow(p.rules, p.language).mode

private fun modeName(mode: String) = when (mode) {
    "asIs" -> Words.of(R.string.home_mode_as_is); "chapters" -> Words.of(R.string.home_mode_chapters)
    "transcript" -> Words.of(R.string.home_mode_transcript); else -> Words.of(R.string.home_mode_ai)
}

/**
 * A show's settings, like Mudita's Settings: a short list, each row opening its own screen with the
 * choices on it. Unsubscribe is the last row.
 */
@Composable
fun ShowSettingsScreen(nav: Nav, id: String) {
    val data by ClearcastApp.lib.state.collectAsState()
    val settings by ClearcastApp.settings.values.collectAsState()
    val p = data.podcasts.firstOrNull { it.id == id } ?: return GonePage(Words.of(R.string.home_show_settings), nav)
    val r = p.rules
    SettingsPage(Words.of(R.string.home_show_settings), nav) {
        item { TextMMD(p.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = Space.Margin, end = Space.Margin, top = 12.dp, bottom = 4.dp)) }
        item { SettingsLink(Words.of(R.string.home_show_editing), modeName(r.mode)) { nav.open(Screen.ShowSettingsPart(id, "editing")) } }
        item {
            val limit = r.feedLimit ?: settings.feedLimit
            SettingsLink(Words.of(R.string.home_show_new_episodes), policyLabel(r.newEpisodes) + if (r.newEpisodes == "ignore") "" else " · " +
                (if (limit < 0) Words.of(R.string.home_feed_all) else Words.many(R.plurals.home_feed_up_to, limit, Words.number(limit)))) {
                nav.open(Screen.ShowSettingsPart(id, "episodes"))
            }
        }
        // Only an AI-edited show has cuts to choose.
        if (r.mode == "edit") item {
            val n = Kinds.all.count { it in r.skipKinds }
            SettingsLink(Words.of(R.string.home_show_what_to_cut), Words.many(R.plurals.home_cut_kinds, Kinds.all.size, Words.number(n), Words.number(Kinds.all.size)) +
                if (r.customInstructions.isNotBlank()) " · " + Words.of(R.string.home_your_instructions) else "") {
                nav.open(Screen.ShowSettingsPart(id, "cuts"))
            }
        }
        item {
            val speed = r.speed?.let { if (it == 1f) Words.of(R.string.home_speed_normal) else speedText(it) } ?: Words.of(R.string.home_speed_usual)
            val clean = if (r.cleanListening ?: settings.cleanListening) Words.of(R.string.home_clean) else Words.of(R.string.home_not_clean)
            SettingsLink(Words.of(R.string.home_show_listening), "$speed · $clean") { nav.open(Screen.ShowSettingsPart(id, "listening")) }
        }
        item {
            // Tap twice; Undo still applies.
            var confirm by remember { mutableStateOf(false) }
            LaunchedEffect(confirm) { if (confirm) { kotlinx.coroutines.delay(4000); confirm = false } }
            ActionRow(if (confirm) Words.of(R.string.home_unsubscribe_confirm) else Words.of(R.string.home_unsubscribe)) { if (confirm) { nav.home(); Actions.deleteShow(p) } else confirm = true }
        }
    }
}

/** One part of a show's settings, as plain lists of choices and switches. */
@Composable
fun ShowSettingsPartScreen(nav: Nav, id: String, part: String) {
    val data by ClearcastApp.lib.state.collectAsState()
    val settings by ClearcastApp.settings.values.collectAsState()
    val p = data.podcasts.firstOrNull { it.id == id } ?: return GonePage(Words.of(R.string.home_show_settings), nav)
    val lib = ClearcastApp.lib
    val routes by lib.playlistRoutes.collectAsState()
    val r = p.rules
    when (part) {
        "editing" -> SettingsPage(Words.of(R.string.home_show_editing), nav) {
            choices(Words.of(R.string.home_editing_this_show), listOf(
                Triple("edit", Words.of(R.string.home_mode_ai), Words.of(R.string.home_mode_ai_detail)),
                Triple("chapters", Words.of(R.string.home_mode_chapters), Words.of(R.string.home_mode_chapters_detail)),
                Triple("transcript", Words.of(R.string.home_mode_transcript), Words.of(R.string.home_mode_transcript_detail)),
                Triple("asIs", Words.of(R.string.home_mode_as_is), Words.of(R.string.home_mode_as_is_detail)),
            )) { (v, label, detail) ->
                ChoiceRow(label, r.mode == v, detail) {
                    lib.updateRules(id) { it.withMode(v) }
                    ClearcastApp.player.ui.value.episodeId?.let { ClearcastApp.player.refreshSkips(it) }
                    // What was waiting for AI setup may need only transcription now.
                    WorkService.kick(ClearcastApp.app)
                }
            }
            if (r.aiEnabled) choices(Words.of(R.string.home_chapters_title), listOf("whenMissing" to Words.of(R.string.home_chapters_when_missing),
                    "always" to Words.of(R.string.home_chapters_always), "never" to Words.of(R.string.home_chapters_never))) { (v, label) ->
                ChoiceRow(label, r.chapterMode == v) {
                    lib.updateRules(id) { it.copy(chapterMode = v) }
                    ClearcastApp.player.ui.value.episodeId?.let { ClearcastApp.player.refreshSkips(it) }
                }
            }
        }
        "episodes" -> SettingsPage(Words.of(R.string.home_show_new_episodes), nav) {
            choices(Words.of(R.string.home_when_one_comes_out), listOf(
                Triple("autoEdit", Words.of(R.string.home_policy_automatic), Words.of(when (r.mode) {
                    "asIs" -> R.string.home_new_auto_as_is; "chapters" -> R.string.home_new_auto_chapters
                    "transcript" -> R.string.home_new_auto_transcript; else -> R.string.home_new_auto_edit
                })),
                Triple("ask", Words.of(R.string.home_policy_ask), Words.of(R.string.home_new_ask_detail)),
                Triple("ignore", Words.of(R.string.home_policy_ignore), Words.of(R.string.home_new_ignore_detail)),
            )) { (v, label, detail) -> ChoiceRow(label, r.newEpisodes == v, detail) { lib.updateRules(id) { it.copy(newEpisodes = v) } } }
            if (r.newEpisodes != "ignore") choices(Words.of(R.string.home_most_in_feed), listOf<Int?>(null, 1, 3, 5, -1)) { n ->
                ChoiceRow(if (n == null) Words.of(R.string.home_usual_value, limitLabel(settings.feedLimit)) else limitLabel(n), r.feedLimit == n) { lib.updateRules(id) { it.copy(feedLimit = n) } }
            }
            // New episodes that reach My Feed also go into this playlist; nothing extra is downloaded.
            val chosen = data.playlists.firstOrNull { it.id == routes[id] }
            if (data.playlists.isEmpty()) item { Column { SectionTitle(Words.of(R.string.home_also_playlist)); Note(Words.of(R.string.home_also_playlist_none)) } }
            else {
                choices(Words.of(R.string.home_also_playlist), listOf(null) + data.playlists) { pl ->
                    ChoiceRow(pl?.name ?: Words.of(R.string.home_playlist_none), chosen?.id == pl?.id) { lib.routeShow(id, pl?.id) }
                }
                if (chosen != null) item { ActionRow(Words.of(R.string.home_add_existing)) { lib.addExistingToRoute(id); Feedback.show(Words.of(R.string.home_added_to, chosen.name)) } }
            }
        }
        "cuts" -> SettingsPage(Words.of(R.string.home_show_what_to_cut), nav) {
            for (k in Kinds.all) item {
                SwitchRow(Kinds.label(k), checked = k in r.skipKinds) { on -> lib.updateRules(id) { it.copy(skipKinds = if (on) it.skipKinds + k else it.skipKinds - k) } }
                RowDivider()
            }
            item {
                SettingsLink(Words.of(R.string.home_show_instructions), if (r.customInstructions.isBlank()) Words.of(R.string.home_none_yet)
                    else r.customInstructions.trim().length.let { Words.many(R.plurals.home_characters, it, Words.number(it)) }) {
                    nav.open(Screen.Instructions(id))
                }
            }
            if (r.lessons.isNotEmpty()) {
                item(heading = true) { SectionTitle(Words.of(R.string.home_learned)) }
                items(r.lessons.reversed()) { l ->
                    Column(Modifier.fillMaxWidth().padding(start = Space.Margin, end = Space.Margin, top = 8.dp, bottom = 8.dp)) {
                        TextMMD(l.summary, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        TextMMD(l.episodeTitle, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    RowDivider()
                }
                item { ActionRow(Words.of(R.string.home_forget)) { app.clearcast.android.Learn.forget(id); Feedback.show(Words.of(R.string.home_forgotten)) } }
            }
        }
        else -> SettingsPage(Words.of(R.string.home_show_listening), nav) {
            choices(Words.of(R.string.home_speed), listOf<Float?>(null, 1f, 1.2f, 1.5f, 1.8f, 2f)) { s ->
                ChoiceRow(when (s) {
                    null -> Words.of(R.string.home_usual_value, if (settings.speed == 1f) Words.of(R.string.home_speed_normal) else speedText(settings.speed))
                    1f -> Words.of(R.string.home_speed_normal); else -> speedText(s)
                }, r.speed == s) {
                    lib.updateRules(id) { it.copy(speed = s) }
                }
            }
            choices(Words.of(R.string.home_always_skip), listOf(true, false)) { first ->
                if (first) StepRow(Words.of(R.string.home_skip_first), secondsShort(r.skipIntroSeconds.toInt()), { lib.updateRules(id) { it.copy(skipIntroSeconds = maxOf(0.0, it.skipIntroSeconds - 5)) } },
                    { lib.updateRules(id) { it.copy(skipIntroSeconds = it.skipIntroSeconds + 5) } })
                else StepRow(Words.of(R.string.home_skip_last), secondsShort(r.skipOutroSeconds.toInt()), { lib.updateRules(id) { it.copy(skipOutroSeconds = maxOf(0.0, it.skipOutroSeconds - 5)) } },
                    { lib.updateRules(id) { it.copy(skipOutroSeconds = it.skipOutroSeconds + 5) } })
            }
            item {
                SwitchRow(Words.of(R.string.home_clean_listening), Words.of(R.string.home_clean_listening_detail), r.cleanListening ?: settings.cleanListening) { on -> Actions.setShowCleanListening(id, on) }
                RowDivider()
            }
            item {
                SwitchRow(Words.of(R.string.home_christian), Words.of(R.string.home_christian_detail), r.scripture) { on ->
                    lib.updateRules(id) { it.copy(scripture = on) }
                    if (on) Actions.findScripture(id)
                }
                RowDivider()
            }
            if (r.scripture) item {
                SwitchRow(Words.of(R.string.home_scripture_mode), Words.of(R.string.home_scripture_mode_detail), r.scriptureMode) { on -> lib.updateRules(id) { it.copy(scriptureMode = on) } }
                RowDivider()
            }
        }
    }
}

/** "15 s", for the seconds always skipped. */
private fun secondsShort(n: Int) = Words.many(R.plurals.home_seconds_short, n, Words.number(n))

/** A label, its value, and − and + keys (5 seconds each). */
@Composable
private fun StepRow(label: String, value: String, minus: () -> Unit, plus: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).padding(start = Space.Margin, end = Space.DividerEnd), verticalAlignment = Alignment.CenterVertically) {
        TextMMD(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        SquareKey(Words.of(R.string.home_five_seconds_less), onClick = minus) { TextMMD("−", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        TextMMD(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.width(64.dp))
        SquareKey(Words.of(R.string.home_five_seconds_more), onClick = plus) { TextMMD("+", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
    }
    RowDivider()
}

/**
 * An episode's show and day, then its status: on one line when they fit, else the status on a line of its own, with no
 * dot left hanging at the end of the first.
 */
@Composable
private fun EpisodeFacts(where: androidx.compose.ui.text.AnnotatedString, status: String) {
    val style = MaterialTheme.typography.labelMedium
    androidx.compose.ui.layout.Layout({
        TextMMD(where, style = style, inlineContent = ExplicitMark)
        if (status.isNotBlank()) {
            TextMMD(" · $status", style = style)
            TextMMD(status, style = style)
        }
    }) { parts, constraints ->
        val free = constraints.copy(minWidth = 0, minHeight = 0)
        val one = parts.first().maxIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) + (parts.getOrNull(1)?.maxIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) ?: 0)
        val shown = if (parts.size == 1) listOf(parts[0].measure(free)) else if (one <= constraints.maxWidth) listOf(parts[0].measure(free), parts[1].measure(free)) else listOf(parts[0].measure(free), parts[2].measure(free))
        val side = shown.size == 2 && one <= constraints.maxWidth
        layout(constraints.maxWidth, if (side) shown.maxOf { it.height } else shown.sumOf { it.height }) {
            shown[0].place(0, 0)
            shown.getOrNull(1)?.let { if (side) it.place(shown[0].width, 0) else it.place(0, shown[0].height) }
        }
    }
}

/**
 * What else can be done here, from a header's ⋯: one row each at the foot of the screen, over the page, under Mudita's
 * thick line. A tap above it or the phone's back key closes it.
 */
@Composable
private fun BoxScope.ActionSheet(actions: List<Pair<String, () -> Unit>>, close: () -> Unit) {
    androidx.activity.compose.BackHandler { close() }
    Box(Modifier.matchParentSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClickLabel = Words.of(R.string.common_close)) { close() })
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(androidx.compose.ui.graphics.Color.White)
        .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}) {
        Box(Modifier.fillMaxWidth().height(Space.Rule).background(androidx.compose.ui.graphics.Color.Black))
        actions.forEachIndexed { i, (label, act) ->
            if (i > 0) Dotted(Modifier.padding(horizontal = Space.Margin))
            Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).clickable(role = androidx.compose.ui.semantics.Role.Button) { close(); act() }
                .padding(horizontal = Space.Margin), verticalAlignment = Alignment.CenterVertically) { TextMMD(label, style = MaterialTheme.typography.titleMedium) }
        }
    }
}

/**
 * What an episode's edit saves: the time its cuts skip and the swear words it mutes, on one bold line (the author: one of
 * the great feelings of the app; the total is in Settings › About). It was two lines, the first as big as the title,
 * until the page began with what the episode is about (Dec 10).
 */
@Composable
private fun SavedTally(seconds: Double, words: Int?, swearLine: Boolean) {
    val saved = when {
        seconds < 1 -> ""
        seconds < 60 -> Math.round(seconds).toInt().let { Words.many(R.plurals.home_sec_saved, it, Words.number(it)) }
        else -> Words.of(R.string.home_time_saved, app.clearcast.android.model.Clock.minutes(seconds))
    }
    // Empty while the count is worked out.
    val swears = when (words) { null -> ""; 0 -> Words.of(R.string.home_no_swear_words); else -> Words.many(R.plurals.home_swear_words_muted, words, Words.number(words)) }
    TextMMD(listOf(saved, if (swearLine || saved.isEmpty()) swears else "").filter { it.isNotEmpty() }.joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().padding(start = Space.Margin, end = Space.Margin, top = 2.dp, bottom = 14.dp))
}

/** Long enough for the panel to have finished the page's first draw (about 0.3 s from the tap). */
private const val REST_OF_PAGE_MS = 350L

/**
 * The last few pages' show notes, split into paragraphs. Coming back to a page, it has to be as long as when it was
 * left in its first draw, or it can't keep its place further down.
 */
private val noteParagraphs = android.util.LruCache<String, List<List<Html.Piece>>>(8)

/** How long a set of cuts covers, overlaps counted once. */
private fun covered(skips: List<app.clearcast.android.play.Skip>): Double {
    var total = 0.0
    var reach = Double.NEGATIVE_INFINITY
    for (s in skips.sortedBy { it.start }) if (s.end > reach) { total += s.end - maxOf(s.start, reach); reach = s.end }
    return total
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EpisodeScreen(nav: Nav, id: String) {
    val data by ClearcastApp.lib.state.collectAsState()
    val version by ClearcastApp.lib.analysisVersion.collectAsState()
    val e = data.episodes[id] ?: return GonePage(Words.of(R.string.home_episode_title), nav)
    val p = data.podcasts.firstOrNull { it.id == e.podcastId }
    // The edit, and everything worked out from its transcript, come in off the main thread: over a long episode that
    // took longer than drawing the page, and a tap mustn't wait for what's mostly further down it.
    // The producers do set value; lint's check misreads them under the K2 compiler.
    @android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
    val a by produceState(ClearcastApp.lib.shownIfLoaded(id), version, e.localFile) { value = withContext(Dispatchers.IO) { ClearcastApp.lib.shown(id) } }
    // As is until its AI is set up: then there's nothing to edit, and no AI rows.
    val rules = p?.rules?.let(app.clearcast.android.edit.WorkService::rulesNow)
    val notes by ClearcastApp.lib.notes.collectAsState()
    LaunchedEffect(Unit) { ClearcastApp.lib.readNotesNow() }
    val playerUi by ClearcastApp.player.loaded.collectAsState()
    val playingThis = playerUi.episodeId == e.id && playerUi.playing
    val settings by ClearcastApp.settings.values.collectAsState()
    // What this episode's edit saves: the time its cuts skip (quick), and the swear words it mutes. Until the edit is
    // read, what the row knows, so the page doesn't change shape when it arrives.
    val savedTime = remember(a, rules, settings.autoSkip) {
        if (a == null) (if (settings.autoSkip && rules?.mode == "edit") e.state.savedSeconds else 0.0) else covered(ClearcastApp.player.skipsFor(e))
    }
    val clean = remember(e.cleanListening, rules, settings.cleanListening) { Actions.isClean(e) }
    val firstCount = remember(a, clean, settings.muteGodsName) { ClearcastApp.player.cachedMutes(e)?.size }
    @android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
    val muted by produceState(firstCount, version, clean, settings.muteGodsName) {
        value = if (!clean) 0 else withContext(Dispatchers.Default) { ClearcastApp.player.mutesFor(e).size }
    }
    val swearLine = clean && (a?.transcript?.isNotEmpty() ?: e.state.isDone)
    @android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
    val content by produceState(a?.let { contentIfKnown(it) }, a) { value = a?.takeIf { it.transcript.isNotEmpty() }?.let { withContext(Dispatchers.Default) { Content(it) } } }
    val noteText = notes?.get(e.id).orEmpty()
    @android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
    val paragraphs by produceState(noteParagraphs.get(noteText) ?: emptyList(), noteText) {
        value = withContext(Dispatchers.Default) { noteParagraphs.get(noteText) ?: Html.paragraphs(noteText).also { noteParagraphs.put(noteText, it) } }
    }
    // Links in show notes (Settings › Display): off, plain text with the web addresses left out.
    val linksOn = ClearcastApp.settings.values.collectAsState().value.notesLinks
    val shownNotes = remember(paragraphs, linksOn) { if (linksOn) paragraphs else Html.withoutLinks(paragraphs) }
    // The first page first: its cuts, chapters and show notes (which can be a hundred rows) join just after the panel
    // has drawn it, so the tap waits for none of them. Saved, so coming back to the page finds its place further down.
    var rest by rememberSaveable(id) { mutableStateOf(false) }
    LaunchedEffect(id) { if (!rest) { kotlinx.coroutines.delay(REST_OF_PAGE_MS); rest = true } }
    // The one filled button: Play, or what makes the episode playable. Transcript only plays at once, from the web until
    // it's downloaded; its transcript is made behind it. So does As is (and every show while AI isn't set up), like any
    // podcast player: with Download on Wi-Fi only, mobile data would otherwise leave a new episode unplayable until Wi-Fi (1.0.27).
    val playable = e.isDownloaded || rules?.mode == "transcript" || rules?.mode == "asIs"
    // The work this episode can have done to it, if any.
    val work: Pair<String, () -> Unit>? = when {
        e.state.isBusy -> Words.of(when (rules?.mode) { "transcript" -> R.string.home_stop_transcribing; "asIs" -> R.string.home_stop_download; else -> R.string.home_stop_editing }) to { Actions.stopEditing(e); Unit }
        rules?.mode == "chapters" -> Words.of(if (e.state.isDone) R.string.home_redo_chapters else R.string.home_row_add_chapters) to { Actions.requestEdit(e); Unit }
        // Transcript only makes its transcript by itself (downloaded, or played); after a failure, it can be asked again.
        rules?.mode == "transcript" && e.state.kind == "failed" -> Words.of(R.string.common_try_again) to { Actions.requestEdit(e); Unit }
        rules?.aiEnabled != false -> Words.of(if (e.state.isDone) R.string.home_edit_again else R.string.home_edit_with_ai) to { Actions.requestEdit(e); Unit }
        !e.isDownloaded -> Words.of(R.string.home_download) to { Actions.requestEdit(e); Unit }
        else -> null
    }
    // Once it's been done, doing it again goes behind ⋯ with the rest, and the page is about the episode (the author, Dec 10).
    val again = work?.takeIf { e.state.isDone && !e.state.isBusy }
    val offer = work?.takeIf { again == null }
    var menu by remember(id) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize()) {
        // A short title, as in Mudita's headers; the show's name goes with the episode's facts below.
        Bar(Words.of(R.string.home_episode_title), nav) {
            PressIcon(Words.of(R.string.player_more_options), { menu = !menu }) { MoreIcon(28.dp) }
        }
        PagedColumn(Modifier.fillMaxSize(), expectBar = true, settled = rest) {
            item {
                Column(Modifier.padding(start = Space.Margin, end = Space.Margin, top = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextMMD(e.title, style = MaterialTheme.typography.titleLarge)
                    EpisodeFacts(withExplicit(listOf(p?.title?.let { shortShowName(it) }.orEmpty(), shortDate(e.pubDate)).filter { it.isNotBlank() }.joinToString(" · "), e.explicit),
                        status(e, withSaved = savedTime < 1))
                    // While this episode plays, it's Pause (Resume there would load it again).
                    if (playable) ButtonMMD(onClick = { if (playingThis) ClearcastApp.player.toggle() else { Actions.play(e); nav.open(Screen.Playing) } },
                        modifier = Modifier.padding(top = 6.dp)) {
                        TextMMD(Words.of(if (playingThis) R.string.common_pause else if (e.isInProgress) R.string.common_resume else R.string.common_play))
                    } else if (offer != null) ButtonMMD(onClick = offer.second, modifier = Modifier.padding(top = 6.dp)) { TextMMD(offer.first) }
                }
            }
            if (savedTime >= 1 || (muted ?: 0) > 0) item { SavedTally(savedTime, muted, swearLine) }
            val summary = a?.summary?.trim().orEmpty()
            if (playable && offer != null) item {
                Dotted(Modifier.padding(start = Space.Margin, end = Space.DividerEnd))
                ActionRow(offer.first, offer.second)
            } else if (summary.isNotEmpty()) item { Dotted(Modifier.padding(start = Space.Margin, end = Space.DividerEnd)) }
            // What it's about, on the first page; what doesn't fit goes on over the page at a whole line.
            if (summary.isNotEmpty()) item {
                PagedText(androidx.compose.ui.text.AnnotatedString(summary), MaterialTheme.typography.bodyMedium, top = 14.dp, bottom = 14.dp)
            }
            item { Hairline() }
            val a = a.takeIf { rest }
            // A row each, so a page can turn between them.
            content?.takeIf { rest }?.let { c ->
                item(heading = true) { SectionTitle(Words.of(R.string.home_in_this_episode)) }
                items(c.rows) { (label, detail) -> Box(Modifier.padding(horizontal = Space.Margin)) { ContentRow(label, detail) } }
                item { Hairline(Modifier.padding(top = 8.dp)) }
            }
            if (a != null && rules != null && a.segments.isNotEmpty()) {
                item(heading = true) {
                    SectionTitle(Words.of(R.string.home_cuts))
                    Note(Words.of(R.string.home_cuts_note))
                }
                items(a.segments, key = { it.id }) { s ->
                    val cut = s.isSkipped(rules)
                    // One control: the cut's name, time and kind are read with its switch.
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = cut, role = Role.Switch) { Actions.setCut(id, s.id, it) }
                        .padding(horizontal = Space.Margin, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            TextMMD(s.shownLabel, style = MaterialTheme.typography.bodyMedium, textDecoration = if (cut) TextDecoration.LineThrough else null)
                            TextMMD("${Clock.format(s.start)}–${Clock.format(s.end)} · ${Kinds.short(s.kind)}" +
                                (if (s.byRequest) " · " + Words.of(R.string.home_your_instructions) else ""), style = MaterialTheme.typography.labelMedium)
                        }
                        SwitchMMD(checked = cut, onCheckedChange = null)
                    }
                }
            }
            // A Christian show's readings, as passages; tap one to play from there.
            val passages = if (rules?.scripture == true && a != null) app.clearcast.android.model.Scripture.passages(a.scripture) else emptyList()
            if (passages.isNotEmpty()) {
                item(heading = true) { SectionTitle(Words.of(R.string.home_scripture_title)) }
                items(passages) { ps ->
                    Row(Modifier.fillMaxWidth().clickable {
                        if (ClearcastApp.player.ui.value.episodeId != id) Actions.play(e)
                        ClearcastApp.player.seek(ps.start)
                        nav.open(Screen.Playing)
                    }.padding(horizontal = Space.Margin, vertical = 8.dp)) {
                        TextMMD(Clock.format(ps.start), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 12.dp))
                        TextMMD(ps.reference + if (ps.translation.isNotBlank()) " · ${ps.translation}" else "", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (a != null && rules != null) {
                val chapters = a.chapters(rules.chapterMode)
                if (chapters.isNotEmpty()) {
                    item(heading = true) { SectionTitle(Words.of(R.string.home_chapters_title)) }
                    // The times make one column as wide as the longest, so the titles line up past 9:59 and 59:59.
                    val widest = chapters.map { Clock.format(it.start) }.maxBy { it.length }.replace(Regex("\\d"), "0")
                    items(chapters) { c ->
                        Row(Modifier.fillMaxWidth().clickable {
                            if (ClearcastApp.player.ui.value.episodeId != id) Actions.play(e)
                            ClearcastApp.player.seek(c.start)
                            nav.open(Screen.Playing)
                        }.padding(horizontal = Space.Margin, vertical = 8.dp)) {
                            Box(Modifier.padding(end = 12.dp)) {
                                TextMMD(widest, style = MaterialTheme.typography.labelLarge, color = androidx.compose.ui.graphics.Color.Transparent,
                                    modifier = Modifier.clearAndSetSemantics {})
                                TextMMD(Clock.format(c.start), style = MaterialTheme.typography.labelLarge)
                            }
                            TextMMD(c.title, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            // One item per paragraph, so the scroll indicator reflects the real length.
            if (rest && shownNotes.isNotEmpty()) item(heading = true) { SectionTitle(Words.of(R.string.home_show_notes)) }
            if (rest) items(shownNotes) { para ->
                val ctx = androidx.compose.ui.platform.LocalContext.current
                PagedText(remember(para) { notesText(para) { url -> openLink(ctx, url) } }, MaterialTheme.typography.bodySmall, top = 4.dp, bottom = 4.dp)
            }
        }
    }
        if (menu) ActionSheet(listOfNotNull(
            again,
            if (e.isDownloaded) Words.of(R.string.home_remove_download) to { Actions.removeDownload(e); Unit } else null,
            Words.of(if (e.played) R.string.home_mark_unplayed else R.string.home_mark_played) to { Actions.markPlayed(e, !e.played); Unit },
        )) { menu = false }
    }
}

/** Show notes with their links underlined (black, like everything else on E Ink). */
private fun notesText(pieces: List<Html.Piece>, open: (String) -> Unit) = androidx.compose.ui.text.buildAnnotatedString {
    val style = androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(textDecoration = TextDecoration.Underline))
    for (p in pieces) {
        val url = p.url
        if (url == null) append(p.text)
        else withLink(androidx.compose.ui.text.LinkAnnotation.Url(url, style) { open(url) }) { append(p.text) }
    }
}

/** Opens a link in whatever app takes it; with none, copies it. */
private fun openLink(ctx: android.content.Context, url: String) {
    // Web and email links only: show notes can carry any kind of link (review 8.11).
    val scheme = android.net.Uri.parse(url).scheme?.lowercase()
    if (scheme !in setOf("http", "https", "mailto")) return
    try {
        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
    } catch (_: Exception) {
        ctx.getSystemService(android.content.ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText(Words.of(R.string.home_link_clip), url))
        Feedback.show(Words.of(R.string.home_no_app_links))
    }
}

/** One thing to do, as a plain row (no button outline), with its dotted line. */
@Composable
private fun ActionRow(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
        .padding(start = Space.Margin, end = Space.DividerEnd), verticalAlignment = Alignment.CenterVertically) {
        TextMMD(label, style = MaterialTheme.typography.bodyMedium)
    }
    RowDivider()
}
