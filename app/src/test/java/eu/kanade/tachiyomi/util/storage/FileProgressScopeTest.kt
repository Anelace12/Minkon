package eu.kanade.tachiyomi.util.storage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class FileProgressScopeTest {
    @Test
    fun identicalFileMetadataKeepsRenameWithinItsOwnShareAndAccount() {
        val key = FileIdentity.of(4096L, 1_700_000_000_000L)
        fun identity(url: String) = FileIdentity.remotePrefix(url, includeShare = true) to key
        val original = identity("smb://first/Comics/A.cbz")
        assertEquals(original, identity("smb://first/Comics/subfolder/Renamed.cbz"))
        assertNotEquals(original, identity("smb://second/Comics/A.cbz"))
        assertNotEquals(original, identity("smb://first/Other/A.cbz"))
        assertNotEquals(original, FileIdentity.LOCAL to key)
    }
}
