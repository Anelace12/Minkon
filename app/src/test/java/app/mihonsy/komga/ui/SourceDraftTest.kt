package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaAuthType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertThrows

class SourceDraftTest {
    @Test
    fun restoredFormReusesItsDraftButNewConnectionsStartEmpty() {
        val draft = SourceDraft()
        val page = AddSourceScreen.Komga("a")
        draft.open(page)
        draft.field("host", "").value = "example.test"
        draft.field("apiKey", "").value = "test-value"
        draft.flag("https", false).value = true
        draft.authType(KomgaAuthType.BASIC).value = KomgaAuthType.API_KEY
        draft.open(page)
        assertEquals(page, draft.screen)
        assertEquals("example.test", draft.field("host", "").value)
        assertEquals("test-value", draft.field("apiKey", "").value)
        assertEquals(true, draft.flag("https", false).value)
        assertEquals(KomgaAuthType.API_KEY, draft.authType(KomgaAuthType.BASIC).value)

        draft.open(AddSourceScreen.Komga("b"))
        assertEquals("", draft.field("apiKey", "").value)
        assertEquals(false, draft.flag("https", false).value)
        assertEquals(KomgaAuthType.BASIC, draft.authType(KomgaAuthType.BASIC).value)
    }

    @Test
    fun cancelAndFreshActivityNeverReuseEditedPasswords() {
        val draft = SourceDraft()
        draft.open(AddSourceScreen.Smb(null))
        draft.field("pass", "").value = "temporary"
        assertEquals("", SourceDraft().field("pass", "").value)
        draft.open(AddSourceScreen.TypeSelect)
        draft.open(AddSourceScreen.Smb(null))
        assertEquals("", draft.field("pass", "").value)
    }

    @Test
    fun portsAllowDefaultsAndRejectInvalidPastesAndOverflow() {
        for (port in listOf("", " ", "1", "80", "443", "445", "25600", "65535")) {
            assertEquals(true, validSourcePort(port), port)
        }
        for (port in listOf("0", "-1", "65536", "8025600", "99999999999", "8O", "123:456")) {
            assertEquals(false, validSourcePort(port), port)
            assertThrows(IllegalArgumentException::class.java) { komgaBaseUrl("https", "example.test", port, "") }
        }
        assertEquals("http://example.test", komgaBaseUrl("http", "example.test", "", ""))
        assertEquals("http://example.test:25600", komgaBaseUrl("http", "example.test", "25600", ""))
    }
}
