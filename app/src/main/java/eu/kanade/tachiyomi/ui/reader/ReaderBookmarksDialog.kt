package eu.kanade.tachiyomi.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.R
import tachiyomi.domain.chapter.model.BookmarkItem

// SY --> Komiho: 阅读器内「按页书签」列表对话框：在当前页加书签、跳转到某页、删除书签。
@Composable
fun ReaderBookmarksDialog(
    target: ReaderViewModel.BookmarkPage?,
    totalPages: Int,
    bookmarks: List<BookmarkItem>,
    onAdd: (ReaderViewModel.BookmarkPage) -> Unit,
    onRemove: (BookmarkItem) -> Unit,
    onJump: (BookmarkItem) -> Unit,
    onDismissRequest: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(R.string.reader_bookmarks_close)) }
        },
        title = { Text(stringResource(R.string.reader_bookmarks_title)) },
        text = {
            if (target == null) {
                Text(stringResource(R.string.reader_bookmarks_wait))
            } else {
                val marked = bookmarks.any { it.page == target.index }
                LazyColumn {
                    item {
                        TextButton(
                            enabled = !marked,
                            onClick = { onAdd(target) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(if (marked) Icons.Filled.Bookmark else Icons.Filled.Add, contentDescription = null)
                            Text(
                                stringResource(
                                    if (marked) R.string.reader_bookmarks_added else R.string.reader_bookmarks_add,
                                    target.index + 1,
                                ),
                            )
                        }
                    }
                    if (bookmarks.isEmpty()) {
                        item { Text(stringResource(R.string.reader_bookmarks_empty)) }
                    }
                    items(bookmarks, key = { it.id }) { bm ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    enabled = bm.page in 0 until totalPages,
                                    role = Role.Button,
                                    onClickLabel = stringResource(R.string.reader_jump_title),
                                ) { onJump(bm) }
                                .padding(vertical = 4.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Filled.Bookmark,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(R.string.reader_bookmark_page, bm.page + 1),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { onRemove(bm) },
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = stringResource(R.string.reader_bookmarks_delete_page, bm.page + 1),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

// SY <--
