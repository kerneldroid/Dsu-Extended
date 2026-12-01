package com.dsu.extended.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogsStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun storedLogTypeFromSlugResolvesKnownAndUnknown() {
        assertEquals(StoredLogType.INSTALLATION, StoredLogType.fromSlug("installation"))
        assertEquals(StoredLogType.GSI, StoredLogType.fromSlug("gsi"))
        assertEquals(StoredLogType.OTHER, StoredLogType.fromSlug("unknown_type"))
    }

    @Test
    fun sanitizeTitleRemovesUnsafeCharsAndCapsLength() {
        assertEquals("GSI_snapshot_2026", LogsStore.sanitizeTitle("  GSI / snapshot : 2026*? "))
        assertEquals("log", LogsStore.sanitizeTitle("///:::**"))
        val longTitle = "a".repeat(100)
        assertEquals(64, LogsStore.sanitizeTitle(longTitle).length)
    }

    @Test
    fun parseReadRenameAndDeleteLogWorkEndToEnd() {
        val dir = tempFolder.newFolder("dsu_logs")
        val file = File(dir, "gsi_20261130_120000_initial_capture.log")
        file.writeText("gsid test log content", Charsets.UTF_8)

        val parsed = LogsStore.parseFile(file)
        assertEquals(StoredLogType.GSI, parsed.type)
        assertEquals("initial capture", parsed.title)
        assertEquals("gsid test log content", LogsStore.readLog(file.absolutePath))

        val renamed = LogsStore.renameLog(file.absolutePath, "Updated Capture")
        assertNotNull(renamed)
        assertEquals("Updated Capture", renamed!!.title)
        assertTrue(File(renamed.filePath).exists())
        assertFalse(file.exists())

        assertTrue(LogsStore.deleteLog(renamed.filePath))
        assertFalse(File(renamed.filePath).exists())
        assertNull(LogsStore.renameLog(renamed.filePath, "Missing"))
    }
}
