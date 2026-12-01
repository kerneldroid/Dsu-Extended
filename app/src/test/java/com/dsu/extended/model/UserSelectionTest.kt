package com.dsu.extended.model

import org.junit.Assert.assertEquals
import org.junit.Test

class UserSelectionTest {

    @Test
    fun parseUserDataSizeHandlesValidInvalidAndOverflowInputs() {
        assertEquals(8L * 1024L * 1024L * 1024L, UserSelection.parseUserDataSizeBytes("8 GB"))
        assertEquals(DSUConstants.DEFAULT_USERDATA, UserSelection.parseUserDataSizeBytes("not-a-number"))
        assertEquals(DSUConstants.DEFAULT_USERDATA, UserSelection.parseUserDataSizeBytes("0"))
        assertEquals(DSUConstants.DEFAULT_USERDATA, UserSelection.parseUserDataSizeBytes("999999999999999999999999"))
        assertEquals(4096L * 1024L * 1024L * 1024L, UserSelection.parseUserDataSizeBytes("100000"))
    }

    @Test
    fun parseImageSizeHandlesValidAndInvalidInputs() {
        assertEquals(3221225472L, UserSelection.parseImageSizeBytes("3221225472"))
        assertEquals(DSUConstants.DEFAULT_IMAGE_SIZE, UserSelection.parseImageSizeBytes("abc"))
        assertEquals(DSUConstants.DEFAULT_IMAGE_SIZE, UserSelection.parseImageSizeBytes("0"))
        assertEquals(DSUConstants.DEFAULT_IMAGE_SIZE, UserSelection.parseImageSizeBytes(""))
    }
}
