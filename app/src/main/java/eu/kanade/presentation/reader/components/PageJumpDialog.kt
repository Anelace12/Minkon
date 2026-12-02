package eu.kanade.presentation.reader.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.R

internal fun pageJumpIndex(input: String, totalPages: Int): Int? =
    input.toIntOrNull()?.takeIf { it in 1..totalPages }?.minus(1)

@Composable
internal fun PageJumpButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.reader_jump_title), onClick = onClick)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, textDecoration = TextDecoration.Underline) }
}

@Composable
internal fun PageJumpDialog(currentPage: Int, totalPages: Int, onDismiss: () -> Unit, onJump: (Int) -> Unit) {
    val focus = remember { FocusRequester() }
    var input by rememberSaveable(totalPages, stateSaver = TextFieldValue.Saver) {
        val text = currentPage.coerceIn(1, totalPages).toString()
        mutableStateOf(TextFieldValue(text, selection = TextRange(0, text.length)))
    }
    val index = pageJumpIndex(input.text, totalPages)
    val isError = input.text.isNotEmpty() && index == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reader_jump_title)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(stringResource(R.string.reader_jump_range, totalPages)) },
                singleLine = true,
                isError = isError,
                supportingText = if (isError) {
                    { Text(stringResource(R.string.reader_jump_out_of_range, totalPages)) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { index?.let(onJump) }),
                modifier = Modifier.focusRequester(focus),
            )
            LaunchedEffect(focus) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton(enabled = index != null, onClick = { index?.let(onJump) }) {
                Text(stringResource(R.string.reader_jump_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
