package app.clearcast.android.model

import app.clearcast.android.R
import app.clearcast.android.Words
import kotlinx.serialization.Serializable
import java.security.MessageDigest

@Serializable
data class ShowRules(
    /** "autoEdit", "ask" or "ignore". */
    val newEpisodes: String = "ask",
    val skipKinds: Set<String> = setOf("ad", "selfPromotion", "themeSong"),
    val customInstructions: String = "",
    /** "never", "whenMissing" or "always". */
    val chapterMode: String = "whenMissing",
    val skipIntroSeconds: Double = 0.0,
    val skipOutroSeconds: Double = 0.0,
    val speed: Float? = null,
    val aiEnabled: Boolean = true,
    /** With AI on: write chapters (and the summary) but never cut anything. */
    val chaptersOnly: Boolean = false,
    /** With AI off: transcribe each episode, and nothing else. It plays as published, with the show's own chapters. */
    val transcriptOnly: Boolean = false,
    /** Most episodes of this show waiting in My Feed (-1 = no limit); null follows Settings. */
    val feedLimit: Int? = null,
    /** A Christian show: Bible passages read aloud replace the artwork with their reference and words. */
    val scripture: Boolean = false,
    /** Your corrections while listening, which this show's later edits learn from (the newest 20). */
    val lessons: List<Lesson> = emptyList(),
    /** Clean listening for this show; null follows the setting in Settings. */
    val cleanListening: Boolean? = null,
    /** Christian shows: while scripture is read, the whole player becomes a Bible page (Scripture mode). */
    val scriptureMode: Boolean = false,
)

/** How a show is handled: "edit" (AI cuts and chapters), "chapters" (chapters only), "transcript" (transcript only) or "asIs" (just downloaded). */
val ShowRules.mode get() = if (transcriptOnly) "transcript" else if (!aiEnabled) "asIs" else if (chaptersOnly) "chapters" else "edit"

fun ShowRules.withMode(mode: String) = copy(aiEnabled = mode == "edit" || mode == "chapters", chaptersOnly = mode == "chapters", transcriptOnly = mode == "transcript")

/**
 * Whether an episode needs the AI editor. "Chapters only" with the show's own chapters (and AI chapters not forced)
 * has nothing for it to add, unless it's a Christian show, where the AI finds the scripture.
 */
fun ShowRules.needsAi(hasShowChapters: Boolean) = (aiEnabled && !(chaptersOnly && hasShowChapters && chapterMode != "always")) || scripture

/** Whether an episode is transcribed: for the AI editor to read, or because the transcript is all that's wanted. */
fun ShowRules.needsTranscript(hasShowChapters: Boolean) = needsAi(hasShowChapters) || transcriptOnly

/**
 * Asked for and not finished yet: waiting in line, being worked on, or waiting to be tried again. Not one that failed
 * for good. (An episode that came through the queue keeps "asked for" once it's done, so that alone says nothing.)
 */
val Episode.waitingForWork get() = editRequested && !state.isDone && state.kind != "failed"

/**
 * No longer asked for, if its work hadn't finished: what a played episode becomes. Finished work is kept as it is.
 * (From the Light Phone version's review, Dec 8.)
 */
fun Episode.notAskedFor(): Episode =
    if (waitingForWork) copy(editRequested = false, requestedAt = null, retryAt = null, editAttempts = 0, state = EditState()) else this

@Serializable
data class Podcast(
    val id: String,
    val feedUrl: String,
    val title: String,
    val author: String = "",
    val artworkUrl: String? = null,
    val summary: String = "",
    val language: String? = null,
    val subscribedAt: Long = System.currentTimeMillis(),
    val lastRefreshed: Long? = null,
    val rules: ShowRules = ShowRules(),
    /**
     * Off once you've unsubscribed but kept some of its episodes ([keptAfterUnfollow]): the show stays only so they keep
     * their name, picture and edit, and goes when they've gone. It's in no list of shows and is never refreshed.
     */
    val followed: Boolean = true,
    /** The show marks itself explicit (its feed's itunes:explicit). */
    val explicit: Boolean = false,
)

/** What the editing pipeline is doing for an episode. */
@Serializable
data class EditState(
    /** "none", "queued", "running", "done" or "failed". */
    val kind: String = "none",
    val step: String = "",
    val progress: Double = -1.0,
    val cuts: Int = 0,
    val chapters: Int = 0,
    val message: String = "",
    /** Estimated seconds left in the current step, or -1. */
    val eta: Double = -1.0,
    /** Seconds the cuts remove from the episode (when done). */
    val savedSeconds: Double = 0.0,
) {
    val isBusy get() = kind == "queued" || kind == "running"
    val isDone get() = kind == "done"

    /**
     * [step] in the phone's language, to show. The step is saved in library.json in English and compared by its words
     * ("Downloading", "Transcribing on this phone"…), so it stays as it is; this is what the listener reads.
     */
    val stepText: String get() = when (step) {
        "Downloading" -> Words.of(R.string.work_step_downloading)
        "Preparing audio" -> Words.of(R.string.work_step_preparing_audio)
        "Transcribing with Groq" -> Words.of(R.string.work_step_transcribing_groq)
        "Waiting for Groq's free limit" -> Words.of(R.string.work_step_waiting_groq)
        "Loading speech model" -> Words.of(R.string.work_step_loading_model)
        "Transcribing on this phone" -> Words.of(R.string.work_step_transcribing_phone)
        "Editing with Gemini" -> Words.of(R.string.work_step_editing_gemini)
        "Editing with ChatGPT" -> Words.of(R.string.work_step_editing_chatgpt)
        else -> step
    }

    /**
     * [message] to show: as it was saved (in the phone's language when it was made), except Gemini's daily limit,
     * which is saved in English because it's compared ([app.clearcast.android.edit.Gemini.DAILY_LIMIT]).
     */
    val messageText: String get() =
        if (message == app.clearcast.android.edit.Gemini.DAILY_LIMIT) Words.of(R.string.work_gemini_daily_limit) else message
}

@Serializable
data class Episode(
    val id: String,
    val podcastId: String,
    val guid: String,
    val title: String,
    val pubDate: Long,
    val audioUrl: String,
    val duration: Double? = null,
    /** Show notes, in libraries saved by 0.3.34 or earlier. They're kept in notes.json now ([Library.notes]). */
    val summary: String = "",
    val artworkUrl: String? = null,
    val chaptersUrl: String? = null,
    /** The show's own transcripts (Podcasting 2.0 podcast:transcript). */
    val transcripts: List<TranscriptLink> = emptyList(),
    val position: Double = 0.0,
    val played: Boolean = false,
    /** When it was marked played; its download is deleted a day later. */
    val playedAt: Long? = null,
    /** Starts of the chapters listened through (not jumped past), for greying them in the chapter list. */
    val heardChapters: List<Double> = emptyList(),
    val lastPlayedAt: Long? = null,
    val editRequested: Boolean = false,
    /** When Edit was tapped; edits run in this order. */
    val requestedAt: Long? = null,
    val dismissed: Boolean = false,
    val localFile: String? = null,
    val state: EditState = EditState(),
    /** Failed edits are tried again quietly, up to three times. */
    val editAttempts: Int = 0,
    /** When the next quiet try may start. */
    val retryAt: Long? = null,
    /** Clean listening for this episode alone; null follows the setting in Settings. */
    val cleanListening: Boolean? = null,
    /** Got as is because its show's AI wasn't set up yet; edited once it is, if it hasn't been played. */
    val plain: Boolean = false,
    /** Marked explicit by its feed (its own itunes:explicit, else its show's). Hidden while Hide explicit episodes is on. */
    val explicit: Boolean = false,
) {
    val isDownloaded get() = localFile != null
    val isInProgress get() = !played && position > 5
    val remaining get() = duration?.let { maxOf(0.0, it - position) }

    companion object {
        fun makeId(podcastId: String, guid: String) = Hash.hex(podcastId + "\u001F" + guid)
    }
}

@Serializable
data class Chapter(val start: Double, val title: String, val source: String = "ai")

@Serializable
data class Segment(
    val id: String,
    val start: Double,
    val end: Double,
    /** ad, selfPromotion, themeSong, intro, outro, housekeeping, custom */
    val kind: String,
    val label: String,
    val byRequest: Boolean = false,
    /** The user's switch: true = cut, false = keep, null = follow the show's rules. */
    val userChoice: Boolean? = null,
    /** "ai", or "chapter" for a chapter the show itself titles "Sponsor: …". */
    val source: String = "ai",
) {
    val duration get() = maxOf(0.0, end - start)

    /** The label as a name for one line: its first phrase, about 40 characters at most (the AI sometimes writes notes). */
    val shortLabel: String get() = Kinds.shorten(label).ifBlank { Kinds.saved(kind) }

    /** [shortLabel] on screen: a kind's own name in the phone's language when the AI gave the cut no name of its own. */
    val shownLabel: String get() = shortLabel.let { if (it == Kinds.saved(kind)) Kinds.short(kind) else it }

    fun isSkipped(rules: ShowRules): Boolean = userChoice ?: (kind in rules.skipKinds || byRequest)

    /**
     * Very short AI cuts in the middle of a conversation make playback jump
     * for little gain, so they're left in. Short tags at the very start or
     * end are fine to cut, and so is anything the listener chose or asked for.
     */
    fun worthCutting(episodeLength: Double): Boolean {
        if (userChoice == true || byRequest || source != "ai") return true
        if (duration >= 12) return true
        return start < 90 || (episodeLength > 0 && end > episodeLength - 90)
    }
}

/**
 * A Bible verse (or a few) read aloud: the words exactly as printed in the
 * [translation] being read ("ESV", "NIV"), not as spoken.
 */
@Serializable
data class ScriptureRef(val start: Double, val end: Double, val reference: String, val text: String = "", val translation: String = "")

/** A stretch with sexual content, found by the AI editor (Clean listening can skip it). */
@Serializable
data class Flagged(val start: Double, val end: Double, val label: String = "")

@Serializable
data class Line(val start: Double, val end: Double, val text: String)

/** Someone who speaks in an episode, numbered from 1. [name] is empty until the AI is sure of it or the listener names them. */
@Serializable
data class Speaker(val id: Int, val name: String = "") {
    val label get() = name.ifBlank { Words.of(R.string.work_speaker_numbered, Words.number(id)) }
}

/** Where a speaker's turn starts. */
@Serializable
data class Turn(val start: Double, val speaker: Int)

@Serializable
data class TranscriptLink(val url: String, val type: String)

/** What the show itself publishes for an episode, read before (or without) a download or an edit. */
@Serializable
data class Published(
    val chapters: List<Chapter> = emptyList(),
    val transcript: List<Line> = emptyList(),
    /** Who speaks, from the labels in the show's transcript ("Marco: …"), as the AI's speakers are kept. */
    val speakers: List<Speaker> = emptyList(),
    val turns: List<Turn> = emptyList(),
)

@Serializable
data class Span(val start: Double, val end: Double)

/** Everything computed for one downloaded file. */
@Serializable
data class TimedWord(val text: String, val start: Double, val end: Double)

@Serializable
data class Analysis(
    val episodeId: String,
    val fileName: String,
    val duration: Double = 0.0,
    val silences: List<Span> = emptyList(),
    val showChapters: List<Chapter> = emptyList(),
    val aiChapters: List<Chapter> = emptyList(),
    val segments: List<Segment> = emptyList(),
    val transcript: List<Line> = emptyList(),
    val summary: String = "",
    val provider: String = "",
    val disabledChapterStarts: List<Double> = emptyList(),
    /** Where scripture is read aloud (Christian shows only). */
    val scripture: List<ScriptureRef> = emptyList(),
    /** [Scripture.VERSION] once scripture was found word for word from the translation; older edits are checked again. */
    val scriptureVersion: Int = 0,
    /** Exact times of swearing, from word-timed transcription (Clean listening). */
    val explicitTimes: List<Span>? = null,
    /** Optional raw boundaries for future re-evaluation; older APKs ignore these additive fields. */
    val wordTimings: List<TimedWord>? = null,
    /** 0: legacy/estimated ranges; 2: neighbor-bounded word timings. */
    val profanityTimingVersion: Int = 0,
    /** Exact times of God's name in vain ("oh my God"), likewise. */
    val vainTimes: List<Span>? = null,
    /** Sexual content, from the AI editor; [contentChecked] once an edit looked for it. */
    val sexual: List<Flagged> = emptyList(),
    val contentChecked: Boolean = false,
    /** Who speaks and where each turn starts, from the AI editor; [speakersChecked] once it looked (found or not). */
    val speakers: List<Speaker> = emptyList(),
    val turns: List<Turn> = emptyList(),
    val speakersChecked: Boolean = false,
) {
    /** Who's speaking at [t], if the speakers are known. */
    fun speakerAt(t: Double): Speaker? {
        val id = turns.lastOrNull { it.start <= t + 0.01 }?.speaker ?: return null
        return speakers.firstOrNull { it.id == id }
    }

    fun chapters(mode: String): List<Chapter> = when (mode) {
        "never" -> showChapters
        "always" -> aiChapters.ifEmpty { showChapters }
        else -> showChapters.ifEmpty { aiChapters }
    }
}

object Kinds {
    val all = listOf("ad", "selfPromotion", "themeSong", "intro", "outro", "housekeeping", "custom")
    // On screen it's "Sponsors" and "Plugs", never "ads" (the author, Nov 26: the store and the site never say it either). The
    // ids ("ad", "selfPromotion") are saved in every show's settings, so they stay.
    fun label(k: String) = when (k) {
        "ad" -> Words.of(R.string.work_kind_ad)
        "selfPromotion" -> Words.of(R.string.work_kind_self_promotion)
        "themeSong" -> Words.of(R.string.work_kind_theme_song)
        "intro" -> Words.of(R.string.work_kind_intro)
        "outro" -> Words.of(R.string.work_kind_outro)
        "housekeeping" -> Words.of(R.string.work_kind_housekeeping)
        else -> Words.of(R.string.work_kind_custom)
    }
    /** "Opening NetSuite sponsor read. Boundary needs…" → "Opening NetSuite sponsor read". */
    fun shorten(label: String): String {
        val t = label.trim().split(Regex("(?<=[.;:!?])\\s|\\s[–—]\\s")).first().trim().trimEnd('.', ';', ':', ',')
        if (t.length <= 40) return t
        return t.take(40).substringBeforeLast(' ').ifBlank { t.take(40) }.trimEnd(',', ';', ':') + "…"
    }

    /**
     * [short] in English, as it's saved into an edit when the AI gives a cut no name, kept in lessons for the AI and sent
     * to the Mac link: data, so never translated. [Segment.shownLabel] and [Skip.shownLabel] show it in the phone's language.
     */
    fun saved(k: String) = when (k) {
        "ad" -> "Sponsor"
        "selfPromotion" -> "Plug"
        "themeSong" -> "Theme"
        "intro" -> "Intro"
        "outro" -> "Outro"
        "housekeeping" -> "Housekeeping"
        else -> "Custom"
    }

    fun short(k: String) = when (k) {
        "ad" -> Words.of(R.string.work_tag_ad)
        "selfPromotion" -> Words.of(R.string.work_tag_self_promotion)
        "themeSong" -> Words.of(R.string.work_tag_theme_song)
        "intro" -> Words.of(R.string.work_tag_intro)
        "outro" -> Words.of(R.string.work_tag_outro)
        "housekeeping" -> Words.of(R.string.work_tag_housekeeping)
        else -> Words.of(R.string.work_tag_custom)
    }
}

object Hash {
    fun hex(s: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        return d.take(8).joinToString("") { "%02x".format(it) }
    }
}

object Clock {
    fun format(t: Double): String {
        if (!t.isFinite()) return "--:--"
        val s = t.toLong().coerceAtLeast(0)
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    fun minutes(t: Double): String {
        val m = Math.round(t / 60).toInt()
        return if (m >= 60) Words.many(R.plurals.work_hours_minutes, m % 60, Words.number(m / 60), Words.number(m % 60))
        else Words.many(R.plurals.work_minutes, m, Words.number(m))
    }

    /** "1:02:03", "62:03" or "3723". */
    fun parse(s: String): Double? {
        val parts = s.trim().split(":").map { it.trim().toDoubleOrNull().asTime() ?: return null }
        if (parts.isEmpty()) return null
        return parts.fold(0.0) { acc, v -> acc * 60 + v }.asTime()
    }
}

/**
 * A time or length read from outside (a feed, an AI's answer, the Mac link), or null if it isn't one. Kotlin reads
 * "NaN" and "Infinity" as numbers, and one such value in the library stopped every save after it (review 1.4).
 */
fun Double?.asTime(): Double? = this?.takeIf { it.isFinite() && it >= 0.0 }
