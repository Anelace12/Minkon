package app.mihonsy.komga.ui

import eu.kanade.presentation.theme.einkArtworkFilter
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.compose.material3.Button
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource as composeStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hippo.unifile.UniFile
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.cloud115.Cloud115ConnectionStore
import app.mihonsy.komga.data.smb.SmbConnectionStore
import app.mihonsy.komga.data.webdav.WebDavConnectionStore
import eu.kanade.presentation.more.settings.screen.SettingsDataScreen
import eu.kanade.tachiyomi.R
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.source.local.io.LocalSourceFileSystem
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class OnboardingActivity : KomgaBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        splash.removeAtFirstContentFrame()
        setContent {
            KomihoTheme {
                val ui = remember { Injekt.get<eu.kanade.domain.ui.UiPreferences>() }
                var modeChosen by remember { mutableStateOf(ui.displayModeChosen.get()) }
                fun enterLibrary(target: MainTab? = null) {
                    ui.onboardingComplete.set(true)
                    val launch = Intent(this, KomgaMainActivity::class.java)
                    if (target != null) launch.putExtra(EXTRA_TAB, target.ordinal)
                    startActivity(launch)
                    finish()
                }
                if (modeChosen) {
                    OnboardingScreen(onDone = ::enterLibrary)
                } else {
                    DisplayModePicker { eink, color ->
                        if (eink) ui.einkColorDisplay.set(color)
                        ui.einkMode.set(eink)
                        eu.kanade.tachiyomi.util.system.EinkReaderDefaults.sync()
                        ui.displayModeChosen.set(true)
                        modeChosen = true
                        if (intent.getBooleanExtra("sourceReady", false)) enterLibrary() else recreate()
                    }
                }
            }
        }
    }
}

@Composable
private fun DisplayModePicker(onSelect: (Boolean, Boolean) -> Unit) {
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val choices = listOf(
        R.string.display_standard to R.string.onboarding_mode_standard,
        R.string.eink_screen_mono to R.string.onboarding_mode_mono,
        R.string.eink_screen_color to R.string.onboarding_mode_color,
    )
    WelcomeStep(
        title = composeStringResource(R.string.onboarding_mode_title),
        subtitle = composeStringResource(R.string.onboarding_mode_hint),
        acceptText = stringResource(MR.strings.onboarding_action_next),
        canAccept = selected != null,
        onAcceptClick = { selected?.let { onSelect(it != 0, it == 2) } },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            choices.forEachIndexed { index, (title, description) ->
                DisplayModeOption(
                    title = composeStringResource(title),
                    description = composeStringResource(description),
                    selected = selected == index,
                    onSelect = { selected = index },
                )
            }
        }
    }
}

@Composable
internal fun DisplayModeOption(title: String, description: String, selected: Boolean, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(shape)
            .background(if (selected) colors.secondaryContainer else colors.surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (selected) colors.onSecondaryContainer else colors.onSurface)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun OnboardingScreen(onDone: (MainTab?) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { KomgaPreferences(context.applicationContext) }
    val storagePreferences = remember { Injekt.get<StoragePreferences>() }
    val localSourceFs = remember { Injekt.get<LocalSourceFileSystem>() }
    fun computeLocalDir(): UniFile? = localSourceFs.getBaseDirectory()
    var localDir by remember { mutableStateOf(computeLocalDir()) }

    // 授权状态翻转（授予/撤销 MANAGE_EXTERNAL_STORAGE 返回）→ 重算根目录；与主界面同款。
    var permTick by remember { mutableStateOf(0) }
    var lastPermState by remember {
        mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager())
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val now = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()
                if (now != lastPermState) {
                    lastPermState = now
                    permTick++
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        storagePreferences.localSourceRoot.changes().collect { localDir = computeLocalDir() }
    }
    LaunchedEffect(permTick) { localDir = computeLocalDir() }
    val pickLocalFolder = SettingsDataScreen.storageLocationPicker(storagePreferences.localSourceRoot)

    val draft = rememberSourceDraft()
    if (draft.screen == AddSourceScreen.TypeSelect) {
        OnboardingWelcome(
            komgaReady = remember { prefs.hasConnection() },
            localReady = localDir != null,
            onPick = draft::open,
            onEnter = { onDone(null) },
        )
    } else {
        AddSourceFlow(
            prefs = prefs,
            manageTick = permTick,
            localDir = localDir,
            onPickLocalFolder = { pickLocalFolder.launch(null) },
            onManageAccess = { launchManageAllFilesAccess(context) },
            onDismiss = { draft.open(AddSourceScreen.TypeSelect) },
            onSaved = { sourceId ->
                storagePreferences.browseSourceId.set(sourceId)
                onDone(if (sourceId.startsWith(SOURCE_ID_KOMGA_PREFIX)) null else MainTab.Browse)
            },
        )
    }
}

@Composable
private fun OnboardingWelcome(
    komgaReady: Boolean,
    localReady: Boolean,
    onPick: (AddSourceScreen) -> Unit,
    onEnter: () -> Unit,
) {
    val davReady = remember { WebDavConnectionStore.all().isNotEmpty() }
    val smbReady = remember { SmbConnectionStore.all().isNotEmpty() }
    val cloudReady = remember { Cloud115ConnectionStore.all().isNotEmpty() }
    val configured = komgaReady || localReady || davReady || smbReady || cloudReady
    WelcomeStep(
        title = composeStringResource(R.string.onboarding_title),
        subtitle = composeStringResource(R.string.onboarding_source_hint),
        acceptText = composeStringResource(if (configured) R.string.onboarding_enter else R.string.ui_source_skip),
        onAcceptClick = onEnter,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SourceGroup {
                SourceRow(
                    SourceKind.Local,
                    composeStringResource(R.string.ui_source_local),
                    localReady,
                    composeStringResource(R.string.onboarding_source_folder),
                ) { onPick(AddSourceScreen.Local) }
            }
            SourceGroup {
                SourceRow(
                    SourceKind.Komga,
                    composeStringResource(R.string.onboarding_komga),
                    komgaReady,
                    composeStringResource(R.string.onboarding_source_login),
                ) { onPick(AddSourceScreen.Komga(null)) }
            }
            Text(
                composeStringResource(R.string.ui_source_nas),
                modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SourceGroup {
                SourceRow(SourceKind.WebDav, composeStringResource(R.string.onboarding_webdav), davReady) {
                    onPick(AddSourceScreen.WebDav(null))
                }
                HorizontalDivider(Modifier.padding(start = 48.dp))
                SourceRow(SourceKind.Smb, composeStringResource(R.string.onboarding_smb), smbReady) {
                    onPick(AddSourceScreen.Smb(null))
                }
                HorizontalDivider(Modifier.padding(start = 48.dp))
                SourceRow(SourceKind.Cloud115, composeStringResource(R.string.onboarding_source_115), cloudReady) {
                    onPick(AddSourceScreen.Cloud115(null))
                }
            }
        }
    }
}

@Composable
private fun WelcomeStep(
    title: String,
    subtitle: String,
    acceptText: String,
    canAccept: Boolean = true,
    onAcceptClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.weight(1f).widthIn(max = 520.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val appIcon = remember {
                val drawable = context.packageManager.getApplicationIcon(context.packageName)
                if (drawable is android.graphics.drawable.BitmapDrawable) {
                    drawable.bitmap
                } else {
                    val size = maxOf(drawable.intrinsicWidth, drawable.intrinsicHeight).takeIf { it > 0 } ?: 192
                    val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, size, size)
                    drawable.draw(android.graphics.Canvas(bmp))
                    bmp
                }
            }
            Image(
                colorFilter = einkArtworkFilter(),
                bitmap = appIcon.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(52.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp).semantics { heading() },
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
            content()
        }
        Button(
            onClick = onAcceptClick,
            enabled = canAccept,
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 48.dp),
        ) {
            Text(acceptText, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SourceGroup(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        content()
    }
}

@Composable
private fun SourceRow(
    kind: SourceKind,
    title: String,
    ready: Boolean,
    description: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(sourceIcon(kind), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (ready || description != null) {
                Text(
                    text = if (ready) composeStringResource(R.string.dashboard_configured) else description.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
