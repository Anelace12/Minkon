package app.mihonsy.komga.ui

import eu.kanade.presentation.theme.einkArtworkFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import eu.kanade.tachiyomi.util.system.EinkMotion
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import eu.kanade.tachiyomi.data.coil.thumbnailImageRequest
import eu.kanade.domain.ui.UiPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import app.mihonsy.komga.data.KomgaApiClient
import coil3.compose.SubcomposeAsyncImage

/**
 * Komiho cover: loads the Komga thumbnail through Coil's global
 * [coil3.ImageLoader] (auth carried by [KomgaApiClient]'s OkHttp client).
 *
 * Two layers of caching apply:
 *  - Coil's disk cache (`komga_covers`, Coil 默认 LRU 淘汰，上限已取消) holds
 *    the decoded bitmap, so covers survive screen changes and app restarts
 *    without re-download. 设置项「清除预览图」整行点击即清此池。
 *  - The OkHttp network cache revalidates via etag/304, so a cover changed
 *    on the server is automatically refreshed.
 */
@Composable
fun KomgaCover(
    client: KomgaApiClient,
    url: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .aspectRatio(3f / 4f)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNullOrBlank()) {
            // No cover available — leave the placeholder surface as-is.
            return@Box
        }

        SubcomposeAsyncImage(
            colorFilter = einkArtworkFilter(),
            model = client.thumbnailImageRequest(context, url),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            loading = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (EinkMotion.isAnimationOff) {
                        CircularProgressIndicator(progress = { 0.25f }, strokeWidth = 2.dp)
                    } else {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                }
            },
            error = {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.errorContainer),
                )
            },
        )
    }
}

/** A solid label background remains legible on compact e-ink shelves. */
internal fun coverCaptionBrush(alpha: Float, endY: Float = Float.POSITIVE_INFINITY): Brush {
    return if (Injekt.get<UiPreferences>().isEinkModeActive) SolidColor(Color.Black)
    else Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = alpha)), endY = endY)
}
