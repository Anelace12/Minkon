package app.mihonsy.komga.data.download

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DownloadedArchiveTest {
    @Test fun anHttpSuccessOrAnExtensionIsNotProofOfAnOfflineBook() {
        assertFalse(readableDownload(emptyList(), 0) { true })
        assertFalse(readableDownload(listOf("cover.jpg"), 24) { true })
        assertFalse(readableDownload(listOf("1.png", "2.png"), 2) { it == "1.png" })
        assertFalse(readableDownload(listOf("1.png", "1.png"), 2) { true })
        assertFalse(readableDownload(listOf("error.png"), 0) { false })
        assertTrue(readableDownload(listOf("1.png", "2.png"), 0) { true })
        assertTrue(readableDownload(listOf("1.png", "2.png"), 2) { true })
    }
}
