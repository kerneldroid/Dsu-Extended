package com.dsu.extended.util

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class StorageUtilsTest {

    @Test
    fun formatSizeUsesConsistentUnitsAndLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ru-RU"))
            assertEquals("0 B", StorageUtils.formatSize(-100L))
            assertEquals("512 B", StorageUtils.formatSize(512L))
            assertEquals("1.5 KB", StorageUtils.formatSize(1536L))
            assertEquals("2.0 MB", StorageUtils.formatSize(2L * 1024L * 1024L))
            assertEquals("4.5 GB", StorageUtils.formatSize((4.5 * 1024 * 1024 * 1024).toLong()))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
