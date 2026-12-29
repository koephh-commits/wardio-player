package com.mwmods.wardio.ui.activities

import android.os.Bundle
import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LightMode
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.compose.material3.*
import com.mwmods.wardio.ui.components.BouncySwitch
import com.mwmods.wardio.tools.ScanProgress
import com.mwmods.wardio.tools.ScanPhase
import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import kotlinx.coroutines.launch
import com.mwmods.wardio.tools.PlaylistBackupManager
import com.mwmods.wardio.tools.MusicProvider
import androidx.compose.material.icons.filled.Sync
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.Brush
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mwmods.wardio.R
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.ui.theme.WardioTheme
import androidx.compose.ui.graphics.vector.ImageVector
import com.mwmods.wardio.BuildConfig

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsManager = SettingsManager.getInstance(this)
        enableEdgeToEdge()
        setContent {
            val themeMode = settingsManager.themeMode
            val systemInDarkTheme = isSystemInDarkTheme()
            val targetDarkTheme = when (themeMode) {
                1 -> false
                2 -> true
                else -> systemInDarkTheme
            }
            
            var useCustomColors by remember { mutableStateOf(settingsManager.useCustomColors) }
            var customColorPalette by remember { mutableIntStateOf(settingsManager.customColorPalette) }
            var useAmoledPitchBlack by remember { mutableStateOf(settingsManager.useAmoledPitchBlack) }
            
            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                        useCustomColors = settingsManager.useCustomColors
                        customColorPalette = settingsManager.customColorPalette
                        useAmoledPitchBlack = settingsManager.useAmoledPitchBlack
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            WardioTheme(
                darkTheme = targetDarkTheme,
                useCustomColors = useCustomColors,
                customColorPalette = customColorPalette,
                useAmoledPitchBlack = useAmoledPitchBlack
            ) {
                SettingsScreen(
                    onBack = { finish() }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settingsManager = remember { SettingsManager.getInstance(context) }
    var showWhatsapp by remember { mutableStateOf(settingsManager.showWhatsappAudio) }
    var keepScreenOn by remember { mutableStateOf(settingsManager.keepScreenOn) }

    var isCinematicEnabled by remember { mutableStateOf(settingsManager.isCinematicPlayerEnabled) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showBackupWarning by remember { mutableStateOf(settingsManager.showBackupWarning) }
    var scanProgress by remember { mutableStateOf<ScanProgress?>(null) }
    val isScanningLibrary = scanProgress != null
    var musicScanMode by remember { mutableIntStateOf(settingsManager.musicScanMode) }
    var showScanModeDialog by remember { mutableStateOf(false) }
    val currentLanguage = settingsManager.language
    val scope = rememberCoroutineScope()
    val backupManager = remember { PlaylistBackupManager(context) }
    val musicProvider = remember { MusicProvider(context) }

    val scanModeFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                settingsManager.musicFolderUri = uri.toString()
                settingsManager.isInitialFolderScanPending = true
                settingsManager.musicScanMode = 0
                musicScanMode = 0
                scope.launch {
                    scanProgress = ScanProgress(ScanPhase.DISCOVERING_FILES, 0, 0)
                    musicProvider.refreshLibrary { progress -> scanProgress = progress }
                    scanProgress = null
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let {
            scope.launch {
                context.contentResolver.openOutputStream(it)?.use { outputStream ->
                    val success = backupManager.exportPlaylists(outputStream)
                    Toast.makeText(
                        context,
                        if (success) context.getString(R.string.export_success) else context.getString(R.string.export_error),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            scope.launch {
                context.contentResolver.openInputStream(it)?.use { inputStream ->
                    val success = backupManager.importPlaylists(inputStream)
                    Toast.makeText(
                        context,
                        if (success) context.getString(R.string.import_success) else context.getString(R.string.import_error),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            confirmButton = {},
            title = { Text(stringResource(R.string.select_language)) },
            text = {
                Column {
                    val languages = listOf(
                        "system" to stringResource(R.string.lang_system),
                        "en" to stringResource(R.string.lang_english),
                        "ar" to stringResource(R.string.lang_arabic),
                        "es" to stringResource(R.string.lang_spanish),
                        "pt-BR" to stringResource(R.string.lang_portuguese),
                        "fr" to stringResource(R.string.lang_french),
                        "zh" to stringResource(R.string.lang_chinese),
                        "de" to stringResource(R.string.lang_german),
                        "ru" to stringResource(R.string.lang_russian),
                        "fa" to stringResource(R.string.lang_persian)
                    )
                    languages.forEach { (code, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    settingsManager.language = code
                                    val appLocales: LocaleListCompat = if (code == "system") {
                                        LocaleListCompat.getEmptyLocaleList()
                                    } else {
                                        LocaleListCompat.forLanguageTags(code)
                                    }
                                    AppCompatDelegate.setApplicationLocales(appLocales)
                                    showLanguageDialog = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = currentLanguage == code,
                                onClick = null 
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(label)
                        }
                    }
                }
            },
            shape = RoundedCornerShape(28.dp)
        )
    }




    if (showScanModeDialog) {
        AlertDialog(
            onDismissRequest = { showScanModeDialog = false },
            confirmButton = {},
            title = { Text(stringResource(R.string.scan_music_source)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.scan_music_source_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showScanModeDialog = false
                                scanModeFolderLauncher.launch(null)
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = musicScanMode == 0,
                            onClick = null
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(stringResource(R.string.scan_mode_folder), fontWeight = FontWeight.Medium)
                            Text(
                                stringResource(R.string.scan_mode_folder_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                musicScanMode = 1
                                settingsManager.musicScanMode = 1
                                settingsManager.hiddenFolders = emptySet()
                                showScanModeDialog = false
                                scope.launch {
                                    scanProgress = ScanProgress(ScanPhase.DISCOVERING_FILES, 0, 0)
                                    musicProvider.refreshLibrary { progress -> scanProgress = progress }
                                    scanProgress = null
                                }
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = musicScanMode == 1,
                            onClick = null
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(stringResource(R.string.scan_mode_auto), fontWeight = FontWeight.Medium)
                            Text(
                                stringResource(R.string.scan_mode_auto_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            shape = RoundedCornerShape(28.dp)
        )
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { 
                    Text(
                        stringResource(R.string.settings),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.primary
                    ) 
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack, 
                                    contentDescription = stringResource(R.string.cd_back),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // General Section
            SettingsSection(title = stringResource(R.string.general)) {
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.audio_settings),
                    supportingText = stringResource(R.string.audio_settings_desc),
                    icon = Icons.Default.MusicNote,
                    position = SectionPosition.FIRST,
                    onClick = { context.startActivity(Intent(context, AudioSettingsActivity::class.java)) }
                )

                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.keep_screen_on),
                    supportingText = stringResource(R.string.keep_screen_on_desc),
                    icon = Icons.Default.LightMode,
                    position = SectionPosition.MIDDLE,
                    trailingContent = {
                        BouncySwitch(
                            checked = keepScreenOn,
                            onCheckedChange = {
                                keepScreenOn = it
                                settingsManager.keepScreenOn = it
                            },
                            thumbContent = {
                                Icon(
                                    imageVector = if (keepScreenOn) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                )

                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.rescan_library),
                    supportingText = when {
                        scanProgress == null -> stringResource(R.string.rescan_library_desc)
                        scanProgress!!.total > 0 -> stringResource(
                            R.string.rescan_library_progress,
                            scanProgress!!.current,
                            scanProgress!!.total,
                            (scanProgress!!.fraction * 100).toInt()
                        )
                        else -> stringResource(R.string.rescan_library_discovering)
                    },
                    icon = Icons.Default.Sync,
                    position = SectionPosition.MIDDLE,
                    trailingContent = if (isScanningLibrary) {
                        {
                            val progress = scanProgress
                            if (progress != null && progress.total > 0) {
                                Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                    CircularProgressIndicator(
                                        progress = { progress.fraction },
                                        modifier = Modifier.size(28.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                                    )
                                }
                            } else {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    } else null,
                    onClick = {
                        if (!isScanningLibrary) {
                            scope.launch {
                                scanProgress = ScanProgress(ScanPhase.DISCOVERING_FILES, 0, 0)
                                val songs = musicProvider.refreshLibrary { progress ->
                                    scanProgress = progress
                                }
                                scanProgress = null
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.rescan_library_success, songs.size),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                )

                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.scan_music_source),
                    supportingText = if (musicScanMode == 0) stringResource(R.string.scan_mode_folder) else stringResource(R.string.scan_mode_auto),
                    icon = Icons.Default.Folder,
                    position = SectionPosition.MIDDLE,
                    onClick = { showScanModeDialog = true }
                )

                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.customization),
                    supportingText = stringResource(R.string.customization_desc),
                    icon = Icons.Default.Palette,
                    position = SectionPosition.MIDDLE,
                    onClick = { context.startActivity(Intent(context, CustomizationActivity::class.java)) }
                )
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.language),
                    supportingText = when(currentLanguage) {
                        "en" -> stringResource(R.string.lang_english)
                        "ar" -> stringResource(R.string.lang_arabic)
                        "es" -> stringResource(R.string.lang_spanish)
                        "pt-BR" -> stringResource(R.string.lang_portuguese)
                        "fr" -> stringResource(R.string.lang_french)
                        "zh" -> stringResource(R.string.lang_chinese)
                        "de" -> stringResource(R.string.lang_german)
                        "ru" -> stringResource(R.string.lang_russian)
                        "fa" -> stringResource(R.string.lang_persian)
                        else -> stringResource(R.string.lang_system)
                    },
                    icon = Icons.Default.Language,
                    position = SectionPosition.LAST,
                    onClick = { showLanguageDialog = true }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Backup Section
            SettingsSection(title = stringResource(R.string.backup)) {
                if (showBackupWarning) {
                    BackupWarningCard(
                        onDismiss = {
                            showBackupWarning = false
                            settingsManager.showBackupWarning = false
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.export_playlists),
                    supportingText = stringResource(R.string.export_playlists_desc),
                    icon = Icons.Default.CloudDownload,
                    position = SectionPosition.FIRST,
                    onClick = { exportLauncher.launch("playlists_backup.json") }
                )
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.import_playlists),
                    supportingText = stringResource(R.string.import_playlists_desc),
                    icon = Icons.Default.Refresh,
                    position = SectionPosition.LAST,
                    onClick = { importLauncher.launch(arrayOf("application/json", "application/octet-stream")) }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Security Section
            SettingsSection(title = stringResource(R.string.security)) {
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.permissions),
                    supportingText = stringResource(R.string.permissions_desc),
                    icon = Icons.Default.Security,
                    position = SectionPosition.SINGLE,
                    onClick = { context.startActivity(Intent(context, PermissionsActivity::class.java)) }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // About Section
            SettingsSection(title = stringResource(R.string.about)) {
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.about),
                    icon = Icons.Default.Info,
                    position = SectionPosition.SINGLE,
                    onClick = { context.startActivity(Intent(context, AboutActivity::class.java)) }
                )
            }
            
            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

enum class SectionPosition {
    FIRST, MIDDLE, LAST, SINGLE
}

@Composable
fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
            fontWeight = FontWeight.Bold
        )
        content()
    }
}

@Composable
fun SettingsPreferenceItem(
    headlineText: String,
    supportingText: String? = null,
    icon: ImageVector,
    position: SectionPosition,
    onClick: (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null
) {
    val shape = when (position) {
        SectionPosition.FIRST -> RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
        SectionPosition.MIDDLE -> RoundedCornerShape(4.dp)
        SectionPosition.LAST -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 28.dp, bottomEnd = 28.dp)
        SectionPosition.SINGLE -> RoundedCornerShape(28.dp)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        tonalElevation = 1.dp
    ) {
        ListItem(
            headlineContent = { Text(headlineText, fontWeight = FontWeight.Bold) },
            supportingContent = supportingText?.let { { Text(it) } },
            leadingContent = {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Icon(
                            icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            },
            trailingContent = trailingContent,
            colors = ListItemDefaults.colors(
                containerColor = androidx.compose.ui.graphics.Color.Transparent
            )
        )
    }
}



@Composable
fun BackupWarningCard(onDismiss: () -> Unit) {
    val containerColor = MaterialTheme.colorScheme.errorContainer
    val contentColor = MaterialTheme.colorScheme.onErrorContainer
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(24.dp),
        color = containerColor.copy(alpha = 0.85f),
        border = androidx.compose.foundation.BorderStroke(1.dp, contentColor.copy(alpha = 0.18f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(24.dp)
            )
            
            Spacer(modifier = Modifier.width(12.dp))
            
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(com.mwmods.wardio.R.string.backup_warning_title),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(com.mwmods.wardio.R.string.backup_warning_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.85f)
                )
            }
            
            Spacer(modifier = Modifier.width(8.dp))
            
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(contentColor.copy(alpha = 0.12f))
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cd_close),
                    tint = contentColor,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
