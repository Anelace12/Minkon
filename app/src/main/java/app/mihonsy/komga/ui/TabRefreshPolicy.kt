package app.mihonsy.komga.ui

/** All times use SystemClock.elapsedRealtime so changes to the wall clock do not force refreshes. */
internal class TabRefreshPolicy<K>(private val createdAt: Long, private val interval: Long = 10 * 60_000L) {
    private val attempts = mutableMapOf<K, Long>()

    fun remaining(key: K, now: Long) = (interval - (now - (attempts[key] ?: createdAt))).coerceAtLeast(0L)

    fun attempted(key: K, now: Long) {
        attempts[key] = now
    }
}

/** A reader/detail visit can change displayed local or remote data while the main activity is paused. */
internal object CatalogueVisits {
    var generation = 0
        private set
    fun note() { generation++ }
}
