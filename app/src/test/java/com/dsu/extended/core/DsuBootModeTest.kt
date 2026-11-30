package com.dsu.extended.core

import org.junit.Assert.assertEquals
import org.junit.Test

class DsuBootModeTest {
    private val withMarker = listOf("install_status", "one_shot_boot")
    private val withoutMarker = listOf("install_status")

    @Test
    fun pendingBootUsesOneShotMarker() {
        assertEquals(DsuBootMode.ONE_SHOT, DsuBootMode.fromMetadata("0\n", withMarker))
        assertEquals(DsuBootMode.STICKY, DsuBootMode.fromMetadata("1", withoutMarker))
    }

    @Test
    fun successfulStickyBootBypassesOneShotMarker() {
        assertEquals(DsuBootMode.STICKY, DsuBootMode.fromMetadata("ok", withMarker))
        assertEquals(DsuBootMode.STICKY, DsuBootMode.fromMetadata("ok", withoutMarker))
    }

    @Test
    fun markerCanRemainAfterOneShotBootIsConsumed() {
        assertEquals(DsuBootMode.DISABLED, DsuBootMode.fromMetadata("disabled", withMarker))
    }

    @Test
    fun unrecognizedStatesCannotBeTreatedAsSafe() {
        for (status in listOf("", "wipe", "-1", "vendor-specific")) {
            assertEquals(DsuBootMode.UNKNOWN, DsuBootMode.fromMetadata(status, withMarker))
        }
    }

    @Test
    fun staleFirstDialogClickCannotApproveFinalWarning() {
        val first = DsuBootConfirmation.FIRST_WARNING
        val final = DsuBootConfirmation.FINAL_WARNING

        assertEquals(final, first.advance(first))
        assertEquals(final, final.advance(first))
        assertEquals(DsuBootConfirmation.APPROVED, final.advance(final))
    }
}
