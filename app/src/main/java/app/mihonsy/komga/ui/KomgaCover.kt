package app.mihonsy.komga.ui

import android.content.Context
import eu.kanade.presentation.theme.einkArtworkFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.ColorPainter
import eu.kanade.tachiyomi.data.coil.thumbnailImageRequest
import eu.kanade.domain.ui.UiPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.source.KomgaSource
import coil3.compose.AsyncImage
import coil3.request.ImageRequest

/** DashboardHistorySources assigns an unscoped legacy chapter only to a sole account. */
internal fun KomgaApiClient.recentCoverRequest(context: Context, chapterUrl: String): ImageRequest? {
    val id = chapterUrl.substringAfterLast('/')
    if (id.isBlank() || (chapterUrl != bookUrl(id) && chapterUrl != KomgaSource.BOOK_URL_PREFIX + id)) return null
    return thumbnailImageRequest(context, bookThumbnailUrl(id))
}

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
    val card = rememberShelfDraw(url)
    Box(
        modifier = modifier.traceShelfDraw(card, "catalogue")
            .aspectRatio(3f / 4f)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNullOrBlank()) {
            // No cover available — leave the placeholder surface as-is.
            return@Box
        }

        val scopeUrl = client.seriesUrl("")
        val model = remember(context, url, scopeUrl) { client.thumbnailImageRequest(context, url) }
        val errorColor = MaterialTheme.colorScheme.errorContainer
        val errorPainter = remember(errorColor) { ColorPainter(errorColor) }

        // Same-server accounts can share the URL. The owner lives in request extras.
        androidx.compose.runtime.key(scopeUrl) {
            val draw = rememberShelfDraw(model)
            val image = Modifier.fillMaxSize()
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = einkArtworkFilter(),
                error = errorPainter,
                modifier = image.traceShelfDraw(draw, "cover"),
                onSuccess = if (draw == null) null else ({ draw.imageReady = true }),
            )
        }
    }
}

/** A solid label background remains legible on compact e-ink shelves. */
internal fun coverCaptionBrush(alpha: Float, endY: Float = Float.POSITIVE_INFINITY): Brush {
    return if (Injekt.get<UiPreferences>().isEinkModeActive) SolidColor(Color.Black)
    else Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = alpha)), endY = endY)
}
