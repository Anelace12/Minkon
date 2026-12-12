package eu.kanade.tachiyomi.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.sync.Position
import eu.kanade.tachiyomi.R

/** The position and the effect of each action stay together at any font size. */
@Composable
internal fun KomgaResumeDialog(request: ResumeComparison) = key(request) {
    val title = stringResource(R.string.resume_title)
    val short = LocalWindowInfo.current.containerDpSize.height < 480.dp
    val later: () -> Unit = { request.choose(ResumeChoice.Later) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = later,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.systemBarsPadding().padding(12.dp)
                .widthIn(max = if (short) 572.dp else 420.dp).fillMaxWidth()
                .semantics { paneTitle = title },
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    TextButton(onClick = later) { Text(stringResource(R.string.resume_later)) }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (short && maxWidth >= 460.dp) {
                        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val item = Modifier.weight(1f).fillMaxHeight()
                            ResumeOption(request, ResumeChoice.Local, item)
                            ResumeOption(request, ResumeChoice.Server, item)
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ResumeOption(request, ResumeChoice.Local, Modifier.fillMaxWidth())
                            ResumeOption(request, ResumeChoice.Server, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResumeOption(request: ResumeComparison, choice: ResumeChoice, modifier: Modifier) {
    val local = choice == ResumeChoice.Local
    val enabled = local || request.canJump
    val action = stringResource(
        when {
            local -> R.string.resume_keep_local
            enabled -> R.string.resume_use_server
            else -> R.string.resume_server_position
        },
    )
    val message = when {
        local -> stringResource(R.string.resume_upload_detail)
        enabled -> stringResource(R.string.resume_jump_detail)
        else -> stringResource(R.string.resume_invalid_page, request.totalPages)
    }
    val interaction = if (enabled) {
        Modifier.clickable(role = Role.Button, onClickLabel = action) { request.choose(choice) }
    } else {
        // Keep the information accessible without advertising an unavailable action.
        Modifier.semantics(mergeDescendants = true) {}
    }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        border = if (enabled) BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface) else null,
    ) {
        Column(
            modifier = interaction.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(action, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(
                    label(if (local) request.local else request.server),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun label(position: Position): String = when {
    position.completed -> stringResource(R.string.resume_completed)
    position.page == 0 -> stringResource(R.string.resume_unread)
    else -> stringResource(R.string.resume_page, position.page)
}
