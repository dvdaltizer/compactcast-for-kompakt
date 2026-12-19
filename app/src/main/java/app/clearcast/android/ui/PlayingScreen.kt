package app.clearcast.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clearcast.android.Actions
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.Screen
import app.clearcast.android.feeds.Html
import app.clearcast.android.model.Clock
import app.clearcast.android.model.Episode
import app.clearcast.android.model.Podcast
import app.clearcast.android.play.PlayerHub
import com.mudita.mmd.components.chips.FilterChipMMD
import com.mudita.mmd.components.divider.HorizontalDividerMMD
import com.mudita.mmd.components.lazy.LazyColumnMMD
import com.mudita.mmd.components.switcher.SwitchMMD
import com.mudita.mmd.components.text.TextMMD
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.selection.toggleable

private enum class Sheet { Audio, Sleep, More, Notice }

/** What fills the middle of the player: the artwork (or scripture), the chapter list, or the transcript; Reading is the
 * transcript with the whole screen. */
private enum class Pane { Art, Chapters, Transcript, Scripture, Reading }

/**
 * Overcast's player, in Mudita black and white and sized for the Kompakt: one
 * fixed page. The chapter button swaps the artwork for the chapter list in
 * place, instantly (no slide, which smears on E Ink), while the chapter bar,
 * controls and bottom row stay exactly where they are.
 */
/** The pane to show when the player comes back from a screen opened over it (naming a speaker). */
private var reopenPane: Pane? = null

@Composable
fun PlayingScreen(nav: Nav) {
    val hub = ClearcastApp.player
    val ui by hub.ui.collectAsState()
    val data by ClearcastApp.lib.state.collectAsState()
    val version by ClearcastApp.lib.analysisVersion.collectAsState()
    val e = ui.episodeId?.let { data.episodes[it] }
    if (e == null) {
        // Nothing loaded any more (the episode ended or was deleted): fold back down.
        androidx.compose.runtime.LaunchedEffect(Unit) { nav.back() }
        return
    }
    val p = data.podcasts.firstOrNull { it.id == e.podcastId }
    // Artwork in the player (Settings › Display): off, the square shows the show and title in large words instead.
    val playerArt = ClearcastApp.settings.values.collectAsState().value.playerArt
    // Read off the main thread when it isn't loaded yet (it almost always is: the player loaded it), as the episode page
    // does: a long transcript's file took longer to read than drawing the screen (review 2.4).
    @android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
    val analysis by androidx.compose.runtime.produceState(ClearcastApp.lib.shownIfLoaded(e.id), e.id, version, e.localFile) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ClearcastApp.lib.shown(e.id) }
    }
    // A new episode's content notice comes first, over the paused player.
    val notice by Actions.notice.collectAsState()
    var sheet by remember(e.id) { mutableStateOf(if (notice?.episode == e.id) Sheet.Notice else null) }
    fun closeSheet() { if (sheet == Sheet.Notice) Actions.cancelNotice(notice?.id); sheet = null }
    androidx.compose.runtime.LaunchedEffect(notice?.id, e.id) {
        if (notice?.episode == e.id) sheet = Sheet.Notice else if (sheet == Sheet.Notice) sheet = null
    }
    androidx.compose.runtime.DisposableEffect(notice?.id) {
        val id = notice?.id
        onDispose { if (id != null) Actions.cancelNotice(id) }
    }
    // Back from naming a speaker, the transcript is open again where it was left.
    var pane by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(reopenPane ?: Pane.Art).also { reopenPane = null } }
    val chapters = pane == Pane.Chapters && ui.chapters.isNotEmpty()
    // From the pane alone, so the controls don't change size a moment later when the chapters arrive.
    val transcript = pane == Pane.Transcript || pane == Pane.Reading
    val reading = pane == Pane.Chapters || transcript
    // Where the transcript is being read, between its pane and reading mode; null while it follows the audio.
    var place by androidx.compose.runtime.saveable.rememberSaveable(e.id) { mutableStateOf<Double?>(null) }
    // Scripture you've paused on (the verse and its square), kept after the reading ends; and, after ×, the end of
    // the passage the card stays closed for.
    var hold by remember(e.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    var closedUntil by remember(e.id) { mutableDoubleStateOf(-1.0) }
    // A Christian show's readings, verse by verse and as passages ("Acts 28:1–6").
    val refs = if (p?.rules?.scripture == true) analysis?.scripture.orEmpty() else emptyList()
    val passages = remember(refs) { app.clearcast.android.model.Scripture.passages(refs) }
    // Each verse appears right as it's read, not at the player's next few-second update; a passage stays up a little
    // after the last word, so you can finish reading it.
    val marks = remember(refs, passages) { (refs.flatMap { listOf(it.start, it.end) } + passages.map { it.end + LINGER }).sorted() }
    val readAt = followPosition(ui, marks)
    // The passage being read, and its verse: between two verses of a passage, the last one stays (no flicker back to
    // the artwork for a breath between verses), and after the last one too, for a moment.
    val nowPassage = passages.indexOfLast { it.start <= readAt + 0.5 && readAt < it.end + LINGER }
    val now = if (refs.isEmpty()) null else app.clearcast.android.model.Scripture.at(refs, readAt)
        ?: passages.getOrNull(nowPassage)?.let { ps -> refs.subList(ps.first, ps.first + ps.count).lastOrNull { it.start <= readAt + 0.5 } }
    // Scripture mode (this show's readings as a full page, the size you last chose): the passage held on its page.
    val fullPage = p?.rules?.scriptureMode == true
    var readerHold by remember(e.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    val following = nowPassage >= 0 && now != null && now.start >= closedUntil
    val readerPassage = (readerHold?.first?.takeIf { it in passages.indices } ?: nowPassage.takeIf { following && fullPage })
        ?.takeIf { pane != Pane.Scripture && pane != Pane.Reading }
    /** ˄ / ˅: the size sticks for this show's readings; a held passage stays held at the new size. */
    fun setFullPage(on: Boolean) {
        if (p == null) return
        ClearcastApp.lib.updateRules(p.id) { it.copy(scriptureMode = on) }
        if (on) {
            hold?.let { h -> passages.indexOfFirst { h.first >= it.first && h.first < it.first + it.count } }?.takeIf { it >= 0 }?.let { readerHold = it to 0 }
            hold = null
        } else {
            readerHold?.let { h -> passages.getOrNull(h.first)?.let { hold = it.first to 0 } } // a re-edit can leave fewer passages (review 2.5)
            readerHold = null
        }
        Feedback.show(Words.of(if (on) R.string.player_scripture_mode_on else R.string.player_scripture_mode_off), 3)
    }
    fun closeScripture() { hold = null; readerHold = null; closedUntil = passageEnd(passages, ui.position) }
    fun followAgain() { hold = null; readerHold = null; closedUntil = -1.0 }
    // Back closes what's open first: a sheet, a reading (the page, or a card opened from Show scripture), another pane.
    BackHandler(sheet != null || pane != Pane.Art || readerPassage != null || hold != null) {
        if (sheet != null) closeSheet() else if (readerPassage != null || hold != null) closeScripture() else pane = Pane.Art
    }

    Box(Modifier.fillMaxSize()) {
        if (readerPassage != null) ScriptureReader(refs, passages, analysis?.transcript.orEmpty(), readerPassage, ui, readerHold?.second, canFollow = nowPassage >= 0,
            onHold = { k, page -> readerHold = k to page },
            onFollow = { followAgain() },
            onCollapse = { setFullPage(false) },
            onClose = { closeScripture() },
            onList = { pane = Pane.Scripture },
            modifier = Modifier.fillMaxSize().padding(bottom = 6.dp))
        // Reading mode has the whole screen once its pages are ready; until then the transcript stays up under it.
        else if (pane != Pane.Reading || !FullPage.on) Column(Modifier.fillMaxSize().padding(bottom = 6.dp)) {
            // One clock for the chapter bar and the playing chapter's row, so their times change in the same redraw.
            val clock = rememberPlaybackSeconds()
            if (pane == Pane.Chapters) {
                // The chapter list takes the artwork's place (and the title's), under Mudita's header: ← back to
                // the player, and the transcript one tap away when there is one.
                PaneHeader(Words.of(R.string.player_chapters), { pane = Pane.Art }) {
                    if (analysis?.transcript?.isNotEmpty() == true)
                        PressIcon(Words.of(R.string.player_transcript), { pane = Pane.Transcript }) { TranscriptIcon(26.dp) }
                }
                if (chapters) ChapterList(ui, e, analysis, passages, clock, Modifier.weight(1f).fillMaxWidth())
                // No chapters yet: what's happening (they fill in by themselves when the edit is done).
                else ProcessingNote(e, chapters = true, Modifier.weight(1f).fillMaxWidth())
                Hairline()
            } else if (transcript) {
                TranscriptPane(ui, e, analysis, place, Modifier.weight(1f).fillMaxWidth(), onClose = { place = null; pane = Pane.Art },
                    onRead = { place = it; pane = Pane.Reading },
                    onRename = { reopenPane = Pane.Transcript; nav.open(app.clearcast.android.Screen.SpeakerName(e.id, it)) })
                Hairline()
            } else if (pane == Pane.Scripture) {
                ScriptureList(passages, ui, Modifier.weight(1f).fillMaxWidth(),
                    onShow = { k ->
                        // At the size you use: its page in Scripture mode, otherwise the card.
                        if (fullPage) readerHold = k to 0 else hold = passages[k].first to 0
                        closedUntil = -1.0; pane = Pane.Art
                    },
                    onPlay = { k -> followAgain(); hub.seek(passages[k].start); if (!hub.player.isPlaying) hub.toggle(); pane = Pane.Art },
                    onClose = { pane = Pane.Art })
                Hairline()
                Spacer(Modifier.height(4.dp))
            } else {
                // ← back to the list, in the title's line rather than a header of its own, so the controls keep their room.
                // The line is a header's height, so ← sits exactly where it does on every other screen.
                Row(Modifier.fillMaxWidth().height(Space.Header), verticalAlignment = Alignment.CenterVertically) {
                    BackSlot(Words.of(R.string.common_back), { nav.back() }, Modifier.fillMaxHeight())
                    // Without the artwork the titles are in the middle, large, so they aren't said twice up here.
                    if (playerArt) Column(Modifier.weight(1f).padding(end = Space.Margin)) {
                        TextMMD((p?.let { shortShowName(it.title) } ?: ""), style = MaterialTheme.typography.labelSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextMMD(e.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp))
                    }
                }
                run {
                    // A Christian show's reading replaces the artwork while it's read; Skip Intro sits on top, like Netflix.
                    val held = hold?.takeIf { it.first in refs.indices }
                    val reading = held?.let { refs[it.first] } ?: now?.takeIf { it.start >= closedUntil }
                    // Closed with × while the passage is still being read: a pill brings it straight back.
                    val closedNow = reading == null && now != null
                    val intro = hub.skippableIntro(ui.position)
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Space.Margin, vertical = 18.dp), contentAlignment = Alignment.Center) {
                        if (reading != null) ScriptureCard(refs, refs.indexOf(reading), ui, held?.second, canFollow = nowPassage >= 0,
                            onHold = { i, page -> hold = i to page },
                            onFollow = { followAgain() },
                            onClose = { closeScripture() },
                            onExpand = { setFullPage(true) },
                            onList = { pane = Pane.Scripture },
                            modifier = Modifier.fillMaxSize())
                        else if (!playerArt) PlayerTitles(p?.title.orEmpty(), e.title, Modifier.fillMaxSize())
                        else Artwork(e.artworkUrl ?: p?.artworkUrl,
                            Modifier.sizeIn(maxWidth = 220.dp, maxHeight = 220.dp).fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
                        // Show scripture, always there over the artwork while the episode has scripture in it (the author, Nov 30):
                        // the passages read in it are one tap away at any time. While one you closed with × is still
                        // being read, it brings that one back. Top left, so it never meets Skip intro at the bottom right,
                        // however long the words are in the phone's language. The touch area takes in the 8 dp round it.
                        if (reading == null && passages.isNotEmpty()) {
                            TextMMD(Words.of(R.string.player_show_scripture), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                                modifier = Modifier.align(Alignment.TopStart)
                                    .clickable(role = androidx.compose.ui.semantics.Role.Button) { if (closedNow) closedUntil = -1.0 else pane = Pane.Scripture }
                                    .padding(8.dp)
                                    .background(Color.White, CircleShape).border(1.5.dp, Color.Black, CircleShape)
                                    .padding(horizontal = 14.dp, vertical = 6.dp))
                        }
                        if (intro != null) {
                            TextMMD(Words.of(when (intro.kind) { "themeSong" -> R.string.player_skip_theme; "outro" -> R.string.player_skip_outro; else -> R.string.player_skip_intro }),
                                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                                    .background(Color.White, CircleShape).border(1.5.dp, Color.Black, CircleShape)
                                    .clickable { hub.seek(intro.end) }.padding(horizontal = 14.dp, vertical = 6.dp))
                        }
                    }
                }
            }
            // Chapters and Transcript: the line under the list sits low, then the margin's own gap to the chapter name
            // (with the bar's 4 dp top, 16 dp, as at the screen's edges), so the list gets the room.
            if (reading) Spacer(Modifier.height(Space.Margin - 4.dp))
            ChapterBar(ui, clock, compact = reading, onChapters = { pane = if (pane == Pane.Chapters) Pane.Art else Pane.Chapters }, listOpen = chapters)
            // "Skipped ad · 1:20 · Play anyway", under the chapter list too.
            SkippedLine(ui)
            if (reading) {
                // Reading mode: just back, play or pause, forward, small, so the list gets the room.
                Transport(ui, 36)
            } else {
                Transport(ui, 46)
                Spacer(Modifier.height(10.dp))
                BottomBar(ui, transcript = pane == Pane.Transcript, onSheet = { sheet = it },
                    onTranscript = { pane = if (pane == Pane.Transcript) Pane.Art else Pane.Transcript })
            }
        }
        if (pane == Pane.Reading) TranscriptReader(ui, e, analysis, place, onClose = { place = it; pane = Pane.Transcript })
        sheet?.let { s ->
            SheetFrame(onDismiss = { closeSheet() }) {
                when (s) {
                    Sheet.Audio -> AudioSheet(ui, e, p)
                    Sheet.Sleep -> SleepSheet(ui) { sheet = null }
                    Sheet.More -> MoreSheet(e, nav, passages.size, onScripture = { pane = Pane.Scripture }) { sheet = null }
                    Sheet.Notice -> notice?.takeIf { it.episode == e.id }?.let { ticket -> NoticeSheet(e, analysis, ticket) { closeSheet() } }
                }
            }
        }
    }
}

/**
 * The playing episode's chapters, like Overcast's list: the current one fills
 * with grey as you listen, chapters you've listened through turn grey, and ones
 * you jumped past stay black. Tap one to play it from its start; untick to skip.
 */
@Composable
private fun ChapterList(ui: PlayerHub.Ui, e: Episode, analysis: app.clearcast.android.model.Analysis?,
                        passages: List<app.clearcast.android.model.Scripture.Passage>, clock: State<Double>, modifier: Modifier) {
    val hub = ClearcastApp.player
    // Opens with the chapter you're on second from the top (in one draw, not a draw and a jump). A plain
    // list with a Mudita-style scroll bar: Mudita's own list won't land on a chosen row near the end.
    val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, (ui.chapterIndex ?: 0) - 1))
    // 5 s after the last touch the list comes back to the chapter you're on, playing or paused.
    PagedLazyColumn(modifier, state = list, home = ui.chapterIndex) {
        itemsIndexed(ui.chapters, key = { i, c -> "chapter:${c.start}:$i" }) { i, c ->
            val (cs, ce) = ui.chapterRange(i)
            val checks = analysis?.fileName?.isNotEmpty() == true
            val on = analysis?.disabledChapterStarts?.none { kotlin.math.abs(it - c.start) < 0.5 } ?: true
            // Chapters are switched off in an edit's analysis: none yet (streaming, or As is before Get), no tick.
            val current = i == ui.chapterIndex
            val heard = !current && e.heardChapters.any { kotlin.math.abs(it - c.start) < 0.5 }
            val ink = Color.Black
            val gap = LocalRowGap.current
            // The current row follows the player each second, and the chapter bar's finger while it drags.
            val pos = if (current) scrubAt.value ?: clock.value else 0.0
            val frac = if (current) ((pos - cs) / maxOf(ce - cs, 1.0)).toFloat().coerceIn(0f, 1f) else 0f
            Box(Modifier.fillMaxWidth().semantics { stateDescription = Words.of(if (current) R.string.player_chapter_current else if (heard) R.string.player_already_heard else R.string.player_chapter_upcoming) }.clickable(role = Role.Button, onClickLabel = Words.of(R.string.player_play_chapter)) { hub.seek(c.start); if (!hub.player.isPlaying) hub.toggle() }) {
                // How far through the current chapter you are: a grey fill behind the row, in whole pixels.
                if (current) androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                    // The row and its share of the page's white space, from the line above to the line below.
                    val half = (gap?.invoke() ?: 0).toFloat()
                    drawRect(FillDots, topLeft = Offset(0f, -half), size = Size(kotlin.math.floor(size.width * frac), size.height + 2 * half))
                }
                // The chapter's cuts along the bottom of the row, across its full width like the grey fill above, so a
                // cut sits exactly where the fill will reach it (the same timing as the bar below the list).
                val cuts = ui.skips.any { it.end > cs && it.start < ce }
                if (cuts) CutStrip(cs, ce, ui.skips, Modifier.align(Alignment.BottomStart).rowFoot().padding(bottom = 3.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = Space.Row), verticalAlignment = Alignment.CenterVertically) {
                    if (checks) Box(Modifier.width(Space.IconColumn).heightIn(min = 48.dp).semantics { contentDescription = Words.of(R.string.player_include_chapter); selected = on }.clickable(role = Role.Checkbox) { Actions.setChapterEnabled(e.id, c.start, !on) }.padding(start = Space.Margin), contentAlignment = Alignment.CenterStart) {
                        // The playing chapter is shown by its bold title and grey fill; its check means only "included".
                        ChapterCheck(on, playing = false)
                    } else Spacer(Modifier.width(Space.Margin))
                    // Room below the title for the cut strip, so it never touches the text.
                    Column(Modifier.weight(1f).padding(top = Space.RowPad, bottom = if (cuts) Space.RowPad + 6.dp else Space.RowPad)) {
                        TextMMD(c.title, style = MaterialTheme.typography.bodyMedium, color = ink,
                            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                            textDecoration = if (on) null else TextDecoration.LineThrough,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        // The passages read in this chapter, in words (so they're never mistaken for a cut's pattern).
                        val reads = passages.filter { it.start >= cs && it.start < ce }
                        if (reads.isNotEmpty()) TextMMD(Words.of(R.string.player_reads, reads.joinToString(", ") { it.reference }),
                            style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp))
                    }
                    TextMMD(if (current) "−" + Clock.format(maxOf(0.0, ce - pos)) else Clock.format(ce - cs),
                        style = MaterialTheme.typography.labelMedium, color = ink, modifier = Modifier.padding(start = 8.dp, end = Space.DividerEnd))
                }
            }
            // Edge to edge, so each chapter reads as a full band (the grey fill spans the same width).
            Dotted(Modifier.rowFoot())
        }
    }
}

/**
 * Every reading in the episode, as passages: the reference, its translation,
 * when it's read and how many verses. Tap one to see it on the scripture card
 * (paused there, the audio carries on); Play to hear it from its start.
 */
@Composable
private fun ScriptureList(passages: List<app.clearcast.android.model.Scripture.Passage>, ui: PlayerHub.Ui, modifier: Modifier,
                          onShow: (Int) -> Unit, onPlay: (Int) -> Unit, onClose: () -> Unit) {
    val now = passages.indexOfLast { it.start <= ui.position + 0.5 }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, now - 1))
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(start = Space.Margin, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextMMD(Words.of(R.string.player_scripture_in_episode), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box(Modifier.size(44.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Close, contentDescription = Words.of(R.string.common_close), tint = Color.Black,
                    modifier = Modifier.size(22.dp))
            }
        }
        Hairline()
        PagedLazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
            itemsIndexed(passages, key = { i, p -> "passage:${p.start}:$i" }) { k, ps ->
                Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).clickable { onShow(k) }.padding(start = Space.Margin, end = Space.DividerEnd, top = Space.RowPad, bottom = Space.RowPad),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        TextMMD(ps.reference, style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (k == now && ui.position <= ps.end) FontWeight.Bold else FontWeight.Normal)
                        TextMMD(listOf(Clock.format(ps.start), ps.translation, if (ps.count > 1) Words.many(R.plurals.player_verses, ps.count, Words.number(ps.count)) else "")
                            .filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                    }
                    TextMMD(Words.of(R.string.common_play), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.border(1.5.dp, Color.Black, CircleShape).clickable { onPlay(k) }
                            .padding(horizontal = 12.dp, vertical = 4.dp))
                }
                RowDivider()
            }
        }
    }
}

// region Player parts

/**
 * The playing chapter's grey, as fixed black dots (one pixel in eight) rather than a grey colour. The panel is black or
 * white only: MuditaOS makes grey from dots by Floyd-Steinberg, where each dot depends on the ones before it, so the
 * smallest change reshuffles them across the whole area, and a fill that grows each second flickered each second.
 * Pure black and white pass through untouched, so these dots stay put and only the new pixels at the edge change.
 */
private val FillDots by lazy {
    val tile = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
    tile.setPixel(0, 0, android.graphics.Color.BLACK)
    tile.setPixel(2, 2, android.graphics.Color.BLACK)
    androidx.compose.ui.graphics.ShaderBrush(androidx.compose.ui.graphics.ImageShader(tile.asImageBitmap(),
        androidx.compose.ui.graphics.TileMode.Repeated, androidx.compose.ui.graphics.TileMode.Repeated))
}

/** Where the chapter bar is being dragged to (seconds), so the chapter list's grey fill follows the finger. */
private val scrubAt = androidx.compose.runtime.mutableStateOf<Double?>(null)

/** Chapter title, the chapter's bar (tap or drag to move through it) and its times; list and next-chapter buttons either side. */
@Composable
private fun ChapterBar(ui: PlayerHub.Ui, clock: State<Double>, compact: Boolean, onChapters: (() -> Unit)?, listOpen: Boolean = false) {
    val hub = ClearcastApp.player
    // The bar, its chapter and the times all follow one clock: the player's real position, read every second and
    // after every seek or skip (the shared position only updates every few seconds).
    val now = clock.value
    val ci = ui.chapters.indexOfLast { it.start <= now + 0.5 }.takeIf { it >= 0 }
    // The bar always spans the chapter you're in; the whole episode only when it has no chapters.
    val whole = ci == null
    val (start, end) = if (!whole) ui.chapterRange(ci!!) else 0.0 to maxOf(ui.duration, 1.0)
    val length = maxOf(end - start, 1.0)
    var drag by remember { mutableStateOf<Float?>(null) }
    val frac = drag ?: ((now - start) / length).toFloat().coerceIn(0f, 1f)
    val at = start + frac * length
    val range by rememberUpdatedState(start to length)

    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconSpot(Words.of(R.string.player_chapters), ui.chapters.isNotEmpty() && onChapters != null, { onChapters?.invoke() }) { ChapterListIcon(if (compact) 28.dp else 30.dp, active = listOpen) }
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            TextMMD((ci?.let { ui.chapters[it].title } ?: ""), style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
            Box(
                Modifier.fillMaxWidth().height(if (compact) 20.dp else 24.dp)
                    .scrub(onMove = { drag = it; scrubAt.value = range.first + it * range.second },
                        onEnd = { done -> if (done) drag?.let { f -> range.let { (s, l) -> hub.seek(s + f * l) } }; drag = null; scrubAt.value = null }),
                contentAlignment = Alignment.Center,
            ) {
                // White bar, black for what's played, and each cut as its pattern (stripes for ads, a zigzag
                // for music, dots for the rest) set off by a thin white break at each edge.
                Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(Color.Black, size = Size(size.width * frac, size.height), cornerRadius = r)
                    val (s0, len) = range
                    val minCut = 9.dp.toPx() // wide enough to make out which pattern it is
                    val brk = 1.5.dp.toPx()
                    for (k in ui.skips) {
                        val a0 = ((k.start - s0) / len).toFloat()
                        val a1 = ((k.end - s0) / len).toFloat()
                        if (a1 <= 0f || a0 >= 1f) continue
                        var x0 = a0.coerceIn(0f, 1f) * size.width
                        var x1 = a1.coerceIn(0f, 1f) * size.width
                        if (x1 - x0 < minCut) { val m = (x0 + x1) / 2; x0 = m - minCut / 2; x1 = m + minCut / 2 }
                        drawCut(cutPattern(k.kind), Offset(x0, 0f), Size(x1 - x0, size.height))
                        drawRect(Color.White, topLeft = Offset(x0 - brk, -2f), size = Size(brk, size.height + 4f))
                        drawRect(Color.White, topLeft = Offset(x1, -2f), size = Size(brk, size.height + 4f))
                    }
                    drawRoundRect(Color.Black, cornerRadius = r, style = Stroke(1.5.dp.toPx()))
                }
            }
            ClockReadouts(ui, whole, if (drag != null) at else now)

        }
        IconSpot(Words.of(R.string.player_next_chapter), ui.chapters.isNotEmpty() && (ci ?: -1) < ui.chapters.lastIndex, { hub.nextChapter() }) { NextChapterIcon(if (compact) 28.dp else 30.dp) }
    }
}

/**
 * Where the passage being read at [t] ends: verses less than 15 seconds apart
 * count as one passage. Closing the card keeps it closed until then.
 */
private fun passageEnd(passages: List<app.clearcast.android.model.Scripture.Passage>, t: Double): Double =
    passages.lastOrNull { it.start <= t + 0.5 }?.takeIf { t <= it.end + 15 }?.end ?: -1.0

/** Seconds a passage stays on screen after its last word, to finish reading it. */
private const val LINGER = 10.0

/** A fixed-height line for "Skipped ad · 1:20 · Play anyway", so nothing jumps when it appears. */
@Composable
private fun SkippedLine(ui: PlayerHub.Ui) {
    val hub = ClearcastApp.player
    Box(Modifier.fillMaxWidth().height(22.dp).then(ui.lastSkipId?.let { id -> Modifier.clickable { hub.playCut(id) } } ?: Modifier)
        .padding(horizontal = Space.Margin),
        contentAlignment = Alignment.Center) {
        ui.lastSkip?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextMMD(it, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                if (ui.lastSkipId != null) TextMMD(" · " + Words.of(R.string.player_play_anyway), style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline, maxLines = 1)
            }
        }
    }
}

@Composable
private fun IconSpot(label: String, enabled: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(Modifier.size(48.dp).semantics { contentDescription = label }.clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        if (enabled) icon()
    }
}

/**
 * −15, play or pause, +30: three large, well-spaced buttons, easy to hit on
 * E Ink. The chapter list and next chapter sit beside the chapter bar, so
 * nothing here repeats them.
 */
@Composable
private fun Transport(ui: PlayerHub.Ui, size: Int) {
    val hub = ClearcastApp.player
    val settings by ClearcastApp.settings.values.collectAsState()
    Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        val back = Words.many(R.plurals.player_back_seconds, settings.skipBack, Words.number(settings.skipBack))
        val forward = Words.many(R.plurals.player_forward_seconds, settings.skipForward, Words.number(settings.skipForward))
        Box(Modifier.semantics { contentDescription = back }.clickable(role = Role.Button) { hub.skipBy(-settings.skipBack) }.clearAndSetSemantics {
            role = Role.Button; contentDescription = back; onClick { hub.skipBy(-settings.skipBack); true }
        }.padding(10.dp)) { SkipIcon(settings.skipBack, forward = false, size = size.dp) }
        Box(Modifier.semantics { contentDescription = Words.of(if (ui.playing) R.string.common_pause else R.string.common_play) }.clickable(role = Role.Button) { hub.toggle() }.padding(10.dp)) { PlayPauseIcon(ui.playing, (size + 8).dp) }
        Box(Modifier.semantics { contentDescription = forward }.clickable(role = Role.Button) { hub.skipBy(settings.skipForward) }.clearAndSetSemantics {
            role = Role.Button; contentDescription = forward; onClick { hub.skipBy(settings.skipForward); true }
        }.padding(10.dp)) { SkipIcon(settings.skipForward, forward = true, size = size.dp) }
    }
}

/**
 * Audio, Sleep, Transcript and More: four equal, borderless buttons under
 * a thin rule, like the tabs along the bottom of Mudita's Phone app (no pill,
 * no circles).
 */
@Composable
private fun BottomBar(ui: PlayerHub.Ui, transcript: Boolean, onSheet: (Sheet) -> Unit, onTranscript: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.Black))
    Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
        BarCell(Words.of(R.string.player_audio_settings), state = Words.of(R.string.player_speed_value, speedText(ui.speed)), onClick = { onSheet(Sheet.Audio) }) {
            AudioIcon()
            if (kotlin.math.abs(ui.speed - 1f) > 0.01f) TextMMD(speedText(ui.speed), style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        BarCell(Words.of(R.string.player_sleep_timer), state = sleepShort(ui) ?: Words.of(R.string.common_off), onClick = { onSheet(Sheet.Sleep) }) {
            TimerIcon()
            SleepCaption(ui)
        }
        BarCell(Words.of(R.string.player_transcript), selected = transcript, onClick = onTranscript) { TranscriptIcon(active = transcript) }
        BarCell(Words.of(R.string.player_more_options), onClick = { onSheet(Sheet.More) }) { MoreIcon() }
    }
}

/** One of the bar's buttons: the full height, an equal share of the width. */
@Composable
private fun RowScope.BarCell(label: String, state: String? = null, selected: Boolean? = null, onClick: () -> Unit,
                             content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClick = onClick).clearAndSetSemantics {
        role = Role.Button; contentDescription = label
        if (state != null) stateDescription = state
        if (selected != null) this.selected = selected
        onClick { onClick(); true }
    }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, content = content)
}

// endregion

// region Sheets

/** A panel over the bottom of the player; tapping above it closes it. No animation, for E Ink. */
@Composable
private fun SheetFrame(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Color.White, shape).border(2.dp, Color.Black, shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(start = Space.Margin, end = Space.Margin, top = 8.dp, bottom = 12.dp),
        ) {
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
private fun AudioSheet(ui: PlayerHub.Ui, e: Episode, p: Podcast?) {
    val hub = ClearcastApp.player
    val settings by ClearcastApp.settings.values.collectAsState()
    val custom = p?.rules?.speed != null
    fun apply(speed: Float) {
        val s = (Math.round(speed * 20) / 20f).coerceIn(0.5f, 3f)
        hub.setSpeed(s)
        if (custom) ClearcastApp.lib.updateRules(p!!.id) { it.copy(speed = s) }
        else ClearcastApp.settings.update { it.copy(speed = s) }
    }
    // A plain list, as in Mudita's own apps: the title with the three usual speeds as text tabs
    // (bold and underlined when chosen, like the Phone app's tabs), then one row per setting.
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextMMD(Words.of(R.string.player_audio), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        for (s in listOf(1f, 1.2f, 1.5f)) {
            val chosen = kotlin.math.abs(ui.speed - s) < 0.01f
            Column(Modifier.heightIn(min = 48.dp).clickable(role = Role.Tab) { apply(s) }.semantics { selected = chosen }.padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                TextMMD(if (s == 1f) Words.of(R.string.player_speed_normal) else speedText(s), style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
                Box(Modifier.padding(top = 4.dp).width(36.dp).height(3.dp).background(if (chosen) Color.Black else Color.White))
            }
        }
    }
    SheetDivider()
    // First under the title: connecting headphones is usually the first thing you do when you sit down to listen.
    HeadphonesRow()
    SheetDivider()
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        TextMMD(Words.of(R.string.player_speed), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        SquareKey(Words.of(R.string.player_slower), onClick = { apply(ui.speed - 0.1f) }) { TextMMD("−", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        TextMMD(if (kotlin.math.abs(ui.speed - 1f) < 0.01f) Words.of(R.string.player_speed_normal) else speedText(ui.speed), style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.width(76.dp))
        SquareKey(Words.of(R.string.player_faster), onClick = { apply(ui.speed + 0.1f) }) { TextMMD("+", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
    }
    SheetDivider()
    SheetSwitch(Words.of(R.string.player_smart_speed), Words.of(R.string.player_smart_speed_detail), settings.smartSpeed) { on ->
        ClearcastApp.settings.update { it.copy(smartSpeed = on) }
        hub.setSmartSpeed(on)
    }
    SheetDivider()
    // The Kompakt's speaker is a quiet one (the author, Dec 3): louder, more even voices, worked in the player itself.
    SheetSwitch(Words.of(R.string.player_voice_boost), Words.of(R.string.player_voice_boost_detail), settings.voiceBoost) { on ->
        ClearcastApp.settings.update { it.copy(voiceBoost = on) }
        hub.setVoiceBoost(on)
    }
    SheetDivider()
    SheetSwitch(Words.of(R.string.player_skip_cuts), Words.of(R.string.player_skip_cuts_detail), settings.autoSkip) { on ->
        ClearcastApp.settings.update { it.copy(autoSkip = on) }
        hub.refreshSkips(e.id)
    }
    // What the patterns in the bar and chapter list mean.
    CutKey(Modifier.padding(bottom = 6.dp))
    if (p != null) {
        SheetDivider()
        SheetSwitch(Words.of(R.string.player_custom_speed), Words.of(R.string.player_custom_speed_detail), custom) { on ->
            ClearcastApp.lib.updateRules(p.id) { it.copy(speed = if (on) ui.speed else null) }
            if (!on) hub.setSpeed(settings.speed)
            Feedback.show(Words.of(if (on) R.string.player_custom_speed_on else R.string.player_custom_speed_off, p.title))
        }
    }
}

/**
 * Headphones and a Connect square like MuditaOS's Manage Device: it opens that page for the paired
 * headset (Android lets only the system connect one), or Bluetooth and USB when there's no single one.
 */
@Composable
private fun HeadphonesRow() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val resumed by ClearcastApp.resumed.collectAsState()
    var changes by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val state = remember(changes, resumed) { app.clearcast.android.play.Headphones.state(ctx) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val audio = ctx.getSystemService(android.media.AudioManager::class.java)
        val watch = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>?) { changes++ }
            override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>?) { changes++ }
        }
        audio?.registerAudioDeviceCallback(watch, android.os.Handler(android.os.Looper.getMainLooper()))
        onDispose { audio?.unregisterAudioDeviceCallback(watch) }
    }
    // Asked only when Connect is first tapped; refused still gets you to Bluetooth and USB.
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        changes++
        app.clearcast.android.play.Headphones.open(ctx, if (granted) app.clearcast.android.play.Headphones.state(ctx).address else null)
    }
    fun go() {
        if (app.clearcast.android.play.Headphones.canRead(ctx)) app.clearcast.android.play.Headphones.open(ctx, state.address)
        else ask.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
    }
    val readable = app.clearcast.android.play.Headphones.canRead(ctx)
    val detail = when {
        state.name != null -> state.name + " · " + Words.of(if (state.connected) R.string.player_headphones_connected else R.string.player_headphones_not_connected)
        !readable -> "Bluetooth"
        state.known == 0 -> Words.of(R.string.player_headphones_none_paired)
        else -> Words.many(R.plurals.player_headphones_paired, state.known, Words.number(state.known))
    }
    val (action, description) = when {
        state.connected -> R.string.player_headphones_manage to R.string.player_headphones_manage_description
        readable && state.known == 0 -> R.string.player_headphones_pair to R.string.player_headphones_pair_description
        else -> R.string.player_headphones_connect to R.string.player_headphones_connect_description
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            TextMMD(Words.of(R.string.player_headphones), style = MaterialTheme.typography.bodyMedium)
            TextMMD(detail, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        LabeledSquare(Words.of(action), Words.of(description), ::go) { LinkIcon(it) }
    }
}

/** A small outlined rounded square with its label underneath (Manage Device's Forget / Connect); unchanged while pressed, as there. */
@Composable
private fun LabeledSquare(label: String, description: String, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.widthIn(min = 64.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)
        .clearAndSetSemantics { role = Role.Button; contentDescription = description; onClick { onClick(); true } },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(36.dp).clip(shape).border(2.dp, Color.Black, shape),
            contentAlignment = Alignment.Center) { icon(Color.Black) }
        TextMMD(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1,
            modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SleepSheet(ui: PlayerHub.Ui, close: () -> Unit) {
    val hub = ClearcastApp.player
    // A plain list of choices, as in Mudita's own apps; the one running is bold with a ✓.
    TextMMD(Words.of(R.string.player_sleep_timer), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
    SheetDivider()
    ui.sleepLeftMs()?.let { SheetChoice(Words.of(R.string.player_sleep_stopping_in, Clock.format(it / 1000.0)), true) {} }
    for (m in listOf(5, 10, 15, 30, 60)) SheetChoice(if (m == 60) Words.of(R.string.player_sleep_in_hour) else Words.many(R.plurals.player_sleep_in_minutes, m, Words.number(m)), false) {
        hub.setSleep(m); Feedback.show(Words.many(R.plurals.player_sleep_stopping_minutes, m, Words.number(m))); close()
    }
    if (ui.chapters.isNotEmpty()) SheetChoice(Words.of(R.string.player_sleep_after_chapter), ui.sleepChapterEnd != null) {
        hub.setSleepEndOfChapter(); Feedback.show(Words.of(R.string.player_sleep_chapter_set)); close()
    }
    SheetChoice(Words.of(R.string.player_sleep_after_episode), ui.sleepEndOfEpisode) {
        hub.setSleep(null, endOfEpisode = true); Feedback.show(Words.of(R.string.player_sleep_episode_set)); close()
    }
    if (ui.sleepOn) SheetChoice(Words.of(R.string.player_sleep_turn_off), false) { hub.setSleep(null); Feedback.show(Words.of(R.string.player_sleep_off)); close() }
}

@Composable
private fun MoreSheet(e: Episode, nav: Nav, passages: Int, onScripture: () -> Unit, close: () -> Unit) {
    val hub = ClearcastApp.player
    val settings by ClearcastApp.settings.values.collectAsState()
    val snips by ClearcastApp.snips.all.collectAsState()
    SheetChoice(Words.of(R.string.player_snip_moment), false) { close(); Actions.snip(nav) }
    // Every reading in this episode, to look back at or play again.
    if (passages > 0) SheetChoice(Words.of(R.string.player_scripture_count, Words.number(passages)), false) { close(); onScripture() }
    // The list only once there's something in it.
    if (snips.isNotEmpty()) SheetChoice(Words.of(R.string.player_snips_count, Words.number(snips.size)), false) { close(); nav.open(Screen.Snips) }
    // This episode only; the default for every episode is in Settings.
    SheetSwitch(Words.of(R.string.player_clean_listening), Words.of(R.string.player_this_episode), e.cleanListening ?: (ClearcastApp.lib.podcast(e.podcastId)?.rules?.cleanListening ?: settings.cleanListening)) { on -> Actions.setCleanListening(e.id, on) }
    // Only once you've switched some chapters off: puts them all back.
    // What's already loaded (Now Playing's own episode): no file read while the sheet opens.
    val analysis = ClearcastApp.lib.analysisIfLoaded(e.id)
    if (analysis?.disabledChapterStarts?.isNotEmpty() == true) {
        SheetChoice(Words.of(R.string.player_all_chapters_on_action), false) { close(); Actions.enableAllChapters(e.id); Feedback.show(Words.of(R.string.player_all_chapters_on)) }
    }
    SheetDivider()
    SheetChoice(Words.of(R.string.player_episode_details), false) { close(); nav.open(Screen.Episode(e.id)) }
    // Not for a show you've unsubscribed from, kept only for this episode.
    if (ClearcastApp.lib.following(e.podcastId) != null) {
        SheetChoice(Words.of(R.string.player_go_to_show), false) { close(); nav.open(Screen.Show(e.podcastId)) }
        SheetChoice(Words.of(R.string.player_show_settings), false) { close(); nav.open(Screen.ShowSettings(e.podcastId)) }
    }
    // Stopped first, then marked (with Undo): stopping after saved the place back over "played" (review 8.1).
    SheetChoice(Words.of(R.string.player_mark_played), false) { close(); Actions.markPlayedFromFeed(e); nav.back() }
    SheetChoice(Words.of(R.string.player_stop_playing), false) { close(); hub.stop(); nav.back() }
}

/** Before a new episode first plays: what's in it, Clean listening for it, and Play. */
@Composable
private fun NoticeSheet(e: Episode, analysis: app.clearcast.android.model.Analysis?, ticket: app.clearcast.android.play.NoticeGate.Ticket, cancel: () -> Unit) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val data by ClearcastApp.lib.state.collectAsState()
    val content = remember(analysis) { analysis?.let { Content(it) } }
    TextMMD(Words.of(R.string.player_in_this_episode), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    if (content != null) ContentRows(content, Modifier.padding(top = 4.dp, bottom = 4.dp))
    if (analysis != null && analysis.profanityTimingVersion < 2) TextMMD(Words.of(R.string.player_muting_less_exact), style = MaterialTheme.typography.labelSmall)
    SheetDivider()
    val clean = data.episodes[e.id]?.let { Actions.isClean(it) } ?: false
    SheetSwitch(Words.of(R.string.player_clean_listening), cleanDetail(settings.muteGodsName, settings.skipSexual), clean) { on -> Actions.setCleanListening(e.id, on) }
    NoticeControls(ticket, cancel)
}

@Composable
private fun SheetDivider() = Dotted(Modifier.padding(vertical = 2.dp))

@Composable
private fun SheetSwitch(label: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // One control: a screen reader says the label, detail and state together; the switch only shows it.
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Switch) { onChange(it) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            TextMMD(label, style = MaterialTheme.typography.bodyMedium)
            TextMMD(detail, style = MaterialTheme.typography.labelSmall)
        }
        SwitchMMD(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun SheetChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    // At least 48 dp, as Mudita asks of every control (it was 45).
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        TextMMD(label, style = MaterialTheme.typography.bodyMedium, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
        if (selected) TextMMD("✓", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
    }
    Dotted()
}

// endregion

fun speedText(s: Float): String = String.format(Locale.US, "%.2f", s).trimEnd('0').trimEnd('.') + "×"

private fun sleepShort(ui: PlayerHub.Ui): String? = when {
    ui.sleepAt != null -> maxOf(1, kotlin.math.ceil((ui.sleepLeftMs() ?: 0L) / 60_000.0).toInt())
        .let { m -> Words.many(R.plurals.player_sleep_short_minutes, m, Words.number(m)) }
    ui.sleepChapterEnd != null -> Words.of(R.string.player_sleep_short_chapter)
    ui.sleepEndOfEpisode -> Words.of(R.string.player_sleep_short_episode)
    else -> null
}

/**
 * A tap seeks to that spot. A horizontal drag scrubs, then seeks where it is let go.
 * A mostly vertical swipe does neither (it is not the old tap that switched the bar
 * between this chapter and the whole episode). Wobble under the slop (twice the
 * system's, for a fingertip on E Ink) still counts as a tap.
 */
private fun Modifier.scrub(onMove: (Float) -> Unit, onEnd: (Boolean) -> Unit) = this.then(
    Modifier.pointerInput(Unit) {
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var dragging = false
            var released = false
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) { released = true; break }
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (!dragging) {
                    if (kotlin.math.abs(dy) > slop && kotlin.math.abs(dy) > kotlin.math.abs(dx)) break
                    if (kotlin.math.abs(dx) > slop) dragging = true
                }
                if (dragging) { change.consume(); onMove((change.position.x / size.width).coerceIn(0f, 1f)) }
            }
            if (released && dragging) onEnd(true)
            else if (released) {
                onMove((down.position.x / size.width).coerceIn(0f, 1f))
                onEnd(true)
            } else onEnd(false)
        }
    }
)

@Composable
internal fun NoticeControls(ticket: app.clearcast.android.play.NoticeGate.Ticket, cancel: () -> Unit) {
    val resumed by ClearcastApp.resumed.collectAsState()
    val settings by ClearcastApp.settings.values.collectAsState()
    // Off (a new install's default): no countdown and nothing ticking on the screen; it waits for Play.
    val auto = settings.noticeAutoplay
    var seconds by remember(ticket.id) { androidx.compose.runtime.mutableIntStateOf(5) }
    androidx.compose.runtime.LaunchedEffect(ticket.id, resumed, auto) {
        if (!resumed || !Actions.beginNotice(ticket.id)) { Actions.cancelNotice(ticket.id); return@LaunchedEffect }
        if (!auto) return@LaunchedEffect
        while (true) {
            seconds = Actions.noticeSeconds(ticket.id) ?: return@LaunchedEffect
            if (seconds == 0) { Actions.playNotice(ticket.id, manual = false); return@LaunchedEffect }
            kotlinx.coroutines.delay(100)
        }
    }
    androidx.compose.runtime.DisposableEffect(ticket.id) { onDispose { Actions.cancelNotice(ticket.id) } }
    if (auto) TextMMD(Words.many(R.plurals.player_playing_in_seconds, seconds, Words.number(seconds)), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
    Row(Modifier.fillMaxWidth().padding(top = if (auto) 0.dp else 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.mudita.mmd.components.buttons.ButtonMMD(onClick = { Actions.playNotice(ticket.id, manual = true) }, modifier = Modifier.weight(1f)) { TextMMD(Words.of(if (auto) R.string.player_play_now else R.string.common_play)) }
        com.mudita.mmd.components.buttons.OutlinedButtonMMD(onClick = { Actions.cancelNotice(ticket.id); cancel() }, modifier = Modifier.weight(1f)) { TextMMD(Words.of(R.string.common_cancel)) }
    }
}

/**
 * The player without artwork (Settings › Display › Artwork in the player, off): the show's name and the episode's title in
 * the picture's place, large and centred, black on white. A listener on Mudita's forum asked for a calmer player (1.0.58).
 */
@Composable
private fun PlayerTitles(show: String, title: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        if (show.isNotBlank()) TextMMD(show, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextMMD(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp,
            textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
    }
}
