package app.mihonsy.komga.ui

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TabSnapshotDiskTest {
    @TempDir lateinit var directory: File

    @Test
    fun accountIsolationAndCorruptCacheFallback() = runTest {
        val disk = TabSnapshotDisk(directory)
        disk.write("a", "library", String.serializer(), "shelf")
        val reopened = TabSnapshotDisk(directory)
        assertEquals("shelf", reopened.read("a", "library", String.serializer()))
        assertNull(reopened.read("b", "library", String.serializer()))
        directory.listFiles()!!.single().writeText("{")
        assertNull(reopened.read("a", "library", String.serializer()))
    }

    @Test
    fun readsNeitherTouchOldSnapshotsNorChangeLegacyNames() = runTest {
        val disk = TabSnapshotDisk(directory)
        disk.write("a", "library", String.serializer(), "shelf")
        val file = directory.listFiles()!!.single()
        assertEquals("7bdbc5357dcd74b342ea7261684a41a7aff83274026e9c0bdb9e8bf3a1018ba5.json", file.name)
        assertTrue(file.setLastModified(10_000L))
        repeat(2) {
            val saved = requireNotNull(disk.readSnapshot("a", "library", String.serializer()))
            assertEquals(10_000L, saved.checkedAt)
            assertEquals(10_000L, file.lastModified())
        }
        disk.write("a", "library", String.serializer(), "shelf")
        assertTrue(isShelfSnapshotFresh(file.lastModified()))
        assertNull(disk.readSnapshot("b", "library", String.serializer()))
    }

    @Test
    fun snapshotAgeRejectsMissingFutureAndExpiredTimes() {
        val now = SHELF_REFRESH_MS * 10
        assertFalse(isShelfSnapshotFresh(0, now))
        assertFalse(isShelfSnapshotFresh(now + 1, now))
        assertFalse(isShelfSnapshotFresh(now - SHELF_REFRESH_MS, now))
        assertTrue(isShelfSnapshotFresh(now - SHELF_REFRESH_MS + 1, now))
        assertTrue(isShelfSnapshotFresh(now, now))
    }

    @Test
    fun oversizedResponseNeverReplacesACompleteSnapshot() = runTest {
        val disk = TabSnapshotDisk(directory)
        disk.write("a", "recent", String.serializer(), "old")
        disk.write("a", "recent", String.serializer(), "x".repeat(5 * 1024 * 1024))
        val fallback = requireNotNull(disk.readSnapshot("a", "recent", String.serializer()))
        assertEquals("old", fallback.value)
        assertFalse(isShelfSnapshotFresh(fallback.checkedAt))
        assertFalse(directory.listFiles()!!.any { it.extension == "part" })
    }
}
