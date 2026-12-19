package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.readerScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ShelfAccountTest {
    private val east = KomgaConnection(id = "e", name = "East", baseUrl = "https://east.example")
    private val west = KomgaConnection(id = "w", name = "West", baseUrl = "https://west.example")
    private val accounts = listOf(east, west)

    @Test
    fun restoreNewServerWhenAnOlderBuildLeftThePreviousShelfSelected() {
        for (saved in listOf(east.shelfId, "komga", "", "komga:removed")) {
            assertEquals("komga:w", restoredSourceId(saved, accounts, "w"))
        }
        assertEquals("komga:e", restoredSourceId(east.shelfId, accounts, "removed"))
    }

    @Test
    fun keepExplicitFileSourceEvenWithAnActiveKomgaAccount() {
        for (saved in listOf("local", "webdav:home", "smb:desk", "115:old")) {
            assertEquals(saved, restoredSourceId(saved, accounts, "w"))
        }
    }

    @Test
    fun restoredAccountWithTheSameIdCannotUseThePreviousAddressOrFilter() {
        val restored = east.copy(baseUrl = "https://restored.example", apiKey = "other-user")
        val after = listOf(west, restored)
        val previousScope = east.readerScope()
        val selection = restoredSourceId(east.shelfId, after, restored.id)
        val owner = after.single { it.shelfId == selection }
        assertEquals(restored, owner)
        assertNull(shelfAccount(previousScope, after))
        assertNull(ShelfFilter(previousScope, "tag", "old").forSource(owner.readerScope()))
        assertEquals(west.shelfId, restoredSourceId(selection, after, west.id))
    }

    @Test
    fun missingIdsMustNotChooseBetweenDifferentAccounts() {
        assertEquals("local", restoredSourceId("komga:gone", accounts, "gone"))
        assertEquals("local", restoredSourceId("komga:e", emptyList(), "e"))
        val legacy = east.copy(id = "")
        assertEquals("komga:https://east.example", restoredSourceId("komga", listOf(legacy), ""))
        assertEquals(legacy.shelfId, restoredSourceId(legacy.shelfId, listOf(legacy, west), ""))
    }

    @Test
    fun deletedFileSourceFallsBackToLocalEvenWithReorderedServers() {
        val server = SourceEntry(east.shelfId, SourceKind.Komga, "East")
        val local = SourceEntry("local", SourceKind.Local, "Local")
        val file = SourceEntry("webdav:desk", SourceKind.WebDav, "Desk")
        assertEquals(local, availableSource(file.id, listOf(server, local)))
        assertEquals(file, availableSource(file.id, listOf(server, local, file)))
        assertEquals(local, availableSource(server.id, listOf(server, server, local)))
    }

    @Test
    fun editingAConnectionRequiresUniqueStoredIdAndUniqueShelfKey() {
        val legacy = east.copy(id = "")
        assertEquals(legacy, editableKomgaSource(legacy.shelfId, listOf(legacy, west)))
        assertNull(editableKomgaSource(legacy.shelfId, listOf(legacy, west.copy(id = ""))))
        assertNull(editableKomgaSource(east.shelfId, listOf(east, east.copy(apiKey = "new"))))
        assertNull(editableKomgaSource(west.shelfId, listOf(east)))
    }

    @Test
    fun oldFormDefaultsDoNotLeakPrivateUrlParts() {
        for (name in listOf("user:pass@host.example", "host.example/private?key=token", "https://host.example/private")) {
            val saved = east.copy(name = name, baseUrl = if (name.startsWith("https")) name else "https://$name")
            assertEquals("host.example", komgaShelfLabel(saved, listOf(west, saved)))
        }
    }

    @Test
    fun confirmationNamesTheOriginalClientAndSingleServerNeedsNoExtraLabel() {
        val owner = shelfAccount(west.readerScope(), accounts)
        assertEquals("West", komgaShelfLabel(owner, accounts))
        assertNull(komgaShelfLabel(west, listOf(west)))
        assertNull(komgaShelfLabel(east.copy(apiKey = "changed"), accounts))
        assertNull(komgaShelfLabel(null, accounts))
    }

    @Test
    fun duplicateNamesKeepTheirOrdinalAndNeverUsePrivateUrlComponents() {
        val duplicate = west.copy(name = " East ")
        assertEquals("East #1", komgaShelfLabel(east, listOf(east, duplicate)))
        assertEquals("East #2", komgaShelfLabel(duplicate, listOf(east, duplicate)))
        val anonymous = east.copy(name = "", baseUrl = "https://user:pw@host.example:8443/root?key=token")
        assertEquals("host.example:8443", komgaShelfLabel(anonymous, listOf(anonymous, west)))
        val invalid = anonymous.copy(baseUrl = "private input")
        assertEquals("Komga", komgaShelfLabel(invalid, listOf(invalid, west)))
    }
}
