package eu.kanade.presentation.reader

import eu.kanade.presentation.reader.components.pageJumpIndex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PageJumpTest {
    @Test
    fun displayedPageMapsToTheSameIndexInAnyReadingDirection() {
        assertEquals(0, pageJumpIndex("1", 200))
        assertEquals(100, pageJumpIndex("101", 200))
        assertEquals(199, pageJumpIndex("200", 200))
    }

    @Test
    fun invalidOrUnavailablePagesCannotBeSubmitted() {
        for (input in listOf("", "0", "-1", "6", "1.5", "abc", "2147483648")) {
            assertNull(pageJumpIndex(input, 5))
        }
        assertNull(pageJumpIndex("1", 0))
    }
}
