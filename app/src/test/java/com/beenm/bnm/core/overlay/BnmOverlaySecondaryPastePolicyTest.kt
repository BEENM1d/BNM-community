package com.beenm.bnm.core.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BnmOverlaySecondaryPastePolicyTest {

    @Test
    fun defaultModeAllowsCopyFallback() {
        assertEquals(
            BnmOverlaySecondaryPastePolicy.DIRECT_WITH_COPY_FALLBACK,
            BnmOverlaySecondaryPastePolicy.normalize(null)
        )
        assertTrue(BnmOverlaySecondaryPastePolicy.allowsCopyFallback(null))
        assertTrue(
            BnmOverlaySecondaryPastePolicy.allowsCopyFallback(
                BnmOverlaySecondaryPastePolicy.DIRECT_WITH_COPY_FALLBACK
            )
        )
    }

    @Test
    fun forceDirectModeNeverFallsBackToCopy() {
        assertEquals(
            BnmOverlaySecondaryPastePolicy.FORCE_DIRECT,
            BnmOverlaySecondaryPastePolicy.normalize(BnmOverlaySecondaryPastePolicy.FORCE_DIRECT)
        )
        assertFalse(
            BnmOverlaySecondaryPastePolicy.allowsCopyFallback(
                BnmOverlaySecondaryPastePolicy.FORCE_DIRECT
            )
        )
    }

    @Test
    fun unknownModeNormalizesToSafeDefault() {
        assertEquals(
            BnmOverlaySecondaryPastePolicy.DIRECT_WITH_COPY_FALLBACK,
            BnmOverlaySecondaryPastePolicy.normalize("something-else")
        )
        assertTrue(BnmOverlaySecondaryPastePolicy.allowsCopyFallback("something-else"))
    }
}
