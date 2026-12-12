package app.mihonsy.komga.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import app.mihonsy.komga.data.storage.MinkonFolder
import eu.kanade.presentation.more.settings.screen.SettingsDataScreen
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun MinkonFolderSettings() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val prefs = remember { Injekt.get<StoragePreferences>() }
    val root by prefs.minkonRoot.collectAsState()
    val local by prefs.localSourceRoot.collectAsState()
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var chooseLocal by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            saving = true
            try {
                withContext(Dispatchers.IO) { MinkonFolder.select(context, uri) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, resources.getString(R.string.minkon_folder_error, e.localizedMessage.orEmpty()), Toast.LENGTH_LONG).show()
            } finally {
                saving = false
            }
        }
    }
    val localPicker = SettingsDataScreen.storageLocationPicker(prefs.localSourceRoot)
    val current = if (root.isBlank()) stringResource(R.string.minkon_folder_choose) else MinkonFolder.displayPath(root)
    TextPreferenceWidget(
        title = stringResource(R.string.minkon_folder_title),
        subtitle = current + "\n" + stringResource(R.string.minkon_folder_children),
        onPreferenceClick = if (saving) null else ({
            try {
                picker.launch(root.takeIf { it.isNotBlank() }?.toUri())
            } catch (e: android.content.ActivityNotFoundException) {
                Toast.makeText(context, R.string.minkon_picker_missing, Toast.LENGTH_LONG).show()
            }
        }),
    )
    if (root.isNotBlank()) {
        TextPreferenceWidget(
            title = stringResource(R.string.minkon_local_folder),
            subtitle = if (local.isBlank()) "$current/local" else MinkonFolder.displayPath(local),
            onPreferenceClick = { chooseLocal = true },
        )
    }
    if (chooseLocal) {
        AlertDialog(
            onDismissRequest = { chooseLocal = false },
            title = { Text(stringResource(R.string.minkon_local_folder)) },
            text = { Text(stringResource(R.string.minkon_local_folder_choice)) },
            confirmButton = {
                TextButton(onClick = {
                    chooseLocal = false
                    try {
                        localPicker.launch((local.ifBlank { root }).toUri())
                    } catch (e: android.content.ActivityNotFoundException) {
                        Toast.makeText(context, R.string.minkon_picker_missing, Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.minkon_folder_other)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    prefs.localSourceRoot.set("")
                    chooseLocal = false
                }) { Text(stringResource(R.string.minkon_folder_use_local)) }
            },
        )
    }
}
