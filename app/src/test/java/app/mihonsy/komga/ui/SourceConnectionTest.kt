package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaAuthType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SourceConnectionTest {
    @Test
    fun connectionEditsInvalidateSuccessButPreserveEveryOtherField() {
        val draft = SourceDraft()
        draft.open(AddSourceScreen.Komga(null))
        draft.field("name", "").value = "Home"
        fun edit(change: () -> Unit) {
            draft.finishTest(draft.beginTest(), "Connected")
            assertEquals("Connected", draft.testMessage)
            change()
            assertNull(draft.testMessage)
            assertFalse(draft.testing)
            assertEquals("Home", draft.field("name", "").value)
        }
        for (key in listOf("host", "port", "path", "username", "password", "apiKey", "user", "pass", "domain", "fullPath")) {
            edit { draft.field(key, "").value = "changed" }
        }
        edit { draft.flag("useHttps", false).value = true }
        edit { draft.flag("insecureTls", false).value = true }
        edit { draft.authType(KomgaAuthType.API_KEY).value = KomgaAuthType.BASIC }
        assertEquals("changed", draft.field("apiKey", "").value)
    }

    @Test
    fun aLateResponseCannotOverwriteANewerTestEvenAfterRevertingAnEdit() {
        val draft = SourceDraft()
        draft.open(AddSourceScreen.WebDav(null))
        val host = draft.field("host", "first.invalid")
        val old = draft.beginTest()
        host.value = "second.invalid"
        assertFalse(draft.testing)
        host.value = "first.invalid"
        val current = draft.beginTest()
        draft.finishTest(old, "Connected")
        assertTrue(draft.testing)
        assertNull(draft.testMessage)
        draft.finishTest(current, "Failed")
        draft.finishTest(old, "Connected")
        assertEquals("Failed", draft.testMessage)
        draft.open(AddSourceScreen.Smb(null))
        draft.finishTest(current, "Connected")
        assertNull(draft.testMessage)
    }
}
