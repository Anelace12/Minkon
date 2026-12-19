package eu.kanade.presentation.reader.appbars

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource as androidStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarTitle
import eu.kanade.tachiyomi.R

@Composable
fun ReaderTopBar(
    mangaTitle: String?,
    chapterTitle: String?,
    navigateUp: () -> Unit,
    onEditHud: (() -> Unit)?,
    pageCounter: String,
    bookmarked: Boolean,
    onToggleBookmarked: (() -> Unit)?,
    // SY --> Komiho: 长按书签按钮弹出本书签列表（跳转 / 删除）。
    onOpenBookmarks: () -> Unit,
    // SY <--
    modifier: Modifier = Modifier,
    onFullRefresh: (() -> Unit)? = null,
) {
    AppBar(
        modifier = modifier,
        backgroundColor = Color.Transparent,
        titleContent = {
            if (onEditHud != null) {
                AppBarTitle(mangaTitle, subtitle = chapterTitle)
            } else {
                Column {
                    Text(
                        chapterTitle?.takeIf { it.isNotBlank() } ?: mangaTitle.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(pageCounter, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        if (!chapterTitle.isNullOrBlank() && !mangaTitle.isNullOrBlank()) {
                            Text(
                                "  ·  $mangaTitle",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        navigateUp = navigateUp,
        actions = {
            if (onFullRefresh != null) {
                IconButton(onClick = onFullRefresh) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = androidStringResource(R.string.reader_full_refresh),
                    )
                }
            }
            if (onEditHud != null) {
                ReaderHudButton(onEditHud, showLabel = LocalDensity.current.fontScale <= 1.3f)
            }
            // SY --> Komiho: 单击=当前页加/取消书签；长按=打开书签列表。
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .combinedClickable(
                        enabled = onToggleBookmarked != null,
                        onClick = { onToggleBookmarked?.invoke() },
                        onLongClick = onOpenBookmarks,
                        onLongClickLabel = androidStringResource(R.string.reader_bookmarks_title),
                        role = Role.Button,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkAdd,
                    contentDescription = androidStringResource(
                        when {
                            onToggleBookmarked == null -> R.string.reader_bookmarks_wait
                            bookmarked -> R.string.reader_unbookmark_this_page
                            else -> R.string.reader_bookmark_this_page
                        },
                    ),
                    // 已加书签时用主题色高亮，避免和未加状态时视觉上分不开
                    tint = when {
                        onToggleBookmarked == null -> LocalContentColor.current.copy(alpha = .38f)
                        bookmarked -> MaterialTheme.colorScheme.primary
                        else -> LocalContentColor.current
                    },
                )
            }
            // SY <--
        },
    )
}

@Composable
internal fun ReaderHudButton(onEditHud: () -> Unit, showLabel: Boolean, compact: Boolean = false) {
    val label = androidStringResource(R.string.reader_hud_title)
    val icon = painterResource(R.drawable.ic_reader_header_footer)
    if (showLabel) {
        TextButton(
            onClick = onEditHud,
            modifier = Modifier.heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = if (compact) 6.dp else 12.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(if (compact) 4.dp else 6.dp))
            Text(
                label,
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        IconButton(onClick = onEditHud, modifier = Modifier.size(48.dp)) {
            Icon(icon, contentDescription = label)
        }
    }
}
