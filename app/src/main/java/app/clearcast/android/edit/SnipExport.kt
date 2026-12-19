package app.clearcast.android.edit

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import app.clearcast.android.ClearcastApp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Clock
import app.clearcast.android.model.Snip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Where snips can go: Notion (a database), Readwise (highlights) and Obsidian
 * (a Markdown note per episode in a folder you choose). Keys are the ones you
 * pasted, kept in the app's private settings.
 */
object SnipExport {
    enum class Tool(val id: String, val label: String) { Notion("notion", "Notion"), Readwise("readwise", "Readwise"), Obsidian("obsidian", "Obsidian") }

    fun isConnected(t: Tool): Boolean {
        val v = ClearcastApp.settings.v
        return when (t) {
            Tool.Notion -> v.notionKey.isNotBlank() && v.notionDatabase.isNotBlank()
            Tool.Readwise -> v.readwiseKey.isNotBlank()
            Tool.Obsidian -> v.obsidianFolder.isNotBlank()
        }
    }

    fun connected() = Tool.entries.filter { isConnected(it) }

    fun detail(t: Tool): String? {
        val v = ClearcastApp.settings.v
        return when (t) {
            Tool.Notion -> v.notionDatabaseName.ifBlank { null }
            Tool.Readwise -> if (isConnected(t)) Words.of(R.string.snips_connected) else null
            Tool.Obsidian -> v.obsidianFolderName.ifBlank { null }
        }?.takeIf { isConnected(t) }
    }

    fun disconnect(t: Tool) = ClearcastApp.settings.update {
        when (t) {
            Tool.Notion -> it.copy(notionKey = "", notionDatabase = "", notionDatabaseName = "")
            Tool.Readwise -> it.copy(readwiseKey = "")
            Tool.Obsidian -> it.copy(obsidianFolder = "", obsidianFolderName = "")
        }
    }

    /** Sends one snip (with its episode's other snips, for Obsidian's note). */
    suspend fun send(s: Snip, t: Tool, episodeSnips: List<Snip>) = withContext(Dispatchers.IO) {
        when (t) {
            Tool.Notion -> sendNotion(s)
            Tool.Readwise -> sendReadwise(s)
            Tool.Obsidian -> writeObsidian(episodeSnips.ifEmpty { listOf(s) })
        }
    }

    // region HTTP

    private fun http(url: String, method: String, headers: Map<String, String>, body: JsonElement?): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 30_000; c.readTimeout = 60_000
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        return code to text
    }

    private fun problem(service: String, code: Int, body: String): IOException {
        val o = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        val msg = o?.get("message")?.jsonPrimitive?.content ?: (o?.get("error") as? JsonObject)?.get("message")?.jsonPrimitive?.content ?: body.take(200)
        return IOException("$service $code: $msg")
    }

    // endregion

    // region Notion

    private fun notion(path: String, body: JsonElement, key: String = ClearcastApp.settings.v.notionKey): JsonObject {
        if (key.isBlank()) throw IOException(Words.of(R.string.snips_connect_notion))
        val (code, text) = http("https://api.notion.com/v1/$path", "POST",
            mapOf("Authorization" to "Bearer $key", "Notion-Version" to "2022-06-28"), body)
        if (code !in 200..299) throw problem("Notion", code, text)
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun plain(v: JsonElement?): String = (v as? JsonArray)?.joinToString("") { (it as? JsonObject)?.get("plain_text")?.jsonPrimitive?.content ?: "" } ?: ""

    /** A database made before the app was renamed ("Compact Casts Snips", "Compactcast Snips", "Seashell Snips", "Clearcast Snips") is found and kept as it is. */
    private val SNIPS_DATABASES = listOf("CompactCast Snips", "Compact Casts Snips", "Compactcast Snips", "Seashell Snips", "Clearcast Snips")

    /** Checks the key and finds (or makes) the "CompactCast Snips" database on the first page shared with it. Returns where it is. */
    suspend fun connectNotion(key: String): String = withContext(Dispatchers.IO) {
        val k = key.trim()
        val found = notion("search", buildJsonObject {
            put("query", "Snips"); putJsonObject("filter") { put("property", "object"); put("value", "database") }
        }, k)
        val db = (found["results"] as? JsonArray)?.map { it.jsonObject }?.firstOrNull { plain(it["title"]) in SNIPS_DATABASES }
        val (id, name) = if (db != null) db["id"]!!.jsonPrimitive.content to plain(db["title"]) else {
            val pages = notion("search", buildJsonObject {
                putJsonObject("filter") { put("property", "object"); put("value", "page") }; put("page_size", 10)
            }, k)
            val page = (pages["results"] as? JsonArray)?.firstOrNull()?.jsonObject
                ?: throw IOException(Words.of(R.string.snips_notion_no_pages))
            val pageName = (page["properties"] as? JsonObject)?.values?.map { it.jsonObject }
                ?.firstOrNull { it["type"]?.jsonPrimitive?.content == "title" }?.let { plain(it["title"]) }?.ifBlank { null } ?: Words.of(R.string.snips_notion_your_page)
            val made = notion("databases", buildJsonObject {
                putJsonObject("parent") { put("type", "page_id"); put("page_id", page["id"]!!.jsonPrimitive.content) }
                putJsonArray("title") { addJsonObject { put("type", "text"); putJsonObject("text") { put("content", SNIPS_DATABASES.first()) } } }
                putJsonObject("properties") {
                    putJsonObject("Title") { putJsonObject("title") {} }
                    putJsonObject("Show") { putJsonObject("select") {} }
                    for (p in listOf("Episode", "Time", "Summary")) putJsonObject(p) { putJsonObject("rich_text") {} }
                    putJsonObject("Date") { putJsonObject("date") {} }
                }
            }, k)
            made["id"]!!.jsonPrimitive.content to Words.of(R.string.snips_notion_database_in_page, SNIPS_DATABASES.first(), pageName)
        }
        ClearcastApp.settings.update { it.copy(notionKey = k, notionDatabase = id, notionDatabaseName = name) }
        name
    }

    private fun sendNotion(s: Snip) {
        val db = ClearcastApp.settings.v.notionDatabase.ifBlank { throw IOException(Words.of(R.string.snips_connect_notion)) }
        fun text(t: String) = buildJsonObject { putJsonArray("rich_text") { addJsonObject { put("type", "text"); putJsonObject("text") { put("content", t.take(1900)) } } } }
        notion("pages", buildJsonObject {
            putJsonObject("parent") { put("database_id", db) }
            putJsonObject("properties") {
                putJsonObject("Title") { putJsonArray("title") { addJsonObject { put("type", "text"); putJsonObject("text") { put("content", s.title) } } } }
                putJsonObject("Show") { putJsonObject("select") { put("name", s.showTitle.replace(",", " ").take(100)) } }
                put("Episode", text(s.episodeTitle))
                put("Time", text(Clock.format(s.start)))
                put("Summary", text(s.summary))
                putJsonObject("Date") { putJsonObject("date") { put("start", iso(s.createdAt)) } }
            }
            putJsonArray("children") {
                if (s.quote.isNotBlank()) addJsonObject {
                    put("object", "block"); put("type", "quote")
                    putJsonObject("quote") { putJsonArray("rich_text") { addJsonObject { put("type", "text"); putJsonObject("text") { put("content", s.quote.take(1900)) } } } }
                }
                if (s.summary.isNotBlank()) addJsonObject {
                    put("object", "block"); put("type", "paragraph")
                    putJsonObject("paragraph") { putJsonArray("rich_text") { addJsonObject { put("type", "text"); putJsonObject("text") { put("content", s.summary.take(1900)) } } } }
                }
            }
        })
    }

    private fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    // endregion

    // region Readwise

    /** Checks a Readwise access token and keeps it. */
    suspend fun connectReadwise(token: String) = withContext(Dispatchers.IO) {
        val t = token.trim()
        val (code, _) = http("https://readwise.io/api/v2/auth/", "GET", mapOf("Authorization" to "Token $t"), null)
        if (code != 204) throw IOException(Words.of(R.string.snips_readwise_refused))
        ClearcastApp.settings.update { it.copy(readwiseKey = t) }
    }

    private fun sendReadwise(s: Snip) {
        val key = ClearcastApp.settings.v.readwiseKey.ifBlank { throw IOException(Words.of(R.string.snips_connect_readwise)) }
        val (code, text) = http("https://readwise.io/api/v2/highlights/", "POST", mapOf("Authorization" to "Token $key"), buildJsonObject {
            putJsonArray("highlights") {
                addJsonObject {
                    put("text", if (s.quote.isBlank()) s.title else s.quote.take(8000))
                    put("title", s.episodeTitle)
                    put("author", s.showTitle)
                    put("category", "podcasts")
                    put("source_type", "clearcast")
                    put("note", listOf(s.title, s.summary).filter { it.isNotBlank() }.joinToString(" — "))
                    put("location", s.start.toInt())
                    put("location_type", "time_offset")
                    put("highlighted_at", iso(s.createdAt))
                }
            }
        })
        if (code !in 200..299) throw problem("Readwise", code, text)
    }

    // endregion

    // region Obsidian (a folder of Markdown notes)

    /** Keeps the folder chosen in Android's folder picker (permission kept across restarts). */
    fun connectObsidian(tree: Uri) {
        val ctx = ClearcastApp.app
        ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val name = Uri.decode(DocumentsContract.getTreeDocumentId(tree)).substringAfter(':').ifBlank { Words.of(R.string.snips_folder) }
        ClearcastApp.settings.update { it.copy(obsidianFolder = tree.toString(), obsidianFolderName = name) }
    }

    /** Writes (or rewrites) the episode's note with all its snips, so sending again never duplicates. */
    private fun writeObsidian(snips: List<Snip>) {
        val tree = Uri.parse(ClearcastApp.settings.v.obsidianFolder.ifBlank { throw IOException(Words.of(R.string.snips_choose_obsidian_folder)) })
        val first = snips.first()
        val resolver = ClearcastApp.app.contentResolver
        val parentId = DocumentsContract.getTreeDocumentId(tree)
        val name = fileName(first)
        // An existing note of that name, else a new one.
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        var doc: Uri? = null
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) { doc = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)); break }
        }
        val target = doc ?: DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, parentId), "application/octet-stream", name)
            ?: throw IOException(Words.of(R.string.snips_obsidian_couldnt_create))
        resolver.openOutputStream(target, "wt")?.use { it.write(markdown(snips).toByteArray()) } ?: throw IOException(Words.of(R.string.snips_obsidian_couldnt_write))
    }

    private fun fileName(s: Snip): String {
        val clean = "${s.showTitle} - ${s.episodeTitle}".replace(Regex("[/\\\\:*?\"<>|#^\\[\\]]"), " ").trim().take(150)
        return "$clean.md"
    }

    /** One note per episode: its details, then each snip as a heading with the quote and summary. */
    fun markdown(snips: List<Snip>): String {
        val first = snips.first()
        // Quoted YAML values escaped: an episode title with a quote mark broke the note's details (review 8.12).
        fun yaml(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""
        val out = StringBuilder("---\nshow: ${yaml(first.showTitle)}\nepisode: ${yaml(first.episodeTitle)}\nsource: CompactCast\n---\n\n# ${first.episodeTitle}\n\n*${first.showTitle}*\n")
        for (s in snips.sortedBy { it.start }) {
            out.append("\n## ${s.title} (${Clock.format(s.start)})\n\n")
            if (s.quote.isNotBlank()) out.append("> ").append(s.quote).append("\n\n")
            if (s.summary.isNotBlank()) out.append(s.summary).append("\n")
        }
        return out.toString()
    }

    // endregion
}
