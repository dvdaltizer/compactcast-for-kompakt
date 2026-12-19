package app.clearcast.android.edit

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which Gemini models do which job, from the IDs Google lists for a key (as of Nov 26, 2026, and made-up later ones). */
class GeminiModelsTest {
    private val today = listOf(
        "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro",
        "gemini-3-flash-preview", "gemini-3.1-flash-lite", "gemini-3.5-flash", "gemini-3.5-flash-lite",
        "gemini-3.6-flash", "gemini-3.7-flash", "gemini-3.8-flash",
        "gemini-4-hydrogen", "gemini-4-neon", "gemini-flash-latest", "gemini-flash-lite-latest",
    )

    @Test fun editsUseStableFlashNewestFirst() {
        // Not 2.5 Flash (answered by Flash-Lite from Dec 1), not the forwarding 3.5 and 3.7, previews, -latest or Gemini 4.
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.6-flash"), Gemini.editModels(today))
    }

    @Test fun smallJobsUseStableFlashLiteNewestFirst() {
        // Not 2.5 Flash-Lite: 2.5 models reject a thinking level.
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite"), Gemini.quickModels(today))
    }

    @Test fun versionsCompareAsNumbers() {
        assertEquals(listOf("gemini-3.10-flash", "gemini-3.9-flash", "gemini-3.8-flash"),
            Gemini.editModels(listOf("gemini-3.8-flash", "gemini-3.10-flash", "gemini-3.9-flash")))
        assertEquals(listOf("gemini-4-flash", "gemini-3.8-flash"), Gemini.editModels(listOf("gemini-3.8-flash", "gemini-4-flash")))
    }

    @Test fun nothingStableListedFallsBackToTheBuiltInLists() {
        assertEquals(Gemini.BUILT_IN_EDIT, Gemini.editModels(emptyList()))
        assertEquals(Gemini.BUILT_IN_QUICK, Gemini.quickModels(emptyList()))
        assertEquals(Gemini.BUILT_IN_EDIT, Gemini.editModels(listOf("gemini-3-flash-preview", "gemini-flash-latest", "gemini-2.5-flash")))
    }

    @Test fun noFamilyBorrowsTheOther() {
        assertEquals(Gemini.BUILT_IN_EDIT, Gemini.editModels(listOf("gemini-3.5-flash-lite")))
        assertEquals(Gemini.BUILT_IN_QUICK, Gemini.quickModels(listOf("gemini-3.8-flash")))
    }
}
