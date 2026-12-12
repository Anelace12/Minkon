package eu.kanade.tachiyomi.ui.reader.loader

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.mihonsy.komga.data.KomgaException
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.model.Page
import java.io.IOException
import java.net.ProtocolException
import javax.net.ssl.SSLException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

internal class KomgaTransportException(
    cause: Exception,
    val networkGeneration: Long,
) : IOException(cause.message, cause)

internal val komgaForegroundAttempts = listOf(0L, 1_000L, 3_000L, 6_000L)

internal fun Exception.canRetryKomgaRead(): Boolean {
    if (this is SSLException || cause is SSLException || this is ProtocolException) return false
    val status = when (this) {
        is HttpException -> code
        is KomgaException -> statusCode
        else -> return this is IOException
    }
    return status == 408 || status == 429 || status == 502 || status == 503 || status == 504
}

internal fun Exception.asKomgaReadFailure(generation: Long): Exception =
    if (this !is KomgaTransportException && canRetryKomgaRead()) KomgaTransportException(this, generation) else this

/** One connection history per reader, including route changes while the screen is off. */
internal class KomgaRecovery {
    data class State(
        val network: Long? = null,
        val foreground: Boolean = false,
        val generation: Long = 0,
    ) {
        // Wi-Fi can return before a local server wakes, without a new network handle.
        // Spend one bounded retry budget per visible failure and connectivity episode.
        fun canRetry(failureGeneration: Long, lastEpisode: Long) =
            foreground && network != null && generation >= failureGeneration && generation > lastEpisode

        fun retryDelays(failureGeneration: Long): List<Long> =
            if (generation == failureGeneration) komgaForegroundAttempts.drop(1) else komgaForegroundAttempts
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
                status !== firstError || connection.canRetry(failure.networkGeneration, lastEpisode)
            }
            if (current !== firstError) continue

            lastEpisode = episode.generation
            var expected = firstError
            for (wait in episode.retryDelays(failure.networkGeneration)) {
                if (wait > 0 && kotlinx.coroutines.withTimeoutOrNull(wait) {
                        combine(state, statuses, ::Pair).first { (network, status) ->
                            network != episode || status !== expected
                        }
                    } != null
                ) break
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
