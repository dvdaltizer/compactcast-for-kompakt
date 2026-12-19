package app.clearcast.android.ui

import app.clearcast.android.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private val all = SettingsIndex.entries(SettingsIndex.Shown())
    private fun titles(q: String, entries: List<SettingsIndex.Entry> = all) = SettingsIndex.search(entries, q).map { it.title }

    @Test fun emptyFindsNothing() {
        assertTrue(titles("").isEmpty())
        assertTrue(titles("   ").isEmpty())
    }

    @Test fun nameFirst() {
        // Speed itself, then the setting whose name has a word starting so, then those found by where or other words.
        val r = titles("sp")
        assertEquals("Speed", r.first())
        assertTrue(r.indexOf("Smart speed") < r.indexOf("Skip cuts"))
    }

    @Test fun joinedWords() {
        assertEquals("Download on Wi-Fi only", titles("wifi").first())
        assertEquals("Download on Wi-Fi only", titles("Wi-Fi").first())
        assertEquals("God's name in vain", titles("gods").first())
        assertTrue("God's name in vain" in titles("god"))
    }

    @Test fun everyWordCounts() {
        assertEquals(listOf("Skip back"), titles("skip ba"))
        assertTrue(titles("speed zebra").isEmpty())
    }

    @Test fun otherWords() {
        assertTrue("Clean listening" in titles("swearing"))
        assertTrue("Export shows" in titles("backup"))
        assertTrue("Skip cuts" in titles("sponsors"))
        assertTrue("Report a problem" in titles("bug"))
        assertEquals("Order", titles("oldest").first())
    }

    @Test fun whereItIs() {
        // Everything on Clean listening's screen, the section first.
        val r = titles("clean")
        assertEquals("Clean listening", r.first())
        assertTrue("Skip sexual content" in r)
    }

    @Test fun opensItsScreen() {
        assertEquals(Screen.SettingsPick("speed"), SettingsIndex.search(all, "speed").first().screen)
        assertEquals(Screen.GroqKey, SettingsIndex.search(all, "groq key").first().screen)
    }

    @Test fun onlyWhatsShown() {
        val device = SettingsIndex.entries(SettingsIndex.Shown(groq = false, gemini = false))
        assertTrue(titles("groq key", device).none { it == "Groq key" })
        assertTrue("Turbo" in titles("turbo", device))
        assertTrue(titles("turbo").isEmpty())
        assertTrue(titles("hidden").isEmpty())
        assertTrue("Hidden tabs" in titles("hidden", SettingsIndex.entries(SettingsIndex.Shown(hiddenTabs = true))))
    }

    @Test fun unique() {
        val keys = all.map { it.title + "|" + it.where }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun accentsDontMatter() {
        // Typed without the marks, or with them: the phone's keyboard may give either.
        assertEquals(listOf("wylacz", "strasse", "ecran"), SettingsIndex.words("Wyłącz Straße écran"))
        assertEquals(SettingsIndex.words("Zażółć gęślą"), SettingsIndex.words("zazolc gesla"))
    }
}
