package eu.kanade.tachiyomi.ui.reader.viewer

import android.os.SystemClock
import android.view.KeyEvent

/** Page turns remain available while the reader toolbar is visible. */
internal class ReaderPageKeys(
    private val up: () -> Unit,
    private val down: () -> Unit,
) {
    private var lastTurnAt = 0L

    private var pageUpPressedAt = -1L
    private var pageDownPressedAt = -1L

    fun handle(event: KeyEvent, config: ViewerConfig, toolbarVisible: Boolean): Boolean = handle(
        event.keyCode, event.action, event.repeatCount, SystemClock.uptimeMillis(),
        config.volumeKeysEnabled, config.volumeKeysInverted,
        toolbarVisible, event.downTime, event.isCanceled,
    )

    fun handle(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        now: Long,
        volumeKeysEnabled: Boolean,
        inverted: Boolean,
        toolbarVisible: Boolean,
        downTime: Long,
        canceled: Boolean,
    ): Boolean {
        val downKey = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeysEnabled) true else return false
            KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeysEnabled) false else return false
            KeyEvent.KEYCODE_PAGE_DOWN -> true
            KeyEvent.KEYCODE_PAGE_UP -> false
            else -> return false
        }
        val dedicated = keyCode == KeyEvent.KEYCODE_PAGE_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_UP
        when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (dedicated) {
                    if (downKey) pageDownPressedAt = downTime else pageUpPressedAt = downTime
                }
                if (repeatCount > 0 && now - lastTurnAt < REPEAT_INTERVAL_MS) return true
            }
            KeyEvent.ACTION_UP -> {
                // After a tap Android may consume the first Page Up/Down press to focus the
                // toolbar. Only recover that missing press, never a volume release or repeat.
                if (!dedicated || !toolbarVisible || canceled) return true
                val pressedAt = if (downKey) pageDownPressedAt else pageUpPressedAt
                if (pressedAt == downTime) return true
            }
            else -> return true
        }
        lastTurnAt = now
        if (downKey != inverted) down() else up()
        return true
    }

    private companion object {
        const val REPEAT_INTERVAL_MS = 200L
    }
}
