package eu.kanade.presentation.reader

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.system.IReaderPageRipple
import kotlinx.coroutines.delay
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.milliseconds

@Stable
class DisplayRefreshHost {

    internal var currentDisplayRefresh by mutableStateOf(false)
    private val readerPreferences = Injekt.get<ReaderPreferences>()

    internal val flashMillis = readerPreferences.flashDurationMillis
    internal val flashMode = readerPreferences.flashColor

    internal val flashIntervalPref = readerPreferences.flashPageInterval

    private val automaticRefresh = AutomaticDisplayRefresh(flashIntervalPref.get())

    fun flash(context: Context) {
        if (automaticRefresh.onPageChanged(readerPreferences.flashOnPageChange.get())) {
            flashNow(context)
        }
    }

    fun flashNow(context: Context) {
        if (!IReaderPageRipple.triggerFullRefresh(context)) {
            android.util.Log.d("Minkon", "Software screen flash")
            currentDisplayRefresh = true
        }
    }

    fun setInterval(interval: Int) {
        automaticRefresh.setInterval(interval)
    }
}

internal class AutomaticDisplayRefresh(interval: Int) {
    private var interval = interval.coerceAtLeast(1)
    private var pageCount = 0

    fun onPageChanged(enabled: Boolean): Boolean {
        if (!enabled) return false
        val shouldRefresh = pageCount == 0
        pageCount = (pageCount + 1) % interval
        return shouldRefresh
    }

    fun setInterval(interval: Int) {
        this.interval = interval.coerceAtLeast(1)
        pageCount = 0
    }
}

@Composable
fun DisplayRefreshHost(
    hostState: DisplayRefreshHost,
    modifier: Modifier = Modifier,
) {
    val currentDisplayRefresh = hostState.currentDisplayRefresh
    val refreshDuration by hostState.flashMillis.collectAsState()
    val flashMode by hostState.flashMode.collectAsState()
    val flashInterval by hostState.flashIntervalPref.collectAsState()

    var currentColor by remember { mutableStateOf<Color?>(null) }

    LaunchedEffect(currentDisplayRefresh) {
        if (!currentDisplayRefresh) {
            currentColor = null
            return@LaunchedEffect
        }

        val refreshDurationHalf = refreshDuration.milliseconds / 2
        currentColor = if (flashMode == ReaderPreferences.FlashColor.BLACK) {
            Color.Black
        } else {
            Color.White
        }
        delay(refreshDurationHalf)
        if (flashMode == ReaderPreferences.FlashColor.WHITE_BLACK) {
            currentColor = Color.Black
        }
        delay(refreshDurationHalf)
        hostState.currentDisplayRefresh = false
    }

    LaunchedEffect(flashInterval) {
        hostState.setInterval(flashInterval)
    }

    Canvas(
        modifier = modifier.fillMaxSize(),
    ) {
        currentColor?.let { drawRect(it) }
    }
}
