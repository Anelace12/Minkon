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
    fun oversizedResponseNeverReplacesACompleteSnapshot() = runTest {
        val disk = TabSnapshotDisk(directory)
        disk.write("a", "recent", String.serializer(), "old")
        disk.write("a", "recent", String.serializer(), "x".repeat(5 * 1024 * 1024))
        assertEquals("old", disk.read("a", "recent", String.serializer()))
        assertFalse(directory.listFiles()!!.any { it.extension == "part" })
    }
}
