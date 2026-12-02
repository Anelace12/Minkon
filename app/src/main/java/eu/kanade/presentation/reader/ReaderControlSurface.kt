package eu.kanade.presentation.reader

import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.theme.LocalMonochromeEink

@Composable
internal fun readerControlContainerColor(): Color {
    val colorScheme = MaterialTheme.colorScheme
    return if (LocalMonochromeEink.current) {
        colorScheme.surface
    } else {
        colorScheme.surfaceColorAtElevation(3.dp)
            .copy(alpha = if (isSystemInDarkTheme()) 0.9f else 0.95f)
    }
}

@Composable
internal fun Modifier.readerControlOutline(shape: Shape = RectangleShape): Modifier =
    if (LocalMonochromeEink.current) border(1.dp, MaterialTheme.colorScheme.outline, shape) else this
