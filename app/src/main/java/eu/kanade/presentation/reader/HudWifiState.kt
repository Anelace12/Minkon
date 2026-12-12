package eu.kanade.presentation.reader

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

internal enum class HudWifiState { CONNECTED, DISCONNECTED, UNKNOWN }

internal fun hudWifiState(hasWifiTransport: Boolean?) = when (hasWifiTransport) {
    true -> HudWifiState.CONNECTED
    false -> HudWifiState.DISCONNECTED
    null -> HudWifiState.UNKNOWN
}

// Only inspect the default transport. A local Komga server does not require Internet validation.
private suspend fun ConnectivityManager.readWifi() = withContext(Dispatchers.IO) {
    try {
        val network = activeNetwork ?: return@withContext HudWifiState.DISCONNECTED
        hudWifiState(getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    } catch (_: RuntimeException) {
        HudWifiState.UNKNOWN
    }
}

private fun ConnectivityManager.routeChanges() = callbackFlow<Unit> {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            trySend(Unit)
        }

        override fun onLost(network: Network) {
            trySend(Unit)
        }
    }
    try {
        registerDefaultNetworkCallback(callback)
    } catch (_: RuntimeException) {
        // Some devices limit registrations. Keep the initial snapshot in that case.
        trySend(Unit)
        close()
        return@callbackFlow
    }
    trySend(Unit)
    awaitClose { runCatching { unregisterNetworkCallback(callback) } }
}.conflate()

@Composable
internal fun rememberHudWifi(liveUpdates: Boolean, page: Int, refreshTrigger: Int): HudWifiState {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
        ?: return HudWifiState.UNKNOWN
    var wifi by remember(manager) { mutableStateOf(HudWifiState.UNKNOWN) }
    if (liveUpdates) {
        LaunchedEffect(manager, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                manager.routeChanges().collect { wifi = manager.readWifi() }
            }
        }
    } else {
        // In e-ink mode the HUD is composed again on menu dismissal. Never subscribe while idle.
        LaunchedEffect(manager, page, refreshTrigger) { wifi = manager.readWifi() }
    }
    return wifi
}
