package app.clearcast.android.model

/**
 * The setup code slowpixels.com/setup draws on a computer's screen, so a listener can hand CompactCast their Groq and
 * Gemini keys with the camera instead of typing them on E Ink:
 *
 *     slowpixels-keys:v1?groq=<percent-encoded>&gemini=<percent-encoded>
 *
 * Either key alone is fine. Values are trimmed, empty ones and unknown names are ignored, and anything else (a web
 * link, another app's code, a later version) is not a setup code. Nothing here is ever logged: the text holds keys.
 */
object SetupQr {
    const val SCHEME = "slowpixels-keys:"
    const val VERSION = "v1"

    data class Keys(val groq: String?, val gemini: String?) {
        val any get() = groq != null || gemini != null
    }

    /** The keys in [text], or null when it isn't a CompactCast setup code with at least one key. */
    fun parse(text: String): Keys? {
        val t = text.trim()
        if (!t.startsWith(SCHEME, ignoreCase = true)) return null
        val rest = t.substring(SCHEME.length)
        val version = rest.substringBefore('?')
        if (!version.equals(VERSION, ignoreCase = true) || '?' !in rest) return null
        var groq: String? = null
        var gemini: String? = null
        for (pair in rest.substringAfter('?').split('&')) {
            val name = pair.substringBefore('=').trim().lowercase()
            val value = decode(pair.substringAfter('=', "")).trim().takeIf { it.isNotEmpty() } ?: continue
            if (value.any { it.isWhitespace() || it.isISOControl() }) return null
            when (name) {
                "groq" -> groq = value
                "gemini" -> gemini = value
            }
        }
        return Keys(groq, gemini).takeIf { it.any }
    }

    /** Percent-decoding as encodeURIComponent writes it ('+' stays a plus; a broken escape is kept as it is). */
    internal fun decode(s: String): String {
        if ('%' !in s) return s
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            // Two hex digits exactly: toIntOrNull(16) took a sign too ("%-1"), making a stray byte (review 8.8).
            val hi = if (c == '%' && i + 2 < s.length) s[i + 1].digitToIntOrNull(16) else null
            val lo = if (hi != null) s[i + 2].digitToIntOrNull(16) else null
            val hex = if (hi != null && lo != null) hi * 16 + lo else null
            if (hex != null) {
                out.write(hex)
                i += 3
            } else {
                out.write(c.toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        return out.toString("UTF-8")
    }
}
