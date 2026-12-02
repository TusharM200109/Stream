package com.example.ui.screens

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.local.CachedTrackEntity
import com.example.model.AppSettings
import com.example.model.DiscoverContentMode
import com.example.model.DownloadFileFormat
import com.example.model.DownloadStatus
import com.example.model.EqualizerPreset
import com.example.model.PlayerUiStyle
import com.example.model.StreamingQuality
import com.example.model.ThemeMode
import com.example.ui.components.DiscoverContentDialog
import com.example.ui.components.EqualizerSheet
import com.example.ui.components.WorldLanguagePickerDialog
import com.example.ui.theme.YtmSuccessGreen
import com.example.util.LanguageCatalog
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    appSettings: AppSettings,
    cachedTracks: List<CachedTrackEntity>,
    imageCacheBytes: Long,
    batteryOptimizationIgnored: Boolean,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onLanguageSelected: (String) -> Unit,
    onPlayerUiStyleChanged: (PlayerUiStyle) -> Unit,
    onDiscoverModeChanged: (DiscoverContentMode) -> Unit,
    onDiscoverRegionChanged: (String) -> Unit,
    onHomeContentCountChanged: (Int) -> Unit,
    onCacheHomeFeedDataChanged: (Boolean) -> Unit,
    onClearImagesCache: () -> Unit,
    onRefreshImageCacheSize: () -> Unit,
    onStreamingQualityChanged: (StreamingQuality) -> Unit,
    onLoudnessNormalizationChanged: (Boolean) -> Unit,
    onCacheSongsChanged: (Boolean) -> Unit,
    onSkipSilenceChanged: (Boolean) -> Unit,
    onRestoreLastPlaybackSessionChanged: (Boolean) -> Unit,
    onAutoOpenPlayerScreenChanged: (Boolean) -> Unit,
    onUpdateEqualizer: (enabled: Boolean, preset: EqualizerPreset, bandsMb: List<Int>) -> Unit,
    onStopMusicOnTaskClearChanged: (Boolean) -> Unit,
    onRefreshBatteryOptimization: () -> Unit,
    onAutoDownloadFavoritesChanged: (Boolean) -> Unit,
    onDownloadFileFormatChanged: (DownloadFileFormat) -> Unit,
    onExportLocationPicked: (Uri) -> Unit,
    onExportDownloadedFiles: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var personalisationExpanded by rememberSaveable { mutableStateOf(true) }
    var contentExpanded by rememberSaveable { mutableStateOf(false) }
    var playbackExpanded by rememberSaveable { mutableStateOf(false) }
    var downloadExpanded by rememberSaveable { mutableStateOf(false) }

    var showLanguageDialog by remember { mutableStateOf(false) }
    var showDiscoverDialog by remember { mutableStateOf(false) }
    var showEqualizerSheet by remember { mutableStateOf(false) }
    var pendingExportAfterPick by remember { mutableStateOf(false) }
    val selectedRegionLabel = remember(appSettings.discoverRegionCode) {
        val code = appSettings.discoverRegionCode.trim().uppercase().ifBlank { "IN" }
        LanguageCatalog.allRegions.firstOrNull { it.code.equals(code, ignoreCase = true) }
            ?.let { "${it.displayName} (${it.code})" }
            ?: code
    }

    var hasNotificationPermission by remember {
        mutableStateOf(isMediaNotificationEnabled(context))
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        hasNotificationPermission = isMediaNotificationEnabled(context)
    }

    val treePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            onExportLocationPicked(treeUri)
            if (pendingExportAfterPick) {
                pendingExportAfterPick = false
                onExportDownloadedFiles()
            }
        } else {
            pendingExportAfterPick = false
        }
    }

    LaunchedEffect(Unit) {
        onRefreshImageCacheSize()
        onRefreshBatteryOptimization()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshBatteryOptimization()
                onRefreshImageCacheSize()
                hasNotificationPermission = isMediaNotificationEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val currentLanguageOption = remember(appSettings.languageTag) {
        LanguageCatalog.findByCode(appSettings.languageTag)
    }
    val completedDownloadsCount = remember(cachedTracks) {
        cachedTracks.count { it.downloadStatus == DownloadStatus.COMPLETED.name }
    }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background
                    )
                )
            )
    ) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 160.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .testTag("settings_list")
        ) {
            item {
                Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
                    Text(
                        text = "SETTINGS",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "App Personalisation & Playback",
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }

            // 1. Personalisation Dropdown
            item {
                SettingsDropdownCard(
                    title = "Personalisation",
                    subtitle = "${appSettings.themeMode.label} • ${currentLanguageOption.englishName} • ${appSettings.playerUiStyle.label}",
                    icon = Icons.Rounded.Palette,
                    expanded = personalisationExpanded,
                    onToggleExpand = { personalisationExpanded = !personalisationExpanded },
                    testTag = "settings_group_personalisation"
                ) {
                    Text(
                        text = "Theme mode",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        ThemeChoicePill(
                            label = "Dynamic",
                            icon = Icons.Rounded.AutoAwesome,
                            selected = appSettings.themeMode == ThemeMode.DYNAMIC,
                            onClick = { onThemeModeChanged(ThemeMode.DYNAMIC) },
                            testTag = "theme_option_dynamic"
                        )
                        ThemeChoicePill(
                            label = "System default",
                            icon = Icons.Rounded.SettingsBrightness,
                            selected = appSettings.themeMode == ThemeMode.SYSTEM,
                            onClick = { onThemeModeChanged(ThemeMode.SYSTEM) },
                            testTag = "theme_option_system"
                        )
                        ThemeChoicePill(
                            label = "Dark",
                            icon = Icons.Rounded.DarkMode,
                            selected = appSettings.themeMode == ThemeMode.DARK,
                            onClick = { onThemeModeChanged(ThemeMode.DARK) },
                            testTag = "theme_option_dark"
                        )
                        ThemeChoicePill(
                            label = "Light",
                            icon = Icons.Rounded.LightMode,
                            selected = appSettings.themeMode == ThemeMode.LIGHT,
                            onClick = { onThemeModeChanged(ThemeMode.LIGHT) },
                            testTag = "theme_option_light"
                        )
                    }

                    SettingsDivider()

                    SettingsActionRow(
                        icon = Icons.Rounded.Translate,
                        title = "Language",
                        subtitle = if (currentLanguageOption.code.isBlank()) {
                            "System Default (Every world language available)"
                        } else {
                            "${currentLanguageOption.englishName} (${currentLanguageOption.nativeName})"
                        },
                        trailingLabel = "Change",
                        onClick = { showLanguageDialog = true },
                        testTag = "settings_language_row"
                    )

                    SettingsDivider()

                    Text(
                        text = "Player UI",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        PlayerUiStyle.entries.forEach { style ->
                            val selected = appSettings.playerUiStyle == style
                            FilterChip(
                                selected = selected,
                                onClick = { onPlayerUiStyleChanged(style) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (style == PlayerUiStyle.GESTURE) {
                                            Icons.Rounded.TouchApp
                                        } else {
                                            Icons.Rounded.Tune
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                label = { Text(style.label) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("player_ui_${style.name.lowercase()}")
                            )
                        }
                    }
                    Text(
                        text = appSettings.playerUiStyle.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            // 2. Content Dropdown
            item {
                SettingsDropdownCard(
                    title = "Content",
                    subtitle = "${appSettings.discoverContentMode.label} • $selectedRegionLabel • ${appSettings.homeContentCount} items",
                    icon = Icons.Rounded.Public,
                    expanded = contentExpanded,
                    onToggleExpand = { contentExpanded = !contentExpanded },
                    testTag = "settings_group_content"
                ) {
                    SettingsActionRow(
                        icon = Icons.Rounded.Public,
                        title = "Set discover content",
                        subtitle = "${appSettings.discoverContentMode.label} • Country: $selectedRegionLabel",
                        trailingLabel = "Configure",
                        onClick = { showDiscoverDialog = true },
                        testTag = "settings_discover_content_row"
                    )

                    SettingsDivider()

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Numbers,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Home content count", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Show up to ${appSettings.homeContentCount} tracks in Home & Charts",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "${appSettings.homeContentCount}",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    var sliderCount by remember(appSettings.homeContentCount) {
                        mutableStateOf(appSettings.homeContentCount.toFloat())
                    }
                    Slider(
                        value = sliderCount,
                        onValueChange = { sliderCount = it.roundToInt().toFloat() },
                        onValueChangeFinished = { onHomeContentCountChanged(sliderCount.roundToInt()) },
                        valueRange = 10f..50f,
                        steps = 7,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_home_count_slider")
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(12, 24, 36, 50).forEach { count ->
                            FilterChip(
                                selected = appSettings.homeContentCount == count,
                                onClick = { onHomeContentCountChanged(count) },
                                label = { Text("$count") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    SettingsDivider()

                    SettingsSwitchRow(
                        icon = Icons.Rounded.Cached,
                        title = "Cache home screen content data",
                        subtitle = "Save Home feed on device for instant startup & offline fallback",
                        checked = appSettings.cacheHomeFeedData,
                        onCheckedChange = onCacheHomeFeedDataChanged,
                        testTag = "settings_cache_home_switch"
                    )

                    SettingsDivider()

                    SettingsActionRow(
                        icon = Icons.Rounded.DeleteSweep,
                        title = "Clear images cache",
                        subtitle = "Currently using ${formatBytes(imageCacheBytes)} for album artwork",
                        trailingLabel = "Clear",
                        onClick = onClearImagesCache,
                        testTag = "settings_clear_image_cache_row"
                    )
                }
            }

            // 3. Playback & Audio Dropdown
            item {
                SettingsDropdownCard(
                    title = "Playback & Audio",
                    subtitle = "${appSettings.streamingQuality.label} quality • EQ ${if (appSettings.equalizerEnabled) appSettings.equalizerPreset.label else "Off"}",
                    icon = Icons.Rounded.GraphicEq,
                    expanded = playbackExpanded,
                    onToggleExpand = { playbackExpanded = !playbackExpanded },
                    testTag = "settings_group_playback"
                ) {
                    Text(
                        text = "Streaming quality",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        StreamingQuality.entries.forEach { q ->
                            val selected = appSettings.streamingQuality == q
                            FilterChip(
                                selected = selected,
                                onClick = { onStreamingQualityChanged(q) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.HighQuality,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                label = { Text(q.label) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("streaming_quality_${q.name.lowercase()}")
                            )
                        }
                    }
                    Text(
                        text = appSettings.streamingQuality.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )

                    SettingsDivider()

                    SettingsSwitchRow(
                        icon = Icons.Rounded.VolumeUp,
                        title = "Loudness normalization",
                        subtitle = "Balance audio loudness evenly across different tracks",
                        checked = appSettings.loudnessNormalization,
                        onCheckedChange = onLoudnessNormalizationChanged,
                        testTag = "settings_loudness_switch"
                    )

                    SettingsDivider()

                    SettingsSwitchRow(
                        icon = Icons.Rounded.Cached,
                        title = "Cache songs",
                        subtitle = "Cache played song chunks for smoother replay",
                        checked = appSettings.cacheSongs,
                        onCheckedChange = onCacheSongsChanged,
                        testTag = "settings_cache_songs_switch"
                    )

                    SettingsDivider()

                    SettingsSwitchRow(
                        icon = Icons.Rounded.FastForward,
                        title = "Skip silence",
                        subtitle = "Automatically skip silent gaps in audio playback",
                        checked = appSettings.skipSilence,
                        onCheckedChange = onSkipSilenceChanged,
                        testTag = "settings_skip_silence_switch"
                    )

                    SettingsDivider()

                    SettingsSwitchRow(
                        icon = Icons.Rounded.History,
                        title = "Restore last playback session",
                        subtitle = "Resume your last queue & track position when opening the app",
                        checked = appSettings.restoreLastPlaybackSession,
                        onCheckedChange = onRestoreLastPlaybackSessionChanged,
                        testTag = "settings_restore_session_switch"
                    )

                    SettingsDivider()

                    SettingsSwitchRow(
                        icon = Icons.Rounded.OpenInFull,
                        title = "Auto open player screen",
                        subtitle = "Automatically expand Now Playing sheet when a track starts",
                        checked = appSettings.autoOpenPlayerScreen,
                        onCheckedChange = onAutoOpenPlayerScreenChanged,
                        testTag = "settings_auto_open_player_switch"
                    )

                    SettingsDivider()

                    SettingsActionRow(
                        icon = Icons.Rounded.Equalizer,
                        title = "Equalizer",
                        subtitle = if (appSettings.equalizerEnabled) {
                            "Active • ${appSettings.equalizerPreset.label} preset"
                        } else {
                            "Off • Tap to adjust 5-band EQ"
                        },
                        trailingLabel = "Adjust",
                        onClick = { showEqualizerSheet = true },
                        testTag = "settings_equalizer_row"
                    )

                    SettingsDivider()

                    SettingsSwitchRow(
                        icon = Icons.Rounded.PowerSettingsNew,
                        title = "Stop music on task clear",
                        subtitle = "Stop playback and close service when swiped from Recents",
                        checked = appSettings.stopMusicOnTaskClear,
                        onCheckedChange = onStopMusicOnTaskClearChanged,
                        testTag = "settings_stop_on_task_clear_switch"
                    )

                    SettingsDivider()

                    SettingsActionRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "Media notification permission",
                        subtitle = if (hasNotificationPermission) {
                            "Allowed • Lock screen & background controls enabled"
                        } else {
                            "Required on Android 13+ for lock screen & background service"
                        },
                        trailingLabel = if (hasNotificationPermission) "Allowed" else "Allow",
                        highlightTrailing = hasNotificationPermission,
                        onClick = {
                            val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) == PackageManager.PERMISSION_GRANTED
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !runtimeGranted) {
                                runCatching {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }.onFailure {
                                    val notifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    runCatching { context.startActivity(notifIntent) }
                                }
                            } else {
                                val channelMuted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                                    context.getSystemService(NotificationManager::class.java)
                                        ?.getNotificationChannel("pulsestream_media_channel")
                                        ?.importance == NotificationManager.IMPORTANCE_NONE
                                val channelIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && channelMuted) {
                                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        putExtra(Settings.EXTRA_CHANNEL_ID, "pulsestream_media_channel")
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                } else {
                                    null
                                }
                                val notifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                val fallbackDetails = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                ).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                runCatching {
                                    context.startActivity(channelIntent ?: notifIntent)
                                }.onFailure {
                                    runCatching { context.startActivity(notifIntent) }
                                        .onFailure { runCatching { context.startActivity(fallbackDetails) } }
                                }
                            }
                        },
                        testTag = "settings_notification_perm_row"
                    )

                    SettingsDivider()

                    SettingsActionRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = "Ignore battery optimization",
                        subtitle = if (batteryOptimizationIgnored) {
                            "Unrestricted • Background playback protected"
                        } else {
                            "Tap App battery usage -> Unrestricted for background & screen-off playback"
                        },
                        trailingLabel = if (batteryOptimizationIgnored) "Enabled" else "App Info",
                        highlightTrailing = batteryOptimizationIgnored,
                        onClick = {
                            val appDetailsIntent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)
                            ).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            val batteryListIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching {
                                context.startActivity(appDetailsIntent)
                            }.onFailure {
                                runCatching { context.startActivity(batteryListIntent) }
                            }
                        },
                        testTag = "settings_battery_opt_row"
                    )
                }
            }

            // 4. Download Dropdown (explicitly named "Download")
            item {
                SettingsDropdownCard(
                    title = "Download",
                    subtitle = "${appSettings.downloadFileFormat.label} • $completedDownloadsCount offline file(s)",
                    icon = Icons.Rounded.Download,
                    expanded = downloadExpanded,
                    onToggleExpand = { downloadExpanded = !downloadExpanded },
                    testTag = "settings_group_download"
                ) {
                    SettingsSwitchRow(
                        icon = Icons.Rounded.DownloadForOffline,
                        title = "Auto download favorite songs",
                        subtitle = "Automatically save liked songs offline when hearted",
                        checked = appSettings.autoDownloadFavorites,
                        onCheckedChange = onAutoDownloadFavoritesChanged,
                        testTag = "settings_auto_download_favs_switch"
                    )

                    SettingsDivider()

                    Text(
                        text = "Download file format",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        DownloadFileFormat.entries.forEach { fmt ->
                            val selected = appSettings.downloadFileFormat == fmt
                            FilterChip(
                                selected = selected,
                                onClick = { onDownloadFileFormatChanged(fmt) },
                                label = { Text(fmt.label) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("download_format_${fmt.name.lowercase()}")
                            )
                        }
                    }

                    SettingsDivider()

                    SettingsActionRow(
                        icon = Icons.Rounded.UploadFile,
                        title = "Export downloaded files",
                        subtitle = if (completedDownloadsCount == 0) {
                            "Download tracks first to export audio files"
                        } else {
                            "Copy $completedDownloadsCount offline file(s) to your chosen folder"
                        },
                        trailingLabel = "Export",
                        onClick = {
                            if (appSettings.exportLocationUri.isBlank()) {
                                pendingExportAfterPick = true
                                treePickerLauncher.launch(null)
                            } else {
                                onExportDownloadedFiles()
                            }
                        },
                        testTag = "settings_export_files_row"
                    )

                    SettingsDivider()

                    SettingsActionRow(
                        icon = if (appSettings.exportLocationUri.isBlank()) {
                            Icons.Rounded.CreateNewFolder
                        } else {
                            Icons.Rounded.FolderOpen
                        },
                        title = "Download file export location",
                        subtitle = appSettings.exportLocationLabel.ifBlank {
                            "No folder chosen • Tap to pick export directory"
                        },
                        trailingLabel = if (appSettings.exportLocationUri.isBlank()) "Choose" else "Change",
                        onClick = {
                            pendingExportAfterPick = false
                            treePickerLauncher.launch(null)
                        },
                        testTag = "settings_export_location_row"
                    )
                }
            }
        }
    }

    if (showLanguageDialog) {
        WorldLanguagePickerDialog(
            selectedLanguageTag = appSettings.languageTag,
            onSelectLanguage = onLanguageSelected,
            onDismiss = { showLanguageDialog = false }
        )
    }

    if (showDiscoverDialog) {
        DiscoverContentDialog(
            selectedMode = appSettings.discoverContentMode,
            selectedRegionCode = appSettings.discoverRegionCode,
            onSelectMode = onDiscoverModeChanged,
            onSelectRegion = onDiscoverRegionChanged,
            onDismiss = { showDiscoverDialog = false }
        )
    }

    if (showEqualizerSheet) {
        EqualizerSheet(
            enabled = appSettings.equalizerEnabled,
            preset = appSettings.equalizerPreset,
            bandsMb = appSettings.equalizerBandsMb,
            onUpdateEqualizer = onUpdateEqualizer,
            onDismiss = { showEqualizerSheet = false }
        )
    }
}

@Composable
private fun SettingsDropdownCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    testTag: String,
    content: @Composable () -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "settings_chevron"
    )
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 16.dp, vertical = 16.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                    modifier = Modifier.rotate(chevronRotation)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                ) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f),
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    content()
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailingLabel: String,
    highlightTrailing: Boolean = false,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
            color = if (highlightTrailing) {
                YtmSuccessGreen.copy(alpha = 0.18f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            },
            shape = RoundedCornerShape(10.dp)
        ) {
            Text(
                text = trailingLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = if (highlightTrailing) YtmSuccessGreen else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun ThemeChoicePill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
        },
        label = { Text(label) },
        modifier = Modifier.testTag(testTag)
    )
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
        modifier = Modifier.padding(vertical = 8.dp)
    )
}

private fun isMediaNotificationEnabled(context: Context): Boolean {
    val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    if (!runtimeGranted) return false
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = nm?.getNotificationChannel("pulsestream_media_channel")
        if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
            return false
        }
    }
    return true
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb < 0.1) "${bytes / 1024L} KB" else String.format(Locale.US, "%.1f MB", mb)
}
