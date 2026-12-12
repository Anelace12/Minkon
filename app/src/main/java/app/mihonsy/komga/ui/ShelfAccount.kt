package app.mihonsy.komga.ui

import android.widget.Toast
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.readerScope
import eu.kanade.tachiyomi.R

// A restored activity can outlive its original source. Never resolve an explicit scope
// through the current connection. Legacy intents are unambiguous only with one account.
internal fun shelfAccount(scope: String?, accounts: List<KomgaConnection>): KomgaConnection? =
    if (scope == null) accounts.singleOrNull() else accounts.singleOrNull { it.readerScope() == scope }

internal fun KomgaBaseActivity.shelfClient(): KomgaApiClient? {
    val account = shelfAccount(
        intent.getStringExtra(KomgaSeriesActivity.EXTRA_SEARCH_ACCOUNT),
        KomgaPreferences(applicationContext).connections(),
    )
    if (account != null) return KomgaApiClient(account)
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
