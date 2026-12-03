package io.github.khazens.onlypdf.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageNumberTest {
    @Test
    fun validNumbersBecomeZeroBasedIndexes() {
        assertEquals(0, parsePageNumber("1", 10))
        assertEquals(9, parsePageNumber("10", 10))
        assertEquals(4, parsePageNumber(" 5 ", 10))
    }

    @Test
    fun invalidInputIsRejected() {
        assertNull(parsePageNumber("", 10))
        assertNull(parsePageNumber("0", 10))
        assertNull(parsePageNumber("11", 10))
        assertNull(parsePageNumber("-3", 10))
        assertNull(parsePageNumber("abc", 10))
        assertNull(parsePageNumber("99999999999999", 10)) // overflows Int
    }
}
