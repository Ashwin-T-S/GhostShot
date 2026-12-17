package com.ghostshot.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Swipe
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ghostshot.app.data.BinItem
import com.ghostshot.app.data.BinRepository
import com.ghostshot.app.data.DeletionMode
import com.ghostshot.app.data.DurationUnit
import com.ghostshot.app.data.GhostShotSettings
import com.ghostshot.app.data.ScheduledDeletion
import com.ghostshot.app.data.ScheduledDeletionDb
import com.ghostshot.app.data.SettingsRepository
import com.ghostshot.app.deletion.DeletionScheduler
import com.ghostshot.app.overlay.ScreenshotOverlayManager
import com.ghostshot.app.permissions.PermissionManager
import com.ghostshot.app.service.ScreenshotWatcherService
import com.ghostshot.app.ui.bin.BinScreen
import com.ghostshot.app.ui.common.BitmapCache
import com.ghostshot.app.ui.home.HomeScreen
import com.ghostshot.app.ui.permissions.PermissionsDialog
import com.ghostshot.app.ui.swipe.SwipeSortScreen
import com.ghostshot.app.ui.theme.GhostShotTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AppTab(val label: String) {
    HOME("Home"),
    SWIPE("Swipe & Sort"),
    BIN("Bin")
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val settingsRepo = SettingsRepository(applicationContext)
        val deletionDb = ScheduledDeletionDb.getInstance(applicationContext)
        val binRepo = BinRepository.getInstance(applicationContext)

        setContent {
            GhostShotTheme {
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current
                val scope = rememberCoroutineScope()

                val settings by settingsRepo.settingsFlow.collectAsState(initial = GhostShotSettings())
                val waitingItems by deletionDb.waitingFlow.collectAsState()
                val binItems by binRepo.binFlow.collectAsState()

                var activeTab by remember { mutableStateOf(AppTab.HOME) }
                var visitedTabs by remember { mutableStateOf(setOf(AppTab.HOME)) }
                var refreshTick by remember { mutableIntStateOf(0) }
                var showPermissions by remember { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    withContext(Dispatchers.IO) {
                        DeletionScheduler.processOverdueOnly(context.applicationContext)
                    }
                    // Pre-warm Swipe & Bin tabs after Home draws so first tab switch is instant
                    delay(350L)
                    visitedTabs = setOf(AppTab.HOME, AppTab.SWIPE, AppTab.BIN)
                }

                // Refresh permission checks on resume; release UI preview bitmaps when leaving the app
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> refreshTick++
                            Lifecycle.Event.ON_STOP -> {
                                if (!isChangingConfigurations) {
                                    BitmapCache.clear()
                                }
                            }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                val permissionStatus = remember(
                    refreshTick,
                    settings.screenshotFolderUri,
                    settings.screenshotFolderDisplay
                ) {
                    PermissionManager.checkStatus(
                        context = context,
                        savedFolderUri = settings.screenshotFolderUri,
                        savedFolderDisplay = settings.screenshotFolderDisplay
                    )
                }

                // Start the zero-polling ContentObserver + FileObserver watcher once core permissions are granted
                LaunchedEffect(
                    permissionStatus.hasReadMediaPermission,
                    permissionStatus.hasOverlayPermission
                ) {
                    if (permissionStatus.hasReadMediaPermission && permissionStatus.hasOverlayPermission) {
                        ScreenshotWatcherService.start(context.applicationContext)
                    }
                }

                val folderPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree()
                ) { uri ->
                    if (uri != null) {
                        val displayPath = PermissionManager.persistFolderUri(context, uri)
                        scope.launch {
                            settingsRepo.saveScreenshotFolder(uri.toString(), displayPath)
                        }
                    }
                    refreshTick++
                }

                val runtimePermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) {
                    refreshTick++
                }

                val binBytes = remember(binItems) { binItems.sumOf { it.sizeBytes } }
                val waitingIds = remember(waitingItems) { waitingItems.map { it.mediaId }.toSet() }

                val onOpenPermissions = remember { { showPermissions = true } }
                val onOpenBin = remember {
                    {
                        visitedTabs = visitedTabs + AppTab.BIN
                        activeTab = AppTab.BIN
                    }
                }
                val onTestLiveOverlay = remember(settings.activePresets) {
                    {
                        ScreenshotOverlayManager.show(
                            context = context.applicationContext,
                            screenshot = null,
                            presets = settings.activePresets
                        )
                    }
                }
                val onCancelScheduled: (ScheduledDeletion) -> Unit = remember {
                    { item ->
                        scope.launch(Dispatchers.IO) {
                            DeletionScheduler.cancel(context.applicationContext, item.mediaId)
                        }
                    }
                }
                val onDeleteNow: (ScheduledDeletion) -> Unit = remember {
                    { item ->
                        scope.launch(Dispatchers.IO) {
                            DeletionScheduler.deleteNow(context.applicationContext, item)
                        }
                    }
                }
                val onToggleDeletionMode: (DeletionMode) -> Unit = remember {
                    { mode ->
                        scope.launch { settingsRepo.setDeletionMode(mode) }
                    }
                }
                val onApplyPresetCount: (Int) -> Unit = remember {
                    { count ->
                        scope.launch { settingsRepo.applyPresetCount(count) }
                    }
                }
                val onUpdatePreset: (Int, Int, DurationUnit, Boolean) -> Unit = remember {
                    { id, value, unit, enabled ->
                        scope.launch { settingsRepo.updatePreset(id, value, unit, enabled) }
                    }
                }
                val onRestoreBin: suspend (BinItem) -> Boolean = remember(settings.screenshotFolderUri) {
                    { item ->
                        binRepo.restore(item, settings.screenshotFolderUri)
                    }
                }
                val onDeleteForeverBin: (BinItem) -> Unit = remember {
                    { item ->
                        scope.launch(Dispatchers.IO) {
                            val freed = binRepo.deletePermanentlyFromBin(item)
                            settingsRepo.recordDeletion(freed)
                        }
                    }
                }
                val onEmptyBin = remember(binItems) {
                    {
                        scope.launch(Dispatchers.IO) {
                            val count = binItems.size
                            val freed = binRepo.emptyBin()
                            settingsRepo.recordDeletions(count, freed)
                        }
                        Unit
                    }
                }

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            NavigationBarItem(
                                selected = activeTab == AppTab.HOME,
                                onClick = { activeTab = AppTab.HOME },
                                icon = {
                                    Icon(Icons.Outlined.Home, contentDescription = "Home")
                                },
                                label = { Text(AppTab.HOME.label) }
                            )
                            NavigationBarItem(
                                selected = activeTab == AppTab.SWIPE,
                                onClick = {
                                    visitedTabs = visitedTabs + AppTab.SWIPE
                                    activeTab = AppTab.SWIPE
                                },
                                icon = {
                                    Icon(Icons.Outlined.Swipe, contentDescription = "Swipe & Sort")
                                },
                                label = { Text(AppTab.SWIPE.label) }
                            )
                            NavigationBarItem(
                                selected = activeTab == AppTab.BIN,
                                onClick = {
                                    visitedTabs = visitedTabs + AppTab.BIN
                                    activeTab = AppTab.BIN
                                },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (binItems.isNotEmpty()) {
                                                Badge { Text(binItems.size.toString()) }
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Outlined.DeleteSweep, contentDescription = "Bin")
                                    }
                                },
                                label = { Text(AppTab.BIN.label) }
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        key(AppTab.HOME) {
                            TabHostBox(isActive = activeTab == AppTab.HOME) {
                                HomeScreen(
                                    settings = settings,
                                    waitingItems = waitingItems,
                                    binBytes = binBytes,
                                    permissionStatus = permissionStatus,
                                    onOpenPermissions = onOpenPermissions,
                                    onOpenBin = onOpenBin,
                                    onTestLiveOverlay = onTestLiveOverlay,
                                    onCancelScheduled = onCancelScheduled,
                                    onDeleteNow = onDeleteNow,
                                    onToggleDeletionMode = onToggleDeletionMode,
                                    onApplyPresetCount = onApplyPresetCount,
                                    onUpdatePreset = onUpdatePreset
                                )
                            }
                        }

                        if (AppTab.SWIPE in visitedTabs) {
                            key(AppTab.SWIPE) {
                                TabHostBox(isActive = activeTab == AppTab.SWIPE) {
                                    SwipeSortScreen(
                                        settings = settings,
                                        waitingIds = waitingIds,
                                        hasMediaPermission = permissionStatus.hasReadMediaPermission,
                                        isActiveTab = activeTab == AppTab.SWIPE
                                    )
                                }
                            }
                        }

                        if (AppTab.BIN in visitedTabs) {
                            key(AppTab.BIN) {
                                TabHostBox(isActive = activeTab == AppTab.BIN) {
                                    BinScreen(
                                        binItems = binItems,
                                        onRestore = onRestoreBin,
                                        onDeleteForever = onDeleteForeverBin,
                                        onEmptyBin = onEmptyBin
                                    )
                                }
                            }
                        }
                    }
                }

                if (showPermissions) {
                    PermissionsDialog(
                        status = permissionStatus,
                        onDismiss = { showPermissions = false },
                        onSelectFolder = { folderPickerLauncher.launch(null) },
                        onRequestBattery = {
                            runCatching {
                                startActivity(PermissionManager.batteryOptimizationIntent(context))
                            }.onFailure {
                                startActivity(PermissionManager.batterySettingsFallbackIntent())
                            }
                        },
                        onRequestOverlay = {
                            startActivity(PermissionManager.overlaySettingsIntent(context))
                        },
                        onRequestNotificationAccess = {
                            startActivity(PermissionManager.notificationAccessIntent())
                        },
                        onRequestReadMedia = {
                            runtimePermissionLauncher.launch(
                                PermissionManager.readMediaPermissionName()
                            )
                        },
                        onRequestPostNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                runtimePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TabHostBox(
    isActive: Boolean,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(if (isActive) 1f else 0f)
            .background(MaterialTheme.colorScheme.background)
            .graphicsLayer { alpha = if (isActive) 1f else 0f }
            .drawWithContent {
                if (isActive) drawContent()
            }
            .then(
                if (!isActive) {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        content()
    }
}
