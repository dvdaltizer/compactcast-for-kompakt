package app.clearcast.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Made-up keys only: real ones never go in tests. */
class SetupQrTest {
    private val groq = "gsk_TEST0000000000000000000000000000000000000000000000"
    private val gemini = "AIzaTEST-0000000000000000000000_000000"

    @Test fun bothKeys() {
        assertEquals(SetupQr.Keys(groq, gemini), SetupQr.parse("slowpixels-keys:v1?groq=$groq&gemini=$gemini"))
    }

    @Test fun eitherOrder() {
        assertEquals(SetupQr.Keys(groq, gemini), SetupQr.parse("slowpixels-keys:v1?gemini=$gemini&groq=$groq"))
    }

    @Test fun groqOnly() {
        assertEquals(SetupQr.Keys(groq, null), SetupQr.parse("slowpixels-keys:v1?groq=$groq"))
        assertEquals(SetupQr.Keys(groq, null), SetupQr.parse("slowpixels-keys:v1?groq=$groq&gemini="))
    }

    @Test fun geminiOnly() {
        assertEquals(SetupQr.Keys(null, gemini), SetupQr.parse("slowpixels-keys:v1?gemini=$gemini"))
        assertEquals(SetupQr.Keys(null, gemini), SetupQr.parse("slowpixels-keys:v1?groq=%20%20&gemini=$gemini"))
    }

    @Test fun urlEncoded() {
        // As the page's encodeURIComponent writes them; '+' stays a plus, and a broken escape is kept as typed.
        assertEquals(SetupQr.Keys("gsk_a-b_c.d~e", "AIza/x+y=z"),
            SetupQr.parse("slowpixels-keys:v1?groq=gsk_a-b_c.d%7Ee&gemini=AIza%2Fx%2By%3Dz"))
        assertEquals(SetupQr.Keys("gsk_a+b", null), SetupQr.parse("slowpixels-keys:v1?groq=gsk_a+b"))
        assertEquals("100%", SetupQr.decode("100%"))
        assertEquals("a%zzb", SetupQr.decode("a%zzb"))
        // A sign isn't a hex digit: kept as typed, not turned into a stray byte (review 8.8).
        assertEquals("a%-1b", SetupQr.decode("a%-1b"))
        assertEquals("a%+1b", SetupQr.decode("a%+1b"))
    }

    @Test fun whitespaceTrimmed() {
        assertEquals(SetupQr.Keys(groq, gemini), SetupQr.parse("  slowpixels-keys:v1?groq=%20$groq%0A&gemini=$gemini \n"))
        assertEquals(SetupQr.Keys(groq, null), SetupQr.parse("SLOWPIXELS-KEYS:V1?GROQ=$groq"))
    }

    @Test fun unknownNamesIgnored() {
        assertEquals(SetupQr.Keys(groq, null), SetupQr.parse("slowpixels-keys:v1?groq=$groq&notion=abc&x"))
    }

    @Test fun notASetupCode() {
        assertNull(SetupQr.parse("https://www.slowpixels.com/setup"))
        assertNull(SetupQr.parse("WIFI:S:Home;T:WPA;P:secret;;"))
        assertNull(SetupQr.parse("just some text"))
        assertNull(SetupQr.parse(""))
        assertNull(SetupQr.parse("slowpixels-keys:v2?groq=$groq"))
        assertNull(SetupQr.parse("slowpixels-keys:v1"))
        assertNull(SetupQr.parse("slowpixels-keys:v1?"))
        assertNull(SetupQr.parse("slowpixels-keys:v1?groq=&gemini="))
        assertNull(SetupQr.parse("slowpixels-keys:v1?notion=abc"))
        assertNull(SetupQr.parse("slowpixels-keys:v1?groq=gsk_one%20two"))
    }
}
