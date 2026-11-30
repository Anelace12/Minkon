package eu.kanade.tachiyomi.ui.reader.viewer

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import com.google.android.material.color.MaterialColors
import eu.kanade.tachiyomi.R
import kotlin.math.roundToInt

/** Static feedback for E Ink. Only the retry button consumes reader gestures. */
internal class ReaderNetworkPanel(context: Context) : LinearLayout(context) {
    private val message = TextView(context)
    private val retry = Button(context)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        val density = resources.displayMetrics.density
        val padding = (12 * density).roundToInt()
        setPadding(padding, padding / 2, padding, padding / 2)
        setBackgroundColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, Color.WHITE))
        message.setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK))
        message.gravity = Gravity.CENTER
        message.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        retry.setText(R.string.retry)
        addView(message)
        addView(retry)
    }

    fun show(text: CharSequence, onRetry: (() -> Unit)? = null) {
        message.text = text
        retry.isVisible = onRetry != null
        retry.setOnClickListener(if (onRetry == null) null else OnClickListener { onRetry() })
    }
}
