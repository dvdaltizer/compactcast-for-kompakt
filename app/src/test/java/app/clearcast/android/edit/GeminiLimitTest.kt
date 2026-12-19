package app.clearcast.android.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class GeminiLimitTest {
    private val pacific = ZoneId.of("America/Los_Angeles")

    @Test fun resetsAtTheNextMidnightPacific() {
        val evening = ZonedDateTime.of(2026, 11, 26, 21, 30, 0, 0, pacific).toInstant().toEpochMilli()
        assertEquals(ZonedDateTime.of(2026, 11, 27, 0, 0, 0, 0, pacific).toInstant().toEpochMilli(), Gemini.nextMidnightPacific(evening))
        // Just after midnight, it's the midnight after.
        val early = ZonedDateTime.of(2026, 11, 27, 0, 0, 1, 0, pacific).toInstant().toEpochMilli()
        assertEquals(ZonedDateTime.of(2026, 11, 28, 0, 0, 0, 0, pacific).toInstant().toEpochMilli(), Gemini.nextMidnightPacific(early))
    }

    @Test fun aDailyQuotaWinsOverItsRetryInfo() {
        // Google can send a RetryInfo with a daily exhaustion: the QuotaFailure's "PerDay" decides.
        val body = """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","details":[
            {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[{"quotaMetric":"generativelanguage.googleapis.com/generate_content_free_tier_requests","quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]},
            {"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"42s"}]}}"""
        assertTrue(Gemini.limitOf(body) is Gemini.Limit.Daily)
    }

    @Test fun aMinuteQuotaWaitsAsAsked() {
        val body = """{"error":{"code":429,"details":[
            {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[{"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]},
            {"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"23.5s"}]}}"""
        val limit = Gemini.limitOf(body)
        assertTrue(limit is Gemini.Limit.Minute)
        assertEquals(24L, (limit as Gemini.Limit.Minute).seconds) // rounded up: a moment early is one more refusal
    }

    @Test fun withoutDetailsAMinute() {
        assertEquals(60L, (Gemini.limitOf("""{"error":{"code":429,"message":"Resource exhausted"}}""") as Gemini.Limit.Minute).seconds)
        assertTrue(Gemini.limitOf("not json, but GenerateRequestsPerDayPerProjectPerModel") is Gemini.Limit.Daily)
    }

    @Test fun fourHundredsAboutThinkingOrSchema() {
        assertTrue(Gemini.aboutThinking("""{"error":{"code":400,"message":"Invalid value at 'generation_config.thinking_config.thinking_level'"}}"""))
        assertTrue(Gemini.aboutSchema("""{"error":{"code":400,"message":"Unknown name \"responseJsonSchema\" at 'generation_config'"}}"""))
    }
}
