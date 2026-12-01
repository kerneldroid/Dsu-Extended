package com.dsu.extended.util

import org.junit.Assert.assertEquals
import org.junit.Test

class FilenameUtilsTest {

    @Test
    fun appendToDigitsExtractsDigitsAndAppendsSuffix() {
        assertEquals("8GB", FilenameUtils.appendToDigitsToString("8 GB", "GB"))
        assertEquals("2048MB", FilenameUtils.appendToDigitsToString("size: 2048", "MB"))
        assertEquals("", FilenameUtils.appendToDigitsToString("no digits here", "GB"))
        assertEquals("", FilenameUtils.appendToDigitsToString("", "GB"))
    }

    @Test
    fun getDigitsReturnsOnlyNumericCharacters() {
        assertEquals("12345", FilenameUtils.getDigits("v1.2.3-45"))
        assertEquals("", FilenameUtils.getDigits("abc"))
    }
}
