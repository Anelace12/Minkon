package app.mihonsy.komga.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException

class LocalRootTest {
    @Test fun emptyAndUnreadableDirectoriesDoNotShareAResult() {
        val empty = emptyList<String>()
        assertEquals(empty, localDirectoryEntries(true, { error("No fallback") }) { empty })
        assertEquals(empty, localDirectoryEntries(false, { empty }) { error("No SAF") })
        assertThrows(IOException::class.java) {
            localDirectoryEntries<String>(true, { error("No fallback") }) { null }
        }
        assertThrows(IOException::class.java) {
            localDirectoryEntries<String>(false, { null }) { error("No SAF") }
        }
    }

    @Test fun unsupportedQueryMayFallBackButPermissionFailuresAndCancellationPropagate() {
        val rows = listOf("Book.cbz")
        assertEquals(rows, localDirectoryEntries(true, { rows }) { throw UnsupportedOperationException() })
        assertThrows(SecurityException::class.java) {
            localDirectoryEntries(true, { rows }) { throw SecurityException() }
        }
        assertThrows(CancellationException::class.java) {
            localDirectoryEntries(true, { rows }) { throw CancellationException() }
        }
    }

    @Test fun startupCombinesInitialPreferencesIntoOneLookup() = runTest {
        val roots = localRootChanges(flowOf("a", "a"), flowOf("b"), flowOf("c")).toList()
        assertEquals(listOf(Triple("a", "b", "c")), roots)
    }

    @Test fun folderBaseAndVolumeChangesAllInvalidateTheDirectory() = runTest {
        val source = MutableStateFlow("folder")
        val storage = MutableStateFlow("base")
        val volume = MutableStateFlow("internal")
        val roots = mutableListOf<Triple<String, String, String>>()
        backgroundScope.launch { localRootChanges(source, storage, volume).collect { roots.add(it) } }
        testScheduler.runCurrent()
        source.value = "new"
        testScheduler.runCurrent()
        storage.value = "minkon"
        testScheduler.runCurrent()
        volume.value = "sd"
        testScheduler.runCurrent()
        assertEquals(4, roots.size)
        assertEquals(Triple("new", "minkon", "sd"), roots.last())
    }
}
