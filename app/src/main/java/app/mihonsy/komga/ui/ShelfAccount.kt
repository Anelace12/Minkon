package app.mihonsy.komga.ui

import android.widget.Toast
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.displayName
import app.mihonsy.komga.data.readerScope
import app.mihonsy.komga.data.selectionId
import eu.kanade.tachiyomi.R
import tachiyomi.domain.storage.service.StoragePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal val KomgaConnection.shelfId: String get() = SOURCE_ID_KOMGA_PREFIX + selectionId

// Adding an account selects it even when the previous shelf was a file source.
// Editing an existing account must leave that selection alone.
internal fun KomgaPreferences.activateNewKomgaSource(connection: KomgaConnection) {
    setActiveConnection(connection.selectionId)
    Injekt.get<StoragePreferences>().browseSourceId.set(connection.shelfId)
}

internal fun restoredSourceId(saved: String, accounts: List<KomgaConnection>, activeId: String): String {
    if (saved.isNotBlank() && saved != SOURCE_ID_KOMGA_LEGACY && !saved.startsWith(SOURCE_ID_KOMGA_PREFIX)) {
        return saved
    }
    // Older builds changed only activeConnectionId after adding a second server.
    val active = activeId.takeIf { it.isNotBlank() }?.let { id ->
        accounts.singleOrNull { it.selectionId == id }
    }
    return active?.shelfId
        ?: accounts.singleOrNull { it.shelfId == saved }?.shelfId
        ?: accounts.singleOrNull()?.shelfId
        ?: SOURCE_ID_LOCAL
}

internal fun availableSource(id: String, entries: List<SourceEntry>): SourceEntry =
    entries.singleOrNull { it.id == id } ?: entries.first { it.id == SOURCE_ID_LOCAL }

internal fun editableKomgaSource(shelfId: String, accounts: List<KomgaConnection>): KomgaConnection? =
    accounts.singleOrNull { it.shelfId == shelfId }?.takeIf { entry -> accounts.count { it.id == entry.id } == 1 }

internal fun komgaShelfLabel(active: KomgaConnection?, accounts: List<KomgaConnection>): String? {
    if (active == null || accounts.size < 2) return null
    val index = accounts.indexOf(active)
    if (index < 0) return null
    val name = active.displayName()
    return if (accounts.count { it.displayName().equals(name, ignoreCase = true) } > 1) {
        "$name #${index + 1}"
    } else {
        name
    }
}

// A restored activity can outlive its original source. Never resolve an explicit scope
// through the current connection. Legacy intents are unambiguous only with one account.
internal fun shelfAccount(scope: String?, accounts: List<KomgaConnection>): KomgaConnection? =
    if (scope == null) accounts.singleOrNull() else accounts.singleOrNull { it.readerScope() == scope }

internal fun KomgaBaseActivity.shelfClient(): KomgaApiClient? {
    val prefs = KomgaPreferences(applicationContext)
    val account = shelfAccount(
        intent.getStringExtra(KomgaSeriesActivity.EXTRA_SEARCH_ACCOUNT),
        prefs.connections(),
    )
    if (account != null) {
        val client = KomgaApiClient(account)
        // A second main activity can remove this account while a detail page is stopped.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                if (!isFinishing && shelfAccount(client.readerScope, prefs.connections()) == null) {
                    Toast.makeText(applicationContext, R.string.dashboard_connection_invalid, Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        })
        return client
    }
    Toast.makeText(this, R.string.dashboard_connection_invalid, Toast.LENGTH_LONG).show()
    finish()
    return null
}

// A tag, genre or author belongs to the source from which the series was opened.
internal data class ShelfFilter(val account: String, val type: String, val value: String) : java.io.Serializable {
    fun forSource(scope: String?): ShelfFilter? = takeIf { scope == account }
}

internal fun android.content.Intent.shelfFilter(): ShelfFilter? {
    val account = getStringExtra(KomgaSeriesActivity.EXTRA_SEARCH_ACCOUNT)?.takeIf(String::isNotBlank) ?: return null
    val type = getStringExtra("filterType")?.takeIf { it == "tag" || it == "genre" || it == "author" } ?: return null
    val value = getStringExtra("filterValue")?.takeIf(String::isNotBlank) ?: return null
    return ShelfFilter(account, type, value)
}
