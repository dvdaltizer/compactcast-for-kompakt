package app.clearcast.android

import app.clearcast.android.model.Sealed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Security check-up 2026-11-12, SEC-1: keys are sealed on the phone, and nothing breaks where they can't be. */
class SealedTest {
    @Test fun plainValuesSavedBeforeStillRead() {
        assertEquals("gsk_example", Sealed.open("gsk_example"))
        assertEquals("", Sealed.open(null))
        assertEquals("", Sealed.seal(""))
    }

    @Test fun aSealedValueThatCantBeOpenedReadsAsSignedOut() {
        assertEquals("", Sealed.open("s1:bm90:bm90"))
        assertEquals("", Sealed.open("s1:garbage"))
    }

    @Test fun withNoKeystoreNothingIsLostOrChanged() {
        // Robolectric has no AndroidKeyStore: values are kept as they are, and a migration leaves the plain copy.
        assertEquals("gsk_example", Sealed.seal("gsk_example"))
        assertFalse(Sealed.isSealed(Sealed.seal("gsk_example")))
        assertNull(Sealed.migrate("gsk_example"))
        assertNull(Sealed.migrate(""))
    }
}
