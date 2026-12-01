package com.dsu.extended.installer.adb

import com.dsu.extended.model.DSUConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallationCmdlineTest {

    @Test
    fun buildsCmdlineWithExplicitSystemSize() {
        val cmd = InstallationCmdline(
            Triple(2L * 1024L * 1024L * 1024L, "'file:///storage/emulated/0/system.img.gz'", 3L * 1024L * 1024L * 1024L),
        ).getCmd()

        assertEquals(
            "am start-activity -n com.android.dynsystem/com.android.dynsystem.VerificationActivity " +
                "-a android.os.image.action.START_INSTALL " +
                "-d 'file:///storage/emulated/0/system.img.gz' " +
                "--el KEY_USERDATA_SIZE 2147483648 " +
                "--el KEY_SYSTEM_SIZE 3221225472",
            cmd,
        )
    }

    @Test
    fun omitsSystemSizeWhenDefault() {
        val cmd = InstallationCmdline(
            Triple(4294967296L, "'file:///storage/emulated/0/dsu.zip'", DSUConstants.DEFAULT_IMAGE_SIZE),
        ).getCmd()

        assertTrue(cmd.contains("--el KEY_USERDATA_SIZE 4294967296"))
        assertFalse(cmd.contains("KEY_SYSTEM_SIZE"))
    }
}
