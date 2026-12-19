package eu.kanade.tachiyomi.ui.reader.viewer

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReaderImageProcessingTest {
    private val image = Buffer().write(byteArrayOf(-1, -40, -1)).write(ByteArray(13))

    @Test
    fun onlyReadersThatCannotSnapshotHardwareTilesRequireSoftwareDecoding() {
        for (api in listOf(26, 27, 28, 35)) {
            assertEquals(api <= 27, needsSoftwareTiles(api, eink = false, holdWhileLoading = true))
            assertEquals(false, needsSoftwareTiles(api, eink = false, holdWhileLoading = false))
            assertEquals(true, needsSoftwareTiles(api, eink = true, holdWhileLoading = false))
            assertEquals(true, needsSoftwareTiles(api, eink = true, holdWhileLoading = true))
        }
    }

    @Test
    fun denoisingWorksWithoutUpscalingAndDoesNotConsumePageBytes() {
        for (filters in listOf(false, true)) {
            assertEquals(ReaderImageProcessing.ENHANCE, readerImageProcessing(image, 0, 1, false, filters))
            assertEquals(ReaderImageProcessing.ENHANCE, readerImageProcessing(image, 2, 0, false, filters))
            assertEquals(ReaderImageProcessing.ENHANCE, readerImageProcessing(image, 5, 1, false, filters))
        }
        assertEquals(16L, image.size)
    }

    @Test
    fun unfilteredPagesAndIneligibleInputsAvoidEnhancement() {
        assertEquals(ReaderImageProcessing.DIRECT, readerImageProcessing(image, 0, 0, false, false))
        assertEquals(ReaderImageProcessing.FILTERS_ONLY, readerImageProcessing(image, 0, 0, false, true))
        assertEquals(ReaderImageProcessing.FILTERS_ONLY, readerImageProcessing(image, 0, 1, true, true))
        assertEquals(ReaderImageProcessing.DIRECT, readerImageProcessing(image, 0, 1, true, false))
        val archive = Buffer().writeUtf8("PK").write(ByteArray(16))
        assertEquals(ReaderImageProcessing.DIRECT, readerImageProcessing(archive, 0, 1, false, true))
    }
}
