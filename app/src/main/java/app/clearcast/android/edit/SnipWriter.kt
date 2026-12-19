package app.clearcast.android.edit

import app.clearcast.android.ClearcastApp
import app.clearcast.android.R
import app.clearcast.android.Words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Writes a snip's title and one-line summary with the AI editor in Settings
 * (ChatGPT or Gemini). Without one, or offline, the title is the quote's
 * opening words.
 */
object SnipWriter {
    private const val INSTRUCTIONS = "You title a moment someone saved while listening to a podcast. Given the words said, answer " +
        "with only a JSON object: {\"title\": a specific 3-8 word title for the idea in it, \"summary\": one sentence (under 25 " +
        "words) on what is said}. Write about the content, not the podcast or the listener. No quotes around the title. " +
        "Write both in the language the words are in."

    fun fallbackTitle(quote: String): String {
        val words = quote.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return Words.of(R.string.snips_untitled)
        return words.take(8).joinToString(" ") + if (words.size > 8) "…" else ""
    }

    suspend fun write(quote: String, show: String, episode: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val fallback = fallbackTitle(quote) to ""
        if (quote.length <= 20) return@withContext fallback
        val o = ask(INSTRUCTIONS, "Podcast: $show\nEpisode: $episode\n\nWhat was said:\n${quote.take(4000)}") ?: return@withContext fallback
        val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim()?.trim('"', '“', '”').orEmpty()
        val summary = o["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        (title.ifBlank { fallback.first }.take(80)) to summary
    }

    private const val PICK = "Someone pressed Snip while listening to a podcast, to save what they just heard. You get the transcript " +
        "lines around that moment, numbered; the line playing when they pressed is marked with ▶. Pick the passage they most likely " +
        "wanted: the complete thought or point being made at that moment, from where it begins (never mid-sentence) to where it ends. " +
        "It usually ends on the marked line, or a line or two after if that sentence or point carries on. Usually 1 to 8 lines, never " +
        "more than 15. Answer with only a JSON object: {\"first\": line number, \"last\": line number}."

    /** Which of [lines] (the snip editor's) to keep, given the one playing at the press. Null without an AI or offline. */
    suspend fun pick(lines: List<String>, playing: Int, show: String, episode: String): IntRange? = withContext(Dispatchers.IO) {
        val user = "Podcast: $show\nEpisode: $episode\n\n" +
            lines.withIndex().joinToString("\n") { (i, t) -> (if (i == playing) "▶ " else "") + "[$i] $t" }
        val o = ask(PICK, user) ?: return@withContext null
        val a = o["first"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return@withContext null
        val b = o["last"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return@withContext null
        if (a < 0 || b >= lines.size || b < a) null else a..b
    }

    /** One short question to the AI editor in Settings, answered as a JSON object. */
    private suspend fun ask(instructions: String, user: String): JsonObject? {
        val settings = ClearcastApp.settings.v
        val text = runCatching {
            if (settings.editor == "gemini") {
                if (settings.geminiKey.isBlank()) return null
                // Flash-Lite: its own free allowance, so Flash's is kept for episode edits.
                Gemini.quick(instructions, user, settings.geminiKey)
            } else {
                if (!ChatGPT.planAllowed(ChatGPT.session.value)) return null
                if (ChatGPT.models.value.isEmpty()) ChatGPT.loadModels()
                val model = settings.chatModel.ifBlank { ChatGPT.models.value.firstOrNull()?.slug ?: return null }
                chatGPT(instructions, user, model)
            }
        }.getOrNull() ?: return null
        val a = text.indexOf('{')
        val b = text.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return runCatching { Json.parseToJsonElement(text.substring(a, b + 1)).jsonObject }.getOrNull()
    }

    private suspend fun chatGPT(instructions: String, user: String, model: String): String {
        val token = ChatGPT.accessToken()
        val body = buildJsonObject {
            put("model", model); put("store", false); put("stream", true); put("instructions", instructions)
            put("input", buildJsonArray { add(buildJsonObject { put("role", "user"); put("content", user) }) })
        }
        val c = URL("https://api.openai.com/v1/responses").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 30_000; c.readTimeout = 90_000
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Accept", "text/event-stream")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        if (c.responseCode !in 200..299) error("ChatGPT ${c.responseCode}")
        val text = StringBuilder()
        c.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (!line.startsWith("data:")) continue
                val ev = runCatching { Json.parseToJsonElement(line.removePrefix("data:").trim()).jsonObject }.getOrNull() ?: continue
                when (ev["type"]?.jsonPrimitive?.contentOrNull) {
                    "response.output_text.delta" -> text.append(ev["delta"]?.jsonPrimitive?.contentOrNull ?: "")
                    "response.output_text.done" -> if (text.isEmpty()) text.append(ev["text"]?.jsonPrimitive?.contentOrNull ?: "")
                }
            }
        }
        return text.toString()
    }
}
