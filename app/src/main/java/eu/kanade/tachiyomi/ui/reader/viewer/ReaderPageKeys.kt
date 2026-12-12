package eu.kanade.tachiyomi.ui.reader.viewer

import android.os.SystemClock
import android.view.KeyEvent

/** Page turns remain available while the reader toolbar is visible. */
internal class ReaderPageKeys(
    private val up: () -> Unit,
    private val down: () -> Unit,
) {
    private var lastTurnAt = 0L

    fun handle(event: KeyEvent, config: ViewerConfig): Boolean = handle(
        event.keyCode, event.action, event.repeatCount, SystemClock.uptimeMillis(),
        config.volumeKeysEnabled, config.volumeKeysInverted,
    )

    fun handle(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        now: Long,
        volumeKeysEnabled: Boolean,
        inverted: Boolean,
    ): Boolean {
        val downKey = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeysEnabled) true else return false
            KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeysEnabled) false else return false
            KeyEvent.KEYCODE_PAGE_DOWN -> true
            KeyEvent.KEYCODE_PAGE_UP -> false
            else -> return false
        }
        // Consume releases and throttled repeats too, or Android may show the volume panel.
        if (action != KeyEvent.ACTION_DOWN) return true
        if (repeatCount > 0 && now - lastTurnAt < REPEAT_INTERVAL_MS) return true
        lastTurnAt = now
        if (downKey != inverted) down() else up()
        return true
    }

    private companion object {
        const val REPEAT_INTERVAL_MS = 200L
    }
}
