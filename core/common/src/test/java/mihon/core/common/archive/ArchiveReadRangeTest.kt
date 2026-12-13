package mihon.core.common.archive

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ArchiveReadRangeTest {
    @Test
    fun shortReadsPreserveBothSidesAndReportOnlyNewBytes() {
        val dst = ByteArray(8) { 99 }
        val count = readArchiveRange(dst, 2, 3) {
            assertEquals(3, it.remaining())
            it.put(1).put(2)
        }
        assertEquals(2, count)
        assertArrayEquals(byteArrayOf(99, 99, 1, 2, 99, 99, 99, 99), dst)
        assertEquals(-1, readArchiveRange(dst, 4, 3) {})
    }

    @Test
    fun emptyReadsValidateBoundsWithoutTouchingTheEntry() {
        val dst = ByteArray(8)
        assertEquals(0, readArchiveRange(dst, 8, 0) { error("Consumed entry") })
        assertThrows(IndexOutOfBoundsException::class.java) {
            readArchiveRange(dst, 9, 0) { error("Consumed entry") }
        }
    }
}
