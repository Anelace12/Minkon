package eu.kanade.tachiyomi.data.coil

import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimationDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap
import coil3.Extras
import coil3.ImageLoader
import coil3.decode.BitmapFactoryDecoder
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.getExtra
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.Options
import eu.kanade.domain.ui.UiPreferences
import tachiyomi.core.common.util.system.ImageUtil
import kotlin.math.min
import kotlin.math.roundToInt

/** Capture the mode before fetching so decoder selection and the memory cache use the same policy. */
internal class StillImageInterceptor(private val preferences: UiPreferences) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        if (!preferences.freezeAnimatedPages) return chain.proceed()
        val builder = request.newBuilder().memoryCacheKeyExtra("minkon.still-frame", "1")
        builder.extras[stillFrame] = true
        // Drawable inputs bypass Coil's decoders. Give the target a static bitmap here as well.
        val drawable = request.data as? Drawable
        if (drawable is Animatable) {
            val first = when (drawable) {
                is AnimationDrawable -> if (drawable.numberOfFrames > 0) drawable.getFrame(0) else drawable
                else -> drawable.constantState?.newDrawable(request.context.resources) ?: drawable
            }
            val metrics = request.context.resources.displayMetrics
            val width = first.intrinsicWidth.coerceAtLeast(1)
            val height = first.intrinsicHeight.coerceAtLeast(1)
            val ratio = min(1f, min(metrics.widthPixels.toFloat() / width, metrics.heightPixels.toFloat() / height))
            val bitmap = first.toBitmap(
                (width * ratio).roundToInt().coerceAtLeast(1),
                (height * ratio).roundToInt().coerceAtLeast(1),
            )
            builder.data(bitmap)
        }
        return chain.withRequest(builder.build()).proceed()
    }
}

internal class StillImageDecoderFactory : Decoder.Factory {
    private val bitmapDecoder = BitmapFactoryDecoder.Factory()

    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        if (!options.getExtra(stillFrame)) return null
        if (!ImageUtil.isAnimatedAndSupported(result.source.source())) return null
        return bitmapDecoder.create(result, options, imageLoader)
    }
}

private val stillFrame = Extras.Key(default = false)
