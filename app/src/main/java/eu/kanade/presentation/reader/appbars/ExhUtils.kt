package eu.kanade.presentation.reader.appbars

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource as androidStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.R
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun ExhUtils(
    isVisible: Boolean,
    onOpenBookmarks: () -> Unit,
    onEditHud: (() -> Unit)?,
    progressLabel: String?,
    onReviewProgress: (() -> Unit)?,
    onSetExhUtilsVisibility: (Boolean) -> Unit,
    backgroundColor: Color,
    isAutoScroll: Boolean,
    isAutoScrollEnabled: Boolean,
    onToggleAutoscroll: (Boolean) -> Unit,
    autoScrollFrequency: String,
    onSetAutoScrollFrequency: (String) -> Unit,
    onClickAutoScrollHelp: () -> Unit,
    onClickRetryAll: (() -> Unit)?,
    onClickRetryAllHelp: () -> Unit,
    onClickBoostPage: (() -> Unit)?,
    onClickBoostPageHelp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(backgroundColor),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AnimatedVisibility(visible = isVisible) {
            Column {
                Row(
                    Modifier
                        .fillMaxWidth(0.9f)
                        .height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth(0.5f)
                            .fillMaxHeight()
                            .padding(5.dp)
                            .clickable(enabled = isAutoScrollEnabled) { onToggleAutoscroll(!isAutoScroll) },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            Modifier.weight(3f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = stringResource(SYMR.strings.eh_autoscroll),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.SansSerif,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.fillMaxWidth(0.75f),
                                textAlign = TextAlign.Center,
                            )
                        }
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Switch(
                                checked = isAutoScroll,
                                onCheckedChange = null,
                                enabled = isAutoScrollEnabled,
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(0.9f).padding(5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            Modifier.weight(3f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            var autoScrollFrequencyState by remember {
                                mutableStateOf(autoScrollFrequency)
                            }
                            TextField(
                                value = autoScrollFrequencyState,
                                onValueChange = {
                                    autoScrollFrequencyState = it
                                    onSetAutoScrollFrequency(it)
                                },
                                isError = !isAutoScrollEnabled,
                                singleLine = true,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                                ),
                                modifier = Modifier.fillMaxWidth(0.75f),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Decimal,
                                ),
                            )
                            AnimatedVisibility(!isAutoScrollEnabled) {
                                Text(
                                    text = stringResource(SYMR.strings.eh_autoscroll_freq_invalid),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        val autoScrollHelp = stringResource(SYMR.strings.eh_autoscroll_help)
                        TextButton(
                            onClick = onClickAutoScrollHelp,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "?",
                                modifier = Modifier.clearAndSetSemantics { contentDescription = autoScrollHelp },
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                if (onClickRetryAll != null || onClickBoostPage != null) {
                    Row(
                        Modifier.fillMaxWidth(0.9f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onClickRetryAll != null) {
                            ReaderPageTool(
                                label = stringResource(SYMR.strings.eh_retry_all),
                                helpLabel = stringResource(SYMR.strings.eh_retry_all_help),
                                onClick = onClickRetryAll,
                                onHelp = onClickRetryAllHelp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (onClickBoostPage != null) {
                            ReaderPageTool(
                                label = stringResource(SYMR.strings.eh_boost_page),
                                helpLabel = stringResource(SYMR.strings.eh_boost_page_help),
                                onClick = onClickBoostPage,
                                onHelp = onClickBoostPageHelp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val crowded = onEditHud != null && progressLabel != null
            val narrow = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 320
            Row(
                modifier = Modifier.weight(if (crowded) 1.45f else 1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onEditHud != null) {
                    ReaderHudButton(onEditHud, showLabel = !crowded && !narrow, compact = true)
                }
                if (progressLabel != null) {
                    if (onReviewProgress == null) {
                        Text(
                            progressLabel,
                            modifier = Modifier.padding(horizontal = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    } else {
                        ReaderMenuButton(progressLabel, onReviewProgress, narrow)
                    }
                }
            }
            IconButton(onClick = { onSetExhUtilsVisibility(!isVisible) }) {
                Icon(
                    imageVector = if (isVisible) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    contentDescription = stringResource(if (isVisible) MR.strings.action_collapse else MR.strings.action_expand),
                )
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                ReaderMenuButton(androidStringResource(R.string.reader_bookmark_list), onOpenBookmarks, narrow)
            }
        }
    }
}

@Composable
private fun ReaderMenuButton(label: String, onClick: () -> Unit, narrow: Boolean) {
    TextButton(
        modifier = Modifier.heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = if (narrow) 4.dp else 8.dp),
        onClick = onClick,
    ) {
        Text(
            label,
            style = if (narrow) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ReaderPageTool(
    label: String,
    helpLabel: String,
    onClick: () -> Unit,
    onHelp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.padding(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onClick, modifier = Modifier.weight(3f)) {
            Text(
                label,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontFamily = FontFamily.SansSerif,
            )
        }
        TextButton(onClick = onHelp, modifier = Modifier.weight(1f)) {
            Text(
                "?",
                modifier = Modifier.clearAndSetSemantics { contentDescription = helpLabel },
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
@PreviewLightDark
private fun ExhUtilsPreview() {
    Surface {
        ExhUtils(
            isVisible = true,
            onEditHud = null,
            onOpenBookmarks = {},
            progressLabel = null,
            onReviewProgress = null,
            onSetExhUtilsVisibility = {},
            backgroundColor = Color.Black,
            isAutoScroll = true,
            isAutoScrollEnabled = true,
            onToggleAutoscroll = {},
            autoScrollFrequency = "3.0",
            onSetAutoScrollFrequency = {},
            onClickAutoScrollHelp = {},
            onClickBoostPage = {},
            onClickBoostPageHelp = {},
            onClickRetryAll = {},
            onClickRetryAllHelp = {},
        )
    }
}
