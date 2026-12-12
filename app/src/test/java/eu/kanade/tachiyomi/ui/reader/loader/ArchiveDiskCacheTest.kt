package eu.kanade.tachiyomi.ui.reader.loader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class ArchiveDiskCacheTest {
    @Test
    fun nestedPagesWithIdenticalBasenamesRemainDistinctAndInArchiveOrder() {
        val entries = listOf("a/001.png", "a/002.png", "b/001.png", "b/002.png", "no-extension")
        val names = entries.mapIndexed(::archiveDiskName)
        assertEquals(entries.size, names.toSet().size)
        assertEquals(names.sorted(), names)
        assertFalse(names.any { '/' in it })
        assertEquals("png", names[2].substringAfterLast('.'))
    }
}
