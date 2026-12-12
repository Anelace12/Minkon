package eu.kanade.tachiyomi.ui.reader.viewer

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import com.google.android.material.color.MaterialColors
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.R
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.roundToInt

/** A failed opening has no reader toolbar. A held page keeps the normal navigation. */
internal class ReaderNetworkPanel @JvmOverloads constructor(
    context: Context,
    onBack: (() -> Unit)? = null,
) : LinearLayout(context) {
    private val message = TextView(context)
    private val retry = Button(context)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).roundToInt()
        val padding = dp(if (onBack == null) 12 else 16)
        val vertical = if (onBack == null) padding / 2 else padding
        setPadding(padding, vertical, padding, vertical)
        setBackgroundColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, Color.WHITE))
        message.setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK))
        message.gravity = Gravity.CENTER
        message.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        retry.setText(R.string.retry)
        retry.minHeight = dp(48)
        val monochrome = Injekt.get<UiPreferences>().isMonochromeEink
        fun outlined() = GradientDrawable().apply {
            setColor(Color.WHITE)
            setStroke(dp(1).coerceAtLeast(1), Color.BLACK)
        }
        if (monochrome) {
            background = outlined()
            message.setTextColor(Color.BLACK)
            retry.setTextColor(Color.WHITE)
            retry.backgroundTintList = null
            retry.setBackgroundColor(Color.BLACK)
        }
        if (onBack == null) {
            addView(message)
            addView(retry)
        } else {
            minimumWidth = dp(248)
            message.maxWidth = dp(360)
            message.textSize = 16f
            addView(message, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            val buttons = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val back = Button(context).apply {
                text = context.stringResource(MR.strings.action_back)
                minHeight = dp(48)
                setOnClickListener { onBack() }
                if (monochrome) {
                    backgroundTintList = null
                    background = outlined()
                    setTextColor(Color.BLACK)
                }
            }
            buttons.addView(back, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            buttons.addView(retry, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        }
    }

    fun show(text: CharSequence, onRetry: (() -> Unit)? = null) {
        message.text = text
        retry.isVisible = onRetry != null
        retry.setOnClickListener(if (onRetry == null) null else OnClickListener { onRetry() })
    }
}
