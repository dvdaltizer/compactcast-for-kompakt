package app.clearcast.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A report must never carry a key, a token, an email address or the shows someone listens to. */
class ProblemsTest {
    // Made-up keys, built at run time so nothing key-shaped sits in the code.
    private val groq = "gsk_" + "Ab3".repeat(17)
    private val gemini = "AIza" + "x9Y".repeat(12)

    @Test fun hidesTheListenersOwnKeys() {
        val out = Problems.scrub("Groq said no to $groq", listOf(groq))
        assertFalse(groq in out)
        assertTrue("[key]" in out)
    }

    @Test fun hidesAnythingShapedLikeAKey() {
        assertEquals("key [hidden] refused", Problems.scrub("key $gemini refused"))
        assertEquals("Authorization: Bearer [hidden]", Problems.scrub("Authorization: Bearer eyJhbGciOi.abc.def"))
    }

    @Test fun hidesNewGeminiKeysAndSignInTokens() {
        // Google's newer keys start "AQ."; a ChatGPT sign-in token is a JWT (review 4.3).
        val aq = "AQ." + "Ab3_x9Y-".repeat(6)
        assertFalse(aq.substring(3) in Problems.scrub("key $aq refused"))
        val jwt = "eyJ" + "hbGciOiJSUzI1NiJ9".repeat(2) + ".eyJ" + "zdWIiOiIxMjM0NTY3ODkwIn0".repeat(2) + ".c2lnbmF0dXJlc2lnbmF0dXJlc2ln"
        val out = Problems.scrub("refresh failed for $jwt")
        assertFalse(jwt in out)
        assertFalse(jwt.substringBefore('.') in out)
    }

    @Test fun hidesShowsAndEmails() {
        assertEquals("Couldn't load [web address]", Problems.scrub("Couldn't load https://feeds.example.com/my-show/rss?u=12"))
        assertEquals("Signed in as [email]", Problems.scrub("Signed in as someone@example.org"))
    }

    @Test fun keepsTheAiServicesAndErrorCodes() {
        assertEquals("POST https://api.groq.com/… failed", Problems.scrub("POST https://api.groq.com/openai/v1/audio/transcriptions?key=$gemini failed"))
        assertEquals("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", Problems.scrub("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED"))
        assertEquals("  at edit.WorkService.run(WorkService.kt:276)", Problems.scrub("  at edit.WorkService.run(WorkService.kt:276)"))
    }
}
