package com.dsu.extended.util

import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Test

class GsiLogFilterLocaleTest {

    @Test
    fun matchesGsiTagsAndKeywordsUnderTurkishLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertTrue(GsiLogFilter.shouldInclude("I/GSID: Installing dynamic system"))
            assertTrue(GsiLogFilter.shouldInclude("E/init: GSI_IMAGE mount failed"))
            assertTrue(GsiLogFilter.filterKernel("I/kernel: DM-VERITY error on block").isNotBlank())
        } finally {
            Locale.setDefault(previous)
        }
    }
}
