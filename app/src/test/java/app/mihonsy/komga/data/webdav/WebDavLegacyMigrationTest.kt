package app.mihonsy.komga.data.webdav

import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference

class WebDavLegacyMigrationTest {
    @Test
    fun aLegacyFileCanMigrateOnceEvenWithoutCredentials() {
        val connections = mockk<Preference<String>>()
        var stored: String? = null
        every { connections.isSet() } answers { stored != null }
        every { connections.get() } answers { stored ?: "[]" }
        fun legacyBase() = WebDavConnectionStore.legacyBaseUrl(connections) { "https://dav.example/books/one.cbz" }

        assertEquals("https://dav.example/books", legacyBase())
        stored = """[{"id":"current"}]"""
        assertNull(legacyBase())
        stored = "[]"
        assertNull(legacyBase())
    }

    @Test
    fun aStoredTableNeverReadsOrReimportsTheLastVisitedPath() {
        val connections = mockk<Preference<String>>()
        every { connections.isSet() } returns true
        assertNull(WebDavConnectionStore.legacyBaseUrl(connections) { error("Last visited path read") })
    }

    @Test
    fun freshInstallWithoutALegacyFileDoesNotCreateAProfile() {
        val connections = mockk<Preference<String>>()
        every { connections.isSet() } returns false
        assertNull(WebDavConnectionStore.legacyBaseUrl(connections) { "" })
    }
}
