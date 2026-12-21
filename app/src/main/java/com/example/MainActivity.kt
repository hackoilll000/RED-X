package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.StudioViewModel
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.AudioStudioScreen
import com.example.ui.screens.CameraRecordScreen
import com.example.ui.screens.DiagnosticsScreen
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LiveRecordingScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.PermissionSetupScreen
import com.example.ui.screens.PlayerScreen
import com.example.ui.screens.ProfilesScreen
import com.example.ui.screens.RecordingCompleteScreen
import com.example.ui.screens.RecoveryScreen
import com.example.ui.screens.ScreenSetupScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StorageScreen
import com.example.ui.theme.CaptureStudioTheme

private object Routes {
    const val ONBOARDING = "onboarding"
    const val PERMISSIONS = "permissions"
    const val HOME = "home"
    const val SCREEN_SETUP = "screen_setup"
    const val CAMERA = "camera"
    const val AUDIO = "audio"
    const val LIVE = "live"
    const val COMPLETE = "complete/{mediaId}"
    const val LIBRARY = "library"
    const val PLAYER = "player/{mediaId}"
    const val EDITOR = "editor/{mediaId}"
    const val STORAGE = "storage"
    const val PROFILES = "profiles"
    const val SETTINGS = "settings"
    const val DIAGNOSTICS = "diagnostics"
    const val RECOVERY = "recovery"
    const val ABOUT = "about"

    fun complete(mediaId: Long) = "complete/$mediaId"
    fun player(mediaId: Long) = "player/$mediaId"
    fun editor(mediaId: Long) = "editor/$mediaId"
}

private data class TopNavItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

class MainActivity : ComponentActivity() {
    private val openScreenSetupTrigger = androidx.compose.runtime.mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (intent?.getBooleanExtra(
                com.example.service.FloatingControlService.EXTRA_OPEN_SCREEN_SETUP,
                false,
            ) == true
        ) {
            openScreenSetupTrigger.value++
        }
        setContent {
            val vm: StudioViewModel = viewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()
            CaptureStudioTheme(themeMode = settings.themeMode) {
                CaptureStudioNavRoot(
                    vm = vm,
                    openScreenSetupTrigger = openScreenSetupTrigger.value,
                )
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(
                com.example.service.FloatingControlService.EXTRA_OPEN_SCREEN_SETUP,
                false,
            )
        ) {
            openScreenSetupTrigger.value++
        }
    }
}

@Composable
private fun CaptureStudioNavRoot(vm: StudioViewModel, openScreenSetupTrigger: Int = 0) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(openScreenSetupTrigger) {
        if (openScreenSetupTrigger > 0) {
            navController.navigate(Routes.SCREEN_SETUP) {
                launchSingleTop = true
            }
        }
    }

    val settings by vm.settings.collectAsStateWithLifecycle()
    val mediaItems by vm.mediaItems.collectAsStateWithLifecycle()
    val collections by vm.collections.collectAsStateWithLifecycle()
    val diagnostics by vm.diagnostics.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val recoverable by vm.recoverableSessions.collectAsStateWithLifecycle()
    val permissions by vm.permissions.collectAsStateWithLifecycle()
    val encoders by vm.encoders.collectAsStateWithLifecycle()
    val validation by vm.validationResult.collectAsStateWithLifecycle()
    val storageStats by vm.storageStats.collectAsStateWithLifecycle()
    val oemGuidance by vm.oemGuidance.collectAsStateWithLifecycle()
    val recommendedPreset by vm.recommendedPreset.collectAsStateWithLifecycle()
    val overlayRunning by vm.floatingOverlayRunning.collectAsStateWithLifecycle()
    val statusMsg by vm.statusMessage.collectAsStateWithLifecycle()

    val audioRecording by vm.audioRecording.collectAsStateWithLifecycle()
    val audioPaused by vm.audioPaused.collectAsStateWithLifecycle()
    val audioDurationMs by vm.audioDurationMs.collectAsStateWithLifecycle()
    val audioLevel by vm.audioLevel.collectAsStateWithLifecycle()
    val editState by vm.editState.collectAsStateWithLifecycle()

    LaunchedEffect(statusMsg) {
        statusMsg?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.clearStatusMessage()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val topTabs = remember {
        listOf(
            TopNavItem(Routes.HOME, "Record", Icons.Filled.Home, Icons.Outlined.Home),
            TopNavItem(Routes.LIBRARY, "Library", Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary),
            TopNavItem(Routes.DIAGNOSTICS, "Health", Icons.Filled.MedicalServices, Icons.Outlined.MedicalServices),
            TopNavItem(Routes.SETTINGS, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings),
        )
    }
    val showTopChrome = currentRoute in topTabs.map { it.route }

    val startDest = remember(settings.onboardingCompleted) {
        if (settings.onboardingCompleted) Routes.HOME else Routes.ONBOARDING
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showTopChrome && !isExpanded) {
                    NavigationBar(windowInsets = WindowInsets.navigationBars) {
                        topTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                if (showTopChrome && isExpanded) {
                    NavigationRail {
                        topTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = startDest,
                    modifier = Modifier.weight(1f).fillMaxSize(),
                ) {
                    composable(Routes.ONBOARDING) {
                        OnboardingScreen(
                            onContinue = {
                                vm.completeOnboarding()
                                navController.navigate(Routes.PERMISSIONS) {
                                    popUpTo(Routes.ONBOARDING) { inclusive = true }
                                }
                            },
                            onSetupPermissions = {
                                vm.completeOnboarding()
                                navController.navigate(Routes.PERMISSIONS) {
                                    popUpTo(Routes.ONBOARDING) { inclusive = true }
                                }
                            },
                        )
                    }

                    composable(Routes.PERMISSIONS) {
                        PermissionSetupScreen(
                            permissions = permissions,
                            onRefresh = vm::refreshPermissions,
                            onDone = {
                                navController.navigate(Routes.HOME) {
                                    popUpTo(Routes.HOME) { inclusive = true }
                                }
                            },
                        )
                    }

                    composable(Routes.HOME) {
                        HomeScreen(
                            settings = settings,
                            telemetry = telemetry,
                            storageStats = storageStats,
                            recentMedia = mediaItems,
                            recoverableSessions = recoverable,
                            onStartScreenRecord = {
                                if (!permissions.allRuntimeGranted) {
                                    navController.navigate(Routes.PERMISSIONS)
                                } else {
                                    navController.navigate(Routes.SCREEN_SETUP)
                                }
                            },
                            onOpenLiveControls = { navController.navigate(Routes.LIVE) },
                            onOpenCameraRecord = { navController.navigate(Routes.CAMERA) },
                            onOpenAudioStudio = { navController.navigate(Routes.AUDIO) },
                            onOpenLibrary = { navController.navigate(Routes.LIBRARY) },
                            onPlayMedia = { id -> navController.navigate(Routes.player(id)) },
                            onOpenStorage = { navController.navigate(Routes.STORAGE) },
                            onOpenProfiles = { navController.navigate(Routes.PROFILES) },
                            onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
                            onOpenRecovery = { navController.navigate(Routes.RECOVERY) },
                            onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                            onOpenAbout = { navController.navigate(Routes.ABOUT) },
                        )
                    }

                    composable(Routes.SCREEN_SETUP) {
                        ScreenSetupScreen(
                            settings = settings,
                            validation = validation,
                            storageStats = storageStats,
                            recommendedPreset = recommendedPreset,
                            onApplyRecommended = vm::applyRecommendedPreset,
                            onApplyProfile = vm::applyProfile,
                            onUpdateVideo = { w, h, fps, mbps, codec, lock ->
                                vm.updateVideo(w, h, fps, mbps, codec, orientationLock = lock)
                            },
                            onUpdateAudioSource = { src -> vm.updateAudio(source = src) },
                            onUpdateCountdown = { sec -> vm.updateGeneral(countdownSec = sec) },
                            onUpdateAfterStart = vm::updateAfterStart,
                            onUpdateQualityEnhancement = vm::updateQualityEnhancement,
                            onStartCapture = vm::launchScreenRecording,
                            onNavigateLive = {
                                navController.navigate(Routes.LIVE) {
                                    popUpTo(Routes.SCREEN_SETUP) { inclusive = true }
                                }
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.CAMERA) {
                        CameraRecordScreen(
                            recordingsDir = vm.app.storageManager.recordingsDir,
                            onRecordingSaved = { file, title ->
                                vm.registerCameraRecording(file, title) { savedId ->
                                    if (savedId != null) {
                                        navController.navigate(Routes.complete(savedId)) {
                                            popUpTo(Routes.CAMERA) { inclusive = true }
                                        }
                                    }
                                }
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.AUDIO) {
                        AudioStudioScreen(
                            settings = settings,
                            isRecording = audioRecording,
                            isPaused = audioPaused,
                            durationMs = audioDurationMs,
                            level = audioLevel,
                            onUpdateAudio = { sr, ch, kbps -> vm.updateAudio(sampleRateHz = sr, channels = ch, bitrateKbps = kbps) },
                            onStart = vm::startAudioRecording,
                            onTogglePause = vm::togglePauseAudioRecording,
                            onStop = vm::stopAudioRecording,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.LIVE) {
                        LiveRecordingScreen(
                            telemetry = telemetry,
                            onPause = vm::pauseScreenRecording,
                            onResume = vm::resumeScreenRecording,
                            onStop = vm::stopScreenRecording,
                            onScreenshot = vm::screenshotScreenRecording,
                            onCompleted = { id ->
                                navController.navigate(Routes.complete(id ?: -1L)) {
                                    popUpTo(Routes.LIVE) { inclusive = true }
                                }
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(
                        route = Routes.COMPLETE,
                        arguments = listOf(navArgument("mediaId") { type = NavType.LongType }),
                    ) { backStack ->
                        val mediaId = backStack.arguments?.getLong("mediaId") ?: -1L
                        val item = mediaItems.firstOrNull { it.id == mediaId }
                        RecordingCompleteScreen(
                            mediaItem = item,
                            qualitySummary = telemetry.lastQualitySummary,
                            errorMessage = telemetry.lastErrorMessage,
                            onPlay = { id -> navController.navigate(Routes.player(id)) },
                            onEdit = { id -> navController.navigate(Routes.editor(id)) },
                            onExport = vm::exportToGallery,
                            onDone = {
                                vm.resetRecordingState()
                                navController.navigate(Routes.HOME) {
                                    popUpTo(Routes.HOME) { inclusive = true }
                                }
                            },
                        )
                    }

                    composable(Routes.LIBRARY) {
                        LibraryScreen(
                            mediaItems = mediaItems,
                            collections = collections,
                            onPlay = { id -> navController.navigate(Routes.player(id)) },
                            onEdit = { id -> navController.navigate(Routes.editor(id)) },
                            onRename = vm::renameMedia,
                            onToggleFavorite = vm::toggleFavorite,
                            onMoveToFolder = vm::moveToFolder,
                            onCreateCollection = vm::createCollection,
                            onExport = vm::exportToGallery,
                            onDelete = vm::deleteMediaSafely,
                        )
                    }

                    composable(
                        route = Routes.PLAYER,
                        arguments = listOf(navArgument("mediaId") { type = NavType.LongType }),
                    ) { backStack ->
                        val mediaId = backStack.arguments?.getLong("mediaId") ?: -1L
                        val item = mediaItems.firstOrNull { it.id == mediaId }
                        PlayerScreen(
                            item = item,
                            onEdit = { id -> navController.navigate(Routes.editor(id)) },
                            onExport = vm::exportToGallery,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(
                        route = Routes.EDITOR,
                        arguments = listOf(navArgument("mediaId") { type = NavType.LongType }),
                    ) { backStack ->
                        val mediaId = backStack.arguments?.getLong("mediaId") ?: -1L
                        val item = mediaItems.firstOrNull { it.id == mediaId }
                        EditorScreen(
                            sourceItem = item,
                            allVideoItems = mediaItems,
                            storageManager = vm.app.storageManager,
                            exportState = editState,
                            onExport = vm::runVideoExport,
                            onCancel = vm::cancelVideoExport,
                            onResetState = vm::resetEditState,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.STORAGE) {
                        StorageScreen(
                            settings = settings,
                            stats = storageStats,
                            onRefresh = vm::refreshStorageStats,
                            onUpdateStorageMode = { m -> vm.updateStorage(mode = m) },
                            onUpdateSegmentDuration = { sec -> vm.updateStorage(segmentDurationSec = sec) },
                            onUpdateSafetyThreshold = { mb -> vm.updateStorage(minFreeSpaceMb = mb) },
                            onCleanTemp = vm::cleanTempFiles,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.PROFILES) {
                        ProfilesScreen(
                            activeProfile = settings.profileId,
                            encoders = encoders,
                            onApplyProfile = vm::applyProfile,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            settings = settings,
                            oemGuidance = oemGuidance,
                            overlayRunning = overlayRunning,
                            onToggleOverlayNow = vm::toggleFloatingOverlay,
                            onUpdateGeneral = vm::updateGeneral,
                            onUpdateHardwareEncoder = { hw -> vm.updateVideo(preferHardwareEncoder = hw) },
                            onUpdateKeyframe = { k -> vm.updateVideo(keyframeIntervalSec = k) },
                            onUpdateCameraFeatures = vm::updateCameraFeatures,
                            onUpdateAfterStart = vm::updateAfterStart,
                            onUpdateQualityEnhancement = vm::updateQualityEnhancement,
                            onOpenPermissions = { navController.navigate(Routes.PERMISSIONS) },
                            onOpenAbout = { navController.navigate(Routes.ABOUT) },
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.DIAGNOSTICS) {
                        DiagnosticsScreen(
                            telemetry = telemetry,
                            encoders = encoders,
                            events = diagnostics,
                            onRefreshEncoders = vm::refreshEncoders,
                            onExportReport = vm::exportDiagnosticReport,
                            onClearEvents = vm::clearDiagnostics,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.RECOVERY) {
                        RecoveryScreen(
                            sessions = recoverable,
                            onScan = vm::scanRecovery,
                            onRecover = vm::recoverSession,
                            onDiscard = vm::discardRecovery,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(Routes.ABOUT) {
                        AboutScreen(onBack = { navController.popBackStack() })
                    }
                }
            }
        }
    }
}
