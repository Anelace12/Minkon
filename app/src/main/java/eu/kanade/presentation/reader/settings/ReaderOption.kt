package eu.kanade.presentation.reader.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import tachiyomi.presentation.core.i18n.stringResource

/** A small visible control inside a full touch target. Long labels grow instead of clipping. */
@Composable
internal fun ReaderOption(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fill: Boolean = false,
    role: Role = Role.RadioButton,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(7.dp)
    val ink = if (selected) colors.surface else colors.onSurface
    val interaction = if (role == Role.Checkbox) {
        Modifier.toggleable(selected, enabled = enabled, role = role) { onClick() }
    } else {
        Modifier.selectable(selected, enabled = enabled, role = role, onClick = onClick)
    }
    Box(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).then(interaction),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.then(if (fill) Modifier.fillMaxWidth() else Modifier)
                .sizeIn(minWidth = 44.dp, minHeight = 32.dp)
                .background(if (selected) colors.onSurface else colors.surface, shape)
                .border(1.dp, if (selected) colors.onSurface else colors.outline, shape)
                .padding(horizontal = if (fill) 5.dp else 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides if (enabled) ink else ink.copy(alpha = .55f)) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(textAlign = TextAlign.Center), label)
            }
        }
    }
}

@Composable
internal fun ReaderOptionRow(
    labelRes: StringResource? = null,
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
        if (labelRes != null) {
            Text(
                stringResource(labelRes),
                modifier = Modifier.padding(top = 3.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
            )
        }
        FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}
