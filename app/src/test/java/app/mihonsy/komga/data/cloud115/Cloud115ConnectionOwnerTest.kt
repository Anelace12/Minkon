package app.mihonsy.komga.data.cloud115

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class Cloud115ConnectionOwnerTest {
    private val a = Cloud115Connection("local-a", "A", userId = "101", refreshTokenEnc = "")
    private val b = Cloud115Connection("local-b", "B", userId = "202", refreshTokenEnc = "")

    private fun chapter(owner: String) = Cloud115ConnectionStore.toChapterUrl(owner, "0", "code", "Book 1.cbz")

    @Test
    fun removingAnAccountLeavesBothFormsOfItsHistoryUnassigned() {
        for (owner in listOf(a.userId, a.id)) {
            val url = chapter(owner)
            assertEquals(a, Cloud115ConnectionStore.matchIn(listOf(b, a), url))
            assertNull(Cloud115ConnectionStore.matchIn(listOf(b), url))
            assertNull(Cloud115ConnectionStore.matchIn(emptyList(), url))
        }
    }

    @Test
    fun accountIdentitySurvivesANewDeviceAndTakesPriorityOverALocalId() {
        val restored = a.copy(id = "other-device")
        val accounts = listOf(b.copy(id = a.userId), restored)
        assertEquals(restored, Cloud115ConnectionStore.matchIn(accounts, chapter(a.userId)))
        assertNull(Cloud115ConnectionStore.matchIn(accounts, chapter(a.id)))
    }

    @Test
    fun unknownOrBlankOwnersCannotMatchAnUnidentifiedLegacyProfile() {
        val legacy = a.copy(userId = "")
        val accounts = listOf(legacy, b)
        assertEquals(legacy, Cloud115ConnectionStore.matchIn(accounts, chapter(legacy.id)))
        assertNull(Cloud115ConnectionStore.matchIn(accounts, chapter("")))
        assertNull(Cloud115ConnectionStore.matchIn(accounts, chapter("unknown")))
        assertNull(Cloud115ConnectionStore.matchIn(accounts, "smb://local-a/Book.cbz"))
    }
}
