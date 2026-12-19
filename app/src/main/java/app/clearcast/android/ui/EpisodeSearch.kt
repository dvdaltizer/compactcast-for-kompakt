package app.clearcast.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.SearchFold
import com.mudita.mmd.components.text.TextMMD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Search your shows (1.0.58, a listener on Mudita's forum, who had it in the Radio app): every episode of the shows you
 * follow, older ones in the archive too, found by a word in its title, its show's name or its show notes. Each word typed
 * must begin a word there, accents aside, as in Settings' search. Matches in the title or show come first, then those
 * found only in the notes, each newest first.
 *
 * Nothing is prepared when search opens. Titles and show names are made searchable in a moment, and the show notes were
 * made searchable as they arrived ([app.clearcast.android.model.SearchNotes]): only their file is read, off to the side,
 * while titles can already be searched. The first version read every episode's notes through each time search opened,
 * many seconds on the Kompakt (the author: "dang second search is slow too").
 */
object EpisodeSearch {
    class Entry(val id: String, val pub: Long, val head: String, val notes: String)

    /** The most results shown: a word like "the" finds thousands, and a page holds four. */
    const val MAX = 100

    /**
     * Every episode you could be looking for, with its title and its show's name as searchable words, and its show notes
     * from [notes] when they're in (null: titles only, for the moment before their file is read).
     */
    suspend fun entries(notes: Map<String, String>?): List<Entry> = withContext(Dispatchers.Default) {
        val lib = ClearcastApp.lib
        lib.awaitArchive()
        val data = lib.data
        val shows = data.podcasts.filter { it.followed }.associate { it.id to SearchFold.fold(it.title) }
        data.episodes.values.mapNotNull { e ->
            val show = shows[e.podcastId] ?: return@mapNotNull null
            if (lib.hidesExplicit(e)) return@mapNotNull null
            Entry(e.id, e.pubDate, SearchFold.fold(e.title) + show, notes?.get(e.id).orEmpty())
        }
    }

    /** The ids [query] finds in [index], best first (see the object's note). */
    fun search(index: List<Entry>, query: String): List<String> {
        val typed = SearchFold.typed(query)
        if (typed.isEmpty()) return emptyList()
        val inTitle = ArrayList<Entry>()
        val inNotes = ArrayList<Entry>()
        for (e in index) {
            if (typed.all { e.head.contains(it) }) inTitle += e
            else if (typed.all { e.head.contains(it) || e.notes.contains(it) }) inNotes += e
        }
        return (inTitle.sortedByDescending { it.pub } + inNotes.sortedByDescending { it.pub }).take(MAX).map { it.id }
    }
}

@Composable
fun EpisodeSearchScreen(nav: Nav) {
    var query by rememberSaveable { mutableStateOf("") }
    val data by ClearcastApp.lib.state.collectAsState()
    val settings by ClearcastApp.settings.values.collectAsState()
    // Titles first, at once; the show notes join when their file is read (a fraction of a second). Only a library from
    // before search existed has to be read through, once, and says so while it is.
    var index by remember { mutableStateOf<List<EpisodeSearch.Entry>?>(null) }
    var preparing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        index = EpisodeSearch.entries(null)
        val titles = android.os.SystemClock.elapsedRealtime() - t0
        val notes = ClearcastApp.lib.searchNotesIndex { preparing = true }
        index = EpisodeSearch.entries(notes)
        preparing = false
        android.util.Log.i("Clearcast", "Search: ${index?.size} episodes, titles ready in $titles ms, notes in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
    }
    // A moment after the last letter, off the main thread, so typing never waits on the search.
    var results by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(query, index) {
        val i = index ?: return@LaunchedEffect
        if (query.isBlank()) { results = null; return@LaunchedEffect }
        delay(250)
        val t0 = android.os.SystemClock.elapsedRealtime()
        val found = withContext(Dispatchers.Default) { EpisodeSearch.search(i, query) }
        android.util.Log.i("Clearcast", "Search: ${found.size} found in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
        results = found
    }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val field = remember { FocusRequester() }
    fun putKeyboardAway() { keyboard?.hide(); focus.clearFocus() }

    // Ready to type at once, unless this is coming back from a result.
    LaunchedEffect(Unit) { if (query.isEmpty()) runCatching { field.requestFocus() } }
    // Once the keyboard goes, the box lets go too, so its cursor doesn't blink on E Ink (as in Settings' search).
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        var had = false
        val watch = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            val up = androidx.core.view.ViewCompat.getRootWindowInsets(view)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
            if (up) had = true else if (had) { had = false; focus.clearFocus() }
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(watch)
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(watch) }
    }

    Column(Modifier.fillMaxSize()) {
        // The header's place, the same height: ← and the box, as in Mudita's Notes and Settings' search.
        Row(Modifier.zIndex(1f).fillMaxWidth().height(Space.Header).padding(end = Space.Margin), verticalAlignment = Alignment.CenterVertically) {
            BackSlot(Words.of(R.string.common_back), { putKeyboardAway(); nav.back() }, Modifier.fillMaxHeight())
            Row(Modifier.weight(1f).height(46.dp).border(2.25.dp, Color.Black, RoundedCornerShape(23.dp)).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Magnifier(20.dp)
                Box(Modifier.weight(1f).padding(start = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) TextMMD(Words.of(R.string.home_search_hint), style = MaterialTheme.typography.titleMedium, color = Color(0xFF8A8A8A),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(query, { query = it.replace("\n", "").take(60) }, singleLine = true,
                        textStyle = MaterialTheme.typography.titleMedium.copy(color = Color.Black),
                        cursorBrush = SolidColor(Color.Black),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { putKeyboardAway() }),
                        // A keyboard's Enter key (Bluetooth, or adb) puts the keyboard away and goes no further: its release
                        // reached ← once the focus had gone, and closed the screen (as Add a podcast found in 1.0.20).
                        modifier = Modifier.fillMaxWidth().focusRequester(field).semantics { contentDescription = Words.of(R.string.home_search_hint) }
                            .onPreviewKeyEvent { e ->
                                val enter = e.key == androidx.compose.ui.input.key.Key.Enter || e.key == androidx.compose.ui.input.key.Key.NumPadEnter
                                if (enter && e.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) putKeyboardAway()
                                enter
                            })
                }
            }
        }
        Box(Modifier.zIndex(1f).fillMaxWidth().height(Space.Rule).background(Color.Black))
        val found = results?.mapNotNull { data.episodes[it] }
        // A new list for each set of results, starting at the top. Search results follow the finger (1.0.67, see
        // Scrolling.kt); a finger moving them puts the keyboard away.
        androidx.compose.runtime.key(results) { ScrollLazyColumn(Modifier.weight(1f).fillMaxWidth(), onDrag = { putKeyboardAway() }) {
            when {
                // Only while a library from before search existed is read through, the once: titles already find things.
                preparing && found.isNullOrEmpty() -> item { Note(Words.of(R.string.home_search_reading), Modifier.padding(top = 8.dp)) }
                found != null && found.isEmpty() -> item { Note(Words.of(R.string.home_search_none), Modifier.padding(top = 8.dp)) }
                found != null -> items(found, key = { it.id }) { e -> EpisodeRow(e, nav, showPodcast = true, showDay = true, art = settings.feedLook == "art") }
            }
        } }
    }
}
