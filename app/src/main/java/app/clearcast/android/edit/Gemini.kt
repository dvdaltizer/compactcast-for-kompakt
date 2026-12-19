package app.clearcast.android.edit

import app.clearcast.android.ClearcastApp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Line
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Google Gemini as the editor, with the listener's own (free) AI Studio key. Uses the same instructions and
 * safeguards as ChatGPT.
 *
 * Which model does what (1.0.48, plan approved Nov 26, docs/gemini-models-plan-2026-11-26.md): the episode edit uses
 * stable Flash only (newest first: 3.8, then 3.6), and who's speaking and snip titles use stable Flash-Lite only (3.5,
 * then 3.1), so the small jobs never spend the edit's free allowance. The lists come from Google's own model list for
 * the key (kept a day, read again when a model has gone), so models Google adds later are used without an update; the
 * built-in lists are for when that can't be read. A model whose free day is used up is skipped for the next; with all
 * used up, edits wait for midnight Pacific. Flash-Lite never edits an episode until a side-by-side test shows it's as
 * careful as Flash.
 */
object Gemini {
    data class Model(val id: String, val name: String)

    private const val BASE = "https://generativelanguage.googleapis.com/v1beta"

    /** Every text model the key can use, as Google lists them. */
    val models = MutableStateFlow<List<Model>>(emptyList())

    /** The model that wrote the last edit and the last small job, for problem reports. */
    @Volatile var lastEditModel: String? = null
    @Volatile var lastQuickModel: String? = null

    // region Which models

    private val FLASH = Regex("^gemini-(\\d+)(?:\\.(\\d+))?-flash$")
    private val FLASH_LITE = Regex("^gemini-(\\d+)(?:\\.(\\d+))?-flash-lite$")

    /**
     * Listed, but not themselves: from Dec 1, 2026 Google answers gemini-2.5-flash with gemini-3.5-flash-lite (a
     * Flash-Lite edit in disguise), and 3.5 and 3.7 Flash forward to 3.6 and 3.8. (Older than 3.x is left out anyway.)
     */
    private val NOT_THEMSELVES = setOf("gemini-2.5-flash", "gemini-3.5-flash", "gemini-3.7-flash")

    /** For when Google's list can't be read (Nov 26, 2026). */
    val BUILT_IN_EDIT = listOf("gemini-3.8-flash", "gemini-3.6-flash")
    val BUILT_IN_QUICK = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite")

    /** The Flash models to edit with, best first, from Google's list [ids]. Stable 3.x or later only. */
    internal fun editModels(ids: Collection<String>) = family(ids, FLASH).ifEmpty { BUILT_IN_EDIT }

    /** The Flash-Lite models for small jobs, best first. 3.x or later: 2.5 models reject the thinking level. */
    internal fun quickModels(ids: Collection<String>) = family(ids, FLASH_LITE).ifEmpty { BUILT_IN_QUICK }

    /** [ids] matching [pattern] exactly (so no previews or "-latest"), newest version first, compared as numbers. */
    private fun family(ids: Collection<String>, pattern: Regex): List<String> = ids.distinct().mapNotNull { id ->
        val m = pattern.matchEntire(id) ?: return@mapNotNull null
        val major = m.groupValues[1].toInt()
        val minor = m.groupValues[2].toIntOrNull() ?: 0
        if (major < 3 || id in NOT_THEMSELVES) null else Triple(id, major, minor)
    }.sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third }).map { it.first }

    /** What edits and small jobs would use now, from the list already in memory (for problem reports). */
    fun plan(): Pair<String, String> {
        val ids = models.value.map { it.id }
        return editModels(ids).first() to quickModels(ids).first()
    }

    // endregion

    // region Google's model list, kept a day

    @Serializable
    private class Saved(val at: Long, val models: List<Pair<String, String>>)

    private const val DAY = 24 * 60 * 60 * 1000L
    @Volatile private var loadedAt = 0L
    /** A model on the list answered 404 (retired): read the list again before the next request. */
    @Volatile private var stale = false
    private val file get() = File(ClearcastApp.lib.dir, "gemini-models.json")

    /** Text models the key can use, read from Google now and kept for a day. Throws when the key isn't accepted. */
    suspend fun loadModels(key: String): List<Model> = withContext(Dispatchers.IO) {
        val (code, body) = request("$BASE/models?pageSize=200", key, null, 30_000)
        if (code !in 200..299) throw error(code, body, null)
        val list = Json.parseToJsonElement(body).jsonObject["models"]?.jsonArray ?: return@withContext emptyList()
        val out = list.mapNotNull { m ->
            val o = m.jsonObject
            val id = o["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/") ?: return@mapNotNull null
            val methods = o["supportedGenerationMethods"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
            if ("generateContent" !in methods || !id.startsWith("gemini")) return@mapNotNull null
            Model(id, o["displayName"]?.jsonPrimitive?.contentOrNull ?: id)
        }
        models.value = out
        loadedAt = System.currentTimeMillis()
        stale = false
        runCatching { file.writeText(Json.encodeToString(Saved(loadedAt, out.map { it.id to it.name }))) }
        out
    }

    /** The model IDs to choose from: in memory or saved if under a day old, else read again (else whatever's known). */
    private suspend fun ids(key: String): List<String> {
        val now = System.currentTimeMillis()
        if (!stale && models.value.isNotEmpty() && now - loadedAt < DAY) return models.value.map { it.id }
        if (!stale) runCatching { Json.decodeFromString<Saved>(file.readText()) }.getOrNull()?.let { s ->
            if (now - s.at < DAY && s.models.isNotEmpty()) {
                models.value = s.models.map { Model(it.first, it.second) }
                loadedAt = s.at
                return models.value.map { it.id }
            }
        }
        return runCatching { loadModels(key).map { it.id } }.getOrElse { models.value.map { it.id } }
    }

    // endregion

    // region Limits

    /** The free tier's daily allowance is used up for every model that could do the job, until [until]. */
    class DailyLimit(val until: Long) : IOException(DAILY_LIMIT)

    // Saved as a waiting edit's message and compared with it, so it stays in English; EditState.messageText shows it.
    const val DAILY_LIMIT = "Free daily limit reached. It resets at midnight Pacific."

    /** Models whose free daily allowance is used up, and until when: asking again before then only wastes a request. */
    private val usedUp = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var usedUpKey = 0

    /** The next midnight in Pacific time, when Google resets free daily limits. */
    fun nextMidnightPacific(now: Long = System.currentTimeMillis()): Long {
        val zone = java.time.ZoneId.of("America/Los_Angeles")
        return java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /** What a 429 means: the day's allowance is gone, or wait [seconds] for the minute's to come back. */
    internal sealed class Limit {
        object Daily : Limit()
        class Minute(val seconds: Long) : Limit()
    }

    /**
     * Reads a 429's details. A QuotaFailure whose quota ID says "PerDay" is the day's allowance, even when a RetryInfo
     * comes with it (Google sometimes sends one either way); otherwise the RetryInfo's delay, or a minute.
     */
    internal fun limitOf(body: String): Limit {
        val details = runCatching { Json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("details") as? JsonArray }.getOrNull()
            ?: return if (body.contains("perday", true) || body.contains("per_day", true)) Limit.Daily else Limit.Minute(60)
        fun type(o: JsonObject) = o["@type"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val objects = details.mapNotNull { it as? JsonObject }
        fun perDay(s: String?) = s != null && (s.contains("perday", true) || s.contains("per_day", true))
        val daily = objects.filter { type(it).endsWith("QuotaFailure") }.any { f ->
            (f["violations"] as? JsonArray).orEmpty().any { v ->
                val o = v as? JsonObject
                perDay(o?.get("quotaId")?.jsonPrimitive?.contentOrNull) || perDay(o?.get("quotaMetric")?.jsonPrimitive?.contentOrNull)
            }
        }
        if (daily) return Limit.Daily
        val delay = objects.firstOrNull { type(it).endsWith("RetryInfo") }?.get("retryDelay")?.jsonPrimitive?.contentOrNull
            ?.removeSuffix("s")?.toDoubleOrNull()
        // Rounded up: a retry a moment early is one more turned-down request.
        return Limit.Minute(delay?.let { kotlin.math.ceil(it).toLong() }?.coerceAtLeast(1) ?: 60)
    }

    /** A 400 about the thinking setting (a model that takes a budget, not a level, or none). */
    internal fun aboutThinking(body: String) = "thinking" in body.lowercase()

    /** A 400 about the JSON schema (a keyword a model doesn't take). */
    internal fun aboutSchema(body: String) = "schema" in body.lowercase()

    /** The model asked for is gone (retired, or not for this key). */
    private class Gone(val model: String) : IOException(Words.of(R.string.work_gemini_model_gone, model))

    // endregion

    /** The episode edit, on the best Flash model that has free requests left today. Returns the edit and the model. */
    suspend fun edit(r: EditRequest, key: String): Pair<EditResult, String> {
        val a = answer(editModels(ids(key)), AIEditor.SYSTEM + AIEditor.jsonShape, AIEditor.userPrompt(r), key, AIEditor.schema, "medium", 600_000)
        lastEditModel = a.second
        return AIEditor.parse(a.first, r.duration) to a.second
    }

    /** Who speaks in [transcript], and where each turn starts, on Flash-Lite. */
    suspend fun speakers(podcast: String, episode: String, notes: String, transcript: List<Line>, key: String): SpeakersResult {
        val a = answer(quickModels(ids(key)), AIEditor.SPEAKERS + AIEditor.speakersShape, AIEditor.speakersPrompt(podcast, episode, notes, transcript),
            key, AIEditor.speakersSchema, null, 300_000)
        lastQuickModel = a.second
        return AIEditor.parseSpeakers(a.first, transcript)
    }

    /** A short JSON answer (a snip's title), on Flash-Lite. */
    suspend fun quick(system: String, prompt: String, key: String): String {
        val a = answer(quickModels(ids(key)), system, prompt, key, null, null, 90_000)
        lastQuickModel = a.second
        return a.first
    }

    /**
     * Asks the models in [chain] in order until one answers: one whose free day is used up, or that's gone, is skipped
     * for the next. With every one used up, it's [DailyLimit] until the soonest reset.
     */
    private suspend fun answer(chain: List<String>, system: String, prompt: String, key: String, schema: JsonObject?,
                               thinking: String?, timeout: Int): Pair<String, String> = withContext(Dispatchers.IO) {
        // A new key has its own allowance: what the old one used up doesn't count against it (review 6.4).
        if (key.hashCode() != usedUpKey) { usedUp.clear(); usedUpKey = key.hashCode() }
        var soonest: Long? = null
        var last: IOException? = null
        for (model in chain) {
            coroutineContext.ensureActive()
            val until = usedUp[model]
            if (until != null && until > System.currentTimeMillis()) { soonest = minOf(soonest ?: until, until); continue }
            usedUp.remove(model)
            try {
                return@withContext generate(model, system, prompt, key, schema, thinking, timeout) to model
            } catch (e: DailyLimit) {
                soonest = minOf(soonest ?: e.until, e.until)
            } catch (e: Gone) {
                stale = true
                last = e
            }
        }
        soonest?.let { throw DailyLimit(it) }
        throw last ?: IOException(Words.of(R.string.work_gemini_no_model))
    }

    /** One JSON answer from [model], waiting out per-minute limits. */
    private suspend fun generate(model: String, system: String, prompt: String, key: String, schema: JsonObject?,
                                 thinking: String?, timeout: Int): String {
        var withSchema = schema != null
        var withThinking = thinking != null
        var attempt = 0
        while (true) {
            coroutineContext.ensureActive()
            attempt++
            val body = buildJsonObject {
                putJsonObject("systemInstruction") { putJsonArray("parts") { add(buildJsonObject { put("text", system) }) } }
                putJsonArray("contents") {
                    add(buildJsonObject { put("role", "user"); putJsonArray("parts") { add(buildJsonObject { put("text", prompt) }) } })
                }
                putJsonObject("generationConfig") {
                    put("responseMimeType", "application/json")
                    put("temperature", 0.2)
                    if (withSchema) put("responseJsonSchema", schema!!)
                    if (withThinking) putJsonObject("thinkingConfig") { put("thinkingLevel", thinking!!) }
                }
            }
            val (code, text) = request("$BASE/models/$model:generateContent", key, body.toString(), timeout)
            when {
                code in 200..299 -> {
                    val o = Json.parseToJsonElement(text).jsonObject
                    // "blockReason": null isn't a refusal (it read as one, "declined (null)", review 6.4).
                    (o["promptFeedback"] as? JsonObject)?.get("blockReason")?.jsonPrimitive?.contentOrNull?.let { throw IOException(Words.of(R.string.work_gemini_declined, it)) }
                    val cand = o["candidates"]?.jsonArray?.firstOrNull()?.jsonObject ?: throw IOException(Words.of(R.string.work_gemini_no_answer))
                    val finish = cand["finishReason"]?.jsonPrimitive?.contentOrNull
                    if (finish == "MAX_TOKENS") throw IOException(Words.of(R.string.work_gemini_cut_off))
                    if (finish == "SAFETY" || finish == "RECITATION") throw IOException(Words.of(R.string.work_gemini_declined, finish))
                    // A quiet line for debugging a bad edit over USB (adb logcat -s Clearcast): the model, never the key.
                    android.util.Log.i("Clearcast", "Gemini $model answered (schema ${if (withSchema) "on" else "off"}, thinking ${if (withThinking) thinking else "default"})")
                    return cand["content"]?.jsonObject?.get("parts")?.jsonArray
                        ?.filter { it.jsonObject["thought"]?.jsonPrimitive?.contentOrNull != "true" }
                        ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }?.joinToString("") ?: ""
                }
                code == 429 -> when (val limit = limitOf(text)) {
                    // The day's allowance: waiting won't help, and each try would count. The next model, or the reset.
                    Limit.Daily -> {
                        android.util.Log.i("Clearcast", "Gemini $model: free daily limit reached, trying the next model")
                        val until = nextMidnightPacific(); usedUp[model] = until; throw DailyLimit(until)
                    }
                    is Limit.Minute -> {
                        if (attempt > 6) throw error(code, text, model)
                        kotlinx.coroutines.delay(limit.seconds.coerceIn(5, 300) * 1000)
                    }
                }
                code == 404 -> throw Gone(model)
                // A model found later that takes no thinking level, or not this schema: once more without it, so an
                // app that isn't updated keeps working.
                code == 400 && withThinking && aboutThinking(text) -> withThinking = false
                code == 400 && withSchema && aboutSchema(text) -> withSchema = false
                code >= 500 && attempt <= 3 -> kotlinx.coroutines.delay(5000L * attempt)
                else -> throw error(code, text, model)
            }
        }
    }

    private fun error(code: Int, body: String, model: String?): IOException {
        val msg = runCatching { Json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull }.getOrNull() ?: body.take(200)
        return IOException(when {
            // A deleted or mistyped key: Google answers 400 or, lately, 401 (seen Nov 26, 2026).
            (code == 400 || code == 401) && "API key" in msg || code == 401 -> Words.of(R.string.work_gemini_bad_key)
            code == 403 -> Words.of(R.string.work_gemini_not_allowed, msg)
            code == 429 -> Words.of(R.string.work_gemini_busy)
            else -> if (model != null) Words.of(R.string.work_gemini_error_model, code, model, msg) else Words.of(R.string.work_gemini_error, code, msg)
        })
    }

    private fun request(url: String, key: String, json: String?, timeout: Int): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 30_000
        c.readTimeout = timeout
        c.setRequestProperty("x-goog-api-key", key)
        if (json != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(json.toByteArray()) }
        }
        val code = c.responseCode
        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        return code to body
    }
}
