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
import androidx.compose.material.icons.outlined.RocketLaunch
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
import androidx.compose.ui.text.style.TextOverflow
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
import tachiyomi.presentation.core.screens.InfoScreen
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
        R.string.display_standard to R.string.display_standard_description,
        R.string.eink_screen_mono to R.string.eink_screen_mono_summary,
        R.string.eink_screen_color to R.string.eink_screen_color_summary,
    )
    InfoScreen(
        icon = Icons.Outlined.RocketLaunch,
        headingText = composeStringResource(R.string.display_mode_prompt),
        subtitleText = composeStringResource(R.string.display_mode_intro),
        acceptText = stringResource(MR.strings.onboarding_action_next),
        canAccept = selected != null,
        onAcceptClick = { selected?.let { onSelect(it != 0, it == 2) } },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().selectableGroup().padding(vertical = 12.dp),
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
    val context = LocalContext.current
    val configured = komgaReady || localReady || remember {
        WebDavConnectionStore.all().isNotEmpty() || SmbConnectionStore.all().isNotEmpty() ||
            Cloud115ConnectionStore.all().isNotEmpty()
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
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
                modifier = Modifier.size(64.dp),
            )
            Text(
                text = composeStringResource(R.string.onboarding_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 12.dp).semantics { heading() },
            )
            Text(
                text = composeStringResource(R.string.ui_source_intro),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
            )

            OnboardingSourceCard(
                icon = sourceIcon(SourceKind.Local),
                title = composeStringResource(R.string.ui_source_local),
                desc = composeStringResource(R.string.onboarding_local_desc),
                ready = localReady,
                onClick = { onPick(AddSourceScreen.Local) },
            )
            OnboardingSourceCard(
                icon = sourceIcon(SourceKind.Komga),
                title = composeStringResource(R.string.onboarding_komga),
                desc = composeStringResource(R.string.ui_source_komga),
                ready = komgaReady,
                onClick = { onPick(AddSourceScreen.Komga(connId = null)) },
            )
            Text(
                composeStringResource(R.string.ui_source_nas),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            OnboardingSourceCard(
                icon = sourceIcon(SourceKind.WebDav),
                title = composeStringResource(R.string.onboarding_webdav),
                desc = composeStringResource(R.string.onboarding_webdav_desc),
                ready = remember { WebDavConnectionStore.all().isNotEmpty() },
                onClick = { onPick(AddSourceScreen.WebDav(connId = null)) },
            )
            OnboardingSourceCard(
                icon = sourceIcon(SourceKind.Smb),
                title = composeStringResource(R.string.onboarding_smb),
                desc = composeStringResource(R.string.onboarding_smb_desc),
                ready = remember { SmbConnectionStore.all().isNotEmpty() },
                onClick = { onPick(AddSourceScreen.Smb(connId = null)) },
            )
            // SY <--
            // Komiho: 第 5 张 115 卡（OpenAPI 直连，不再需要 Alist 挂 WebDAV）。
            OnboardingSourceCard(
                icon = sourceIcon(SourceKind.Cloud115),
                title = composeStringResource(R.string.onboarding_cloud115),
                desc = composeStringResource(R.string.onboarding_cloud115_desc),
                ready = remember { Cloud115ConnectionStore.all().isNotEmpty() },
                onClick = { onPick(AddSourceScreen.Cloud115(connId = null)) },
            )

        }
        Button(
            onClick = onEnter,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).heightIn(min = 48.dp),
        ) {
            Text(composeStringResource(if (configured) R.string.onboarding_enter else R.string.ui_source_skip))
        }
    }
}

@Composable
private fun OnboardingSourceCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    desc: String,
    ready: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clickable(role = Role.Button, onClick = onClick),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = if (ready) {
                    composeStringResource(R.string.dashboard_configured)
                } else {
                    composeStringResource(R.string.onboarding_pending)
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (ready) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
