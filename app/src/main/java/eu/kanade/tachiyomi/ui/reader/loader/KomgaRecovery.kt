package eu.kanade.tachiyomi.ui.reader.loader

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import eu.kanade.tachiyomi.source.model.Page
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

internal class KomgaTransportException(
    cause: IOException,
    val networkGeneration: Long,
) : IOException(cause.message, cause)

internal fun IOException.asKomgaTransportFailure(generation: Long): IOException =
    if (this is SSLHandshakeException || this is SSLPeerUnverifiedException) this
    else KomgaTransportException(this, generation)

/** One connection history per reader, including route changes while the screen is off. */
internal class KomgaRecovery {
    data class State(
        val network: Long? = null,
        val foreground: Boolean = false,
        val generation: Long = 0,
    ) {
        fun canRetryAfter(generation: Long) =
            foreground && network != null && this.generation > generation
    }

    val state = MutableStateFlow(State())
    val generation get() = state.value.generation

    fun updateNetwork(network: Long?) {
        state.update {
            if (it.network == network) it else it.copy(network = network, generation = it.generation + 1)
        }
    }

    fun setForeground(foreground: Boolean) {
        state.update {
            if (it.foreground == foreground) it
            else it.copy(foreground = foreground, generation = it.generation + if (foreground) 1 else 0)
        }
    }

    suspend fun recoverPage(
        statuses: StateFlow<Page.State>,
        retry: () -> Boolean,
    ) {
        var lastEpisode = -1L
        while (true) {
            val firstError = statuses.first { (it as? Page.State.Error)?.error is KomgaTransportException } as Page.State.Error
            val failure = firstError.error as KomgaTransportException
            val (episode, current) = combine(state, statuses, ::Pair).first { (connection, status) ->
                status !== firstError || connection.canRetryAfter(maxOf(lastEpisode, failure.networkGeneration))
            }
            if (current !== firstError) continue

            lastEpisode = episode.generation
            var expected = firstError
            for (attempt in 0..1) {
                if (attempt == 1) delay(RETRY_DELAY_MILLIS)
                val connection = state.value
                if (connection != episode || statuses.value !== expected || !retry()) break
                val (latest, result) = combine(state, statuses, ::Pair).first { (network, status) ->
                    network != episode || (status !== expected && (status is Page.State.Ready || status is Page.State.Error))
                }
                if (latest != episode) break
                if (result !is Page.State.Error || result.error !is KomgaTransportException) break
                expected = result
            }
        }
    }

    companion object {
        const val RETRY_DELAY_MILLIS = 1_000L
    }
}

internal fun Context.komgaReaderRoute(): Long? =
    getSystemService(ConnectivityManager::class.java)?.activeNetwork?.networkHandle

internal fun Context.komgaReaderRoutes() = callbackFlow<Long?> {
    val connectivity = getSystemService(ConnectivityManager::class.java)
    if (connectivity == null) {
        channel.close()
        return@callbackFlow
    }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            trySend(network.networkHandle)
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            // A local Komga host can be reachable without internet validation.
            trySend(connectivity.activeNetwork?.networkHandle)
        }

        override fun onLost(network: Network) {
            trySend(connectivity.activeNetwork?.takeUnless { it == network }?.networkHandle)
        }
    }
    val registered = runCatching {
        connectivity.registerDefaultNetworkCallback(callback)
    }.onFailure {
        channel.close()
    }.isSuccess
    if (!registered) return@callbackFlow
    trySend(connectivity.activeNetwork?.networkHandle)
    awaitClose { runCatching { connectivity.unregisterNetworkCallback(callback) } }
}.distinctUntilChanged()
