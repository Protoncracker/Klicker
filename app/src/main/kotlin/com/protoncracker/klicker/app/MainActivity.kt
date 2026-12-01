package com.protoncracker.klicker.app

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.ui.AppDestination
import com.protoncracker.klicker.app.ui.AuthorsScreen
import com.protoncracker.klicker.app.ui.BackendScreen
import com.protoncracker.klicker.app.ui.CosmeticsScreen
import com.protoncracker.klicker.app.ui.DiagnosticsScreen
import com.protoncracker.klicker.app.ui.DraftRunConfigState
import com.protoncracker.klicker.app.ui.HarnessScreen
import com.protoncracker.klicker.app.ui.HumanizerScreen
import com.protoncracker.klicker.app.ui.KlickerDestructiveOutlinedButton
import com.protoncracker.klicker.app.ui.KlickerIcon
import com.protoncracker.klicker.app.ui.KlickerIconKind
import com.protoncracker.klicker.app.ui.KlickerTopBar
import com.protoncracker.klicker.app.ui.ModeConfigScreen
import com.protoncracker.klicker.app.ui.OnboardingScreen
import com.protoncracker.klicker.app.ui.PathPickerScreen
import com.protoncracker.klicker.app.ui.PointPickerScreen
import com.protoncracker.klicker.app.ui.ProfilesScreen
import com.protoncracker.klicker.app.ui.RecorderScreen
import com.protoncracker.klicker.app.ui.RegionPickerScreen
import com.protoncracker.klicker.app.ui.ResilienceScreen
import com.protoncracker.klicker.app.ui.RunControlBar
import com.protoncracker.klicker.app.ui.SectionCard
import com.protoncracker.klicker.app.ui.SettingsScreen
import com.protoncracker.klicker.app.ui.backendNameResIds
import com.protoncracker.klicker.app.ui.currentScreen
import com.protoncracker.klicker.app.ui.destinationTitleResIds
import com.protoncracker.klicker.app.ui.formatMcError
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTheme
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.charset.StandardCharsets

private const val METRICS_POLL_MS: Long = 200L
private const val CUE_MAX_RATE_CPS: Double = 20.0
private const val BUNDLE_DEFAULT_FILENAME: String = "klicker-bundle.klck"
private const val DIAGNOSTICS_DEFAULT_FILENAME: String = "klicker-diagnostics.txt"

/** Single Compose activity hosting all 14 screens, edge-to-edge insets, SAF launchers, and cues. */
public class MainActivity : ComponentActivity() {
    private var bundleStatusState = mutableStateOf<String?>(null)
    private var diagnosticsStatusState = mutableStateOf<String?>(null)

    private lateinit var exportBundleLauncher: ActivityResultLauncher<String>
    private lateinit var importBundleLauncher: ActivityResultLauncher<Array<String>>
    private lateinit var exportDiagnosticsLauncher: ActivityResultLauncher<String>
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>

    override fun attachBaseContext(newBase: Context) {
        val app = KlickerApp.fromOrNull(newBase)
        val wrapped = if (app != null) {
            val tag = app.wiring.localeController.currentTagFlow.value
            app.wiring.localeController.wrapContext(newBase, tag)
        } else {
            newBase
        }
        super.attachBaseContext(wrapped)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val wiring = KlickerApp.from(this).wiring

        exportBundleLauncher = registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream"),
        ) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            val profilesCount = wiring.profilesFlow.value.size
            val macrosCount = wiring.macrosFlow.value.size
            when (val res = wiring.exportBundleToUri(this, uri)) {
                is Result.Ok -> bundleStatusState.value =
                    getString(R.string.profiles_bundle_exported_fmt, profilesCount, macrosCount)
                is Result.Err -> bundleStatusState.value = formatMcError(this, res.error)
            }
        }

        importBundleLauncher = registerForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            when (val res = wiring.importBundleFromUri(this, uri)) {
                is Result.Ok -> bundleStatusState.value = getString(
                    R.string.profiles_bundle_imported_fmt,
                    res.value.profiles.size,
                    res.value.macros.size,
                )
                is Result.Err -> bundleStatusState.value = formatMcError(this, res.error)
            }
        }

        exportDiagnosticsLauncher = registerForActivityResult(
            ActivityResultContracts.CreateDocument("text/plain"),
        ) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            val text = wiring.eventRing.exportText()
            try {
                val stream = contentResolver.openOutputStream(uri)
                if (stream == null) {
                    diagnosticsStatusState.value =
                        getString(R.string.err_store_io_fmt, DIAGNOSTICS_DEFAULT_FILENAME, "open")
                    return@registerForActivityResult
                }
                stream.use { out ->
                    out.write(text.toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                }
                diagnosticsStatusState.value = getString(R.string.diagnostics_exported_msg)
            } catch (_: IOException) {
                diagnosticsStatusState.value =
                    getString(R.string.err_store_io_fmt, DIAGNOSTICS_DEFAULT_FILENAME, "write")
            } catch (_: SecurityException) {
                diagnosticsStatusState.value =
                    getString(R.string.err_store_io_fmt, DIAGNOSTICS_DEFAULT_FILENAME, "permission")
            }
        }

        notificationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted: Boolean ->
            wiring.permissions.onNotificationPermissionResult(granted)
        }

        setContent {
            val activeTheme by wiring.cosmetics.activeThemeFlow.collectAsState()
            val uiPrefs by wiring.uiPreferencesStore.prefsFlow.collectAsState()
            KlickerTheme(
                themeMode = uiPrefs.themeMode,
                accentPaletteId = activeTheme.palette.id,
            ) {
                KlickerRootShell(
                    wiring = wiring,
                    bundleMessage = bundleStatusState.value,
                    diagnosticsMessage = diagnosticsStatusState.value,
                    onExportBundle = { exportBundleLauncher.launch(BUNDLE_DEFAULT_FILENAME) },
                    onImportBundle = { importBundleLauncher.launch(arrayOf("*/*")) },
                    onExportDiagnostics = { exportDiagnosticsLauncher.launch(DIAGNOSTICS_DEFAULT_FILENAME) },
                    onRequestNotifications = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val wiring = KlickerApp.from(this).wiring
        wiring.permissions.refresh()
        wiring.grantWatcher.pollNow()
        if (wiring.runController.snapshotFlow.value.state != RunState.Running) {
            wiring.reprobeBackendsAsync()
        }
        if (Build.VERSION.SDK_INT >= 33 && wiring.permissions.shouldRequestNotificationPermission()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

private const val NAV_FADE_OUT_MS: Int = 90
private const val NAV_FADE_IN_MS: Int = 210
private const val UNDO_SNACKBAR_TIMEOUT_MS: Long = 10_000L

private val themeModeLabelResIds: IntArray = intArrayOf(
    R.string.theme_mode_system,
    R.string.theme_mode_dark,
    R.string.theme_mode_dim,
    R.string.theme_mode_light,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KlickerRootShell(
    wiring: Wiring,
    bundleMessage: String?,
    diagnosticsMessage: String?,
    onExportBundle: () -> Unit,
    onImportBundle: () -> Unit,
    onExportDiagnostics: () -> Unit,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val screen = currentScreen(context)
    val colors = KlickerThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = KlickerThemeTokens.reducedMotion

    val settings by wiring.settingsFlow.collectAsState()
    val uiPrefs by wiring.uiPreferencesStore.prefsFlow.collectAsState()
    val profiles by wiring.profilesFlow.collectAsState()
    val macros by wiring.macrosFlow.collectAsState()
    val selectionResult by wiring.backendSelectionFlow.collectAsState()
    val snapshot by wiring.runController.snapshotFlow.collectAsState()
    val uncleanShutdown by wiring.uncleanShutdownFlow.collectAsState()
    val harnessCount by wiring.harnessCountFlow.collectAsState()
    val harnessRateCps by wiring.harnessRateCpsFlow.collectAsState()
    val overlayShowing by wiring.overlayController.isShowingFlow.collectAsState()
    val previewShowing by wiring.overlayController.isPreviewShowingFlow.collectAsState()

    val selection = (selectionResult as? Result.Ok)?.value
    val draft = remember { DraftRunConfigState(screen) }
    var destination by remember(settings.firstRunComplete) {
        mutableStateOf(
            if (settings.firstRunComplete) AppDestination.Harness else AppDestination.Onboarding,
        )
    }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoLabel = stringResource(R.string.action_undo)
    val profileDeletedMessage = stringResource(R.string.snackbar_profile_deleted)
    val macroDeletedMessage = stringResource(R.string.snackbar_macro_deleted)

    val showUndoSnackbar: (String, () -> Unit) -> Unit = { message, undoRestore ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val dismissJob = launch {
                delay(UNDO_SNACKBAR_TIMEOUT_MS)
                snackbarHostState.currentSnackbarData?.dismiss()
            }
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = undoLabel,
                duration = SnackbarDuration.Indefinite,
            )
            dismissJob.cancel()
            if (result == SnackbarResult.ActionPerformed) {
                undoRestore()
            }
        }
    }

    // Keep OverlayController and RunController pulseRing synced with persisted UI preferences
    LaunchedEffect(uiPrefs.visualCueEnabled, uiPrefs.themeMode) {
        wiring.runController.pulseRing.enabled = uiPrefs.visualCueEnabled
        wiring.overlayController.setVisualCueEnabled(uiPrefs.visualCueEnabled)
        wiring.overlayController.setThemeMode(uiPrefs.themeMode)
    }

    // Keep DraftRunConfigState in sync when the user drags targets or edits intervals on the floating overlay
    LaunchedEffect(Unit) {
        wiring.overlayController.armedConfigFlow.collect { armedConfig ->
            if (armedConfig != null) {
                draft.syncFromConfig(armedConfig, screen)
            }
        }
    }

    // Poll telemetry while running so contact count & CPS stay current without dispatching on UI thread
    LaunchedEffect(snapshot.state) {
        while (snapshot.state == RunState.Running) {
            wiring.runController.refreshMetrics()
            delay(METRICS_POLL_MS)
        }
    }

    // Opt-in local dispatch cues, automatically suppressed above 20 CPS
    LaunchedEffect(snapshot.contactCount, uiPrefs.visualCueEnabled, uiPrefs.hapticCueEnabled) {
        if (snapshot.state == RunState.Running &&
            snapshot.contactCount > 0L &&
            snapshot.measuredCps <= CUE_MAX_RATE_CPS
        ) {
            if (uiPrefs.visualCueEnabled) {
                wiring.overlayController.triggerDispatchCue(snapshot.measuredCps)
            }
            if (uiPrefs.hapticCueEnabled) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    val isFullScreenPicker = destination == AppDestination.PointPicker ||
        destination == AppDestination.RegionPicker ||
        destination == AppDestination.PathPicker

    val isImeVisible = WindowInsets.isImeVisible
    val showRunControlBar = !isFullScreenPicker && snapshot.state != RunState.Idle

    val workspaceDestinations = remember {
        listOf(
            AppDestination.Harness to KlickerIconKind.Harness,
            AppDestination.Modes to KlickerIconKind.Modes,
            AppDestination.Profiles to KlickerIconKind.Profiles,
            AppDestination.Recorder to KlickerIconKind.Recorder,
        )
    }
    val toolDestinations = remember {
        listOf(
            AppDestination.Humanizer to KlickerIconKind.Humanizer,
            AppDestination.Backends to KlickerIconKind.Backends,
            AppDestination.Resilience to KlickerIconKind.Resilience,
            AppDestination.Diagnostics to KlickerIconKind.Diagnostics,
            AppDestination.Cosmetics to KlickerIconKind.Cosmetics,
            AppDestination.Settings to KlickerIconKind.Settings,
            AppDestination.Onboarding to KlickerIconKind.Onboarding,
            AppDestination.Authors to KlickerIconKind.Authors,
        )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isFullScreenPicker,
        drawerContent = {
            ModalDrawerSheet(
                windowInsets = WindowInsets.safeDrawing,
                modifier = Modifier.navigationBarsPadding(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceSm),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = Dimens.SpaceXs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_klicker_mark),
                            contentDescription = null,
                            modifier = Modifier.size(Dimens.SpaceXl),
                        )
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }

                    HorizontalDivider(color = scheme.outlineVariant)

                    Text(
                        text = stringResource(R.string.drawer_section_workspace),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Dimens.SpaceXs, start = Dimens.SpaceXs),
                    )
                    workspaceDestinations.forEach { (dest, iconKind) ->
                        val title = stringResource(destinationTitleResIds[dest.ordinal])
                        NavigationDrawerItem(
                            selected = destination == dest,
                            onClick = {
                                destination = dest
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.height(44.dp),
                            icon = {
                                KlickerIcon(
                                    kind = iconKind,
                                    tint = if (destination == dest) scheme.primary else scheme.onSurfaceVariant,
                                    contentDescription = stringResource(R.string.cd_nav_icon, title),
                                )
                            },
                            label = {
                                Text(
                                    text = title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }

                    HorizontalDivider(color = scheme.outlineVariant)

                    Text(
                        text = stringResource(R.string.drawer_section_tools),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Dimens.SpaceXs, start = Dimens.SpaceXs),
                    )
                    toolDestinations.forEach { (dest, iconKind) ->
                        val title = stringResource(destinationTitleResIds[dest.ordinal])
                        NavigationDrawerItem(
                            selected = destination == dest,
                            onClick = {
                                destination = dest
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.height(44.dp),
                            icon = {
                                KlickerIcon(
                                    kind = iconKind,
                                    tint = if (destination == dest) scheme.primary else scheme.onSurfaceVariant,
                                    contentDescription = stringResource(R.string.cd_nav_icon, title),
                                )
                            },
                            label = {
                                Text(
                                    text = title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }

                    HorizontalDivider(color = scheme.outlineVariant)

                    Text(
                        text = stringResource(R.string.drawer_theme_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Dimens.SpaceXs, start = Dimens.SpaceXs),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            val selected = uiPrefs.themeMode == mode
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = Dimens.MinTouchTarget)
                                    .selectable(
                                        selected = selected,
                                        role = Role.RadioButton,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            wiring.uiPreferencesStore.setThemeMode(mode)
                                        },
                                    ),
                                shape = Dimens.ShapeSm,
                                color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    width = Dimens.StrokeThin,
                                    color = if (selected) scheme.primary else scheme.outlineVariant,
                                ),
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = Dimens.SpaceXxs, vertical = Dimens.SpaceXs),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(themeModeLabelResIds[mode.ordinal]),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                if (!isFullScreenPicker) {
                    val activeBackendId = (selection?.backend?.id as? Result.Ok)?.value
                    val backendBadgeText = activeBackendId?.let {
                        stringResource(backendNameResIds[it.ordinal])
                    } ?: stringResource(R.string.backend_state_unavailable)
                    KlickerTopBar(
                        title = stringResource(destinationTitleResIds[destination.ordinal]),
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onCycleTheme = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            wiring.uiPreferencesStore.cycleThemeMode()
                        },
                        badgeText = backendBadgeText,
                        badgeContainerColor = if (selection != null) colors.readyContainer else colors.warningContainer,
                        badgeContentColor = if (selection != null) colors.onReadyContainer else colors.onWarningContainer,
                        onBadgeClick = { destination = AppDestination.Backends },
                    )
                }
            },
            bottomBar = {
                if (!isFullScreenPicker && !isImeVisible) {
                    KlickerBottomNav(
                        current = destination,
                        onSelect = { destination = it },
                    )
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
            ) {
                if (!isFullScreenPicker && uncleanShutdown != null) {
                    UncleanShutdownBanner(
                        profileId = uncleanShutdown!!.profileId,
                        onDismiss = { wiring.dismissUncleanShutdown() },
                        modifier = Modifier.padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
                    )
                }

                if (showRunControlBar) {
                    RunControlBar(
                        snapshot = snapshot,
                        selection = selection,
                        draft = draft,
                        backendPreference = settings.preferredBackend,
                        screen = screen,
                        runController = wiring.runController,
                        onDismissSession = { wiring.overlayController.dismissSession() },
                        modifier = Modifier.padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
                    )
                }

                AnimatedContent(
                    targetState = destination,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        if (reducedMotion) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(tween(durationMillis = NAV_FADE_IN_MS, delayMillis = NAV_FADE_OUT_MS)) togetherWith
                                fadeOut(tween(durationMillis = NAV_FADE_OUT_MS))
                        }
                    },
                    label = "root_destination_transition",
                ) { activeDestination ->
                    when (activeDestination) {
                        AppDestination.Harness -> HarnessScreen(
                            wiring = wiring,
                            draft = draft,
                            selection = selection,
                            backendPreference = settings.preferredBackend,
                            screen = screen,
                            harnessCount = harnessCount,
                            harnessRateCps = harnessRateCps,
                            overlayShowing = overlayShowing,
                            onOpenOnboarding = { destination = AppDestination.Onboarding },
                            onOpenModes = { destination = AppDestination.Modes },
                            onOpenProfiles = { destination = AppDestination.Profiles },
                            onOpenRecorder = { destination = AppDestination.Recorder },
                            onOpenCosmetics = { destination = AppDestination.Cosmetics },
                        )
                        AppDestination.Onboarding -> OnboardingScreen(
                            wiring = wiring,
                            settings = settings,
                            draft = draft,
                            selection = selection,
                            screen = screen,
                            onCompleteToHarness = { destination = AppDestination.Harness },
                        )
                        AppDestination.Modes -> ModeConfigScreen(
                            wiring = wiring,
                            draft = draft,
                            selection = selection,
                            macros = macros,
                            backendPreference = settings.preferredBackend,
                            screen = screen,
                            previewShowing = previewShowing,
                            onPickPoints = { destination = AppDestination.PointPicker },
                            onPickRegion = { destination = AppDestination.RegionPicker },
                            onPickPath = { destination = AppDestination.PathPicker },
                            onSaveAsProfile = { destination = AppDestination.Profiles },
                        )
                        AppDestination.Humanizer -> HumanizerScreen(
                            wiring = wiring,
                            draft = draft,
                            settings = settings,
                            selection = selection,
                        )
                        AppDestination.Backends -> BackendScreen(
                            wiring = wiring,
                            settings = settings,
                            selection = selection,
                            selectionTick = selectionResult,
                        )
                        AppDestination.Profiles -> ProfilesScreen(
                            wiring = wiring,
                            draft = draft,
                            profiles = profiles,
                            selection = selection,
                            backendPreference = settings.preferredBackend,
                            screen = screen,
                            bundleMessage = bundleMessage,
                            onExportBundle = onExportBundle,
                            onImportBundle = onImportBundle,
                            onLoadedToModes = { destination = AppDestination.Modes },
                            onProfileDeleted = { _, undoRestore ->
                                showUndoSnackbar(profileDeletedMessage, undoRestore)
                            },
                        )
                        AppDestination.Recorder -> RecorderScreen(
                            wiring = wiring,
                            draft = draft,
                            macros = macros,
                            onLoadInReplay = { destination = AppDestination.Modes },
                            onMacroDeleted = { _, undoRestore ->
                                showUndoSnackbar(macroDeletedMessage, undoRestore)
                            },
                        )
                        AppDestination.Cosmetics -> CosmeticsScreen(wiring = wiring)
                        AppDestination.Settings -> SettingsScreen(
                            wiring = wiring,
                            settings = settings,
                            overlayShowing = overlayShowing,
                            visualCueEnabled = uiPrefs.visualCueEnabled,
                            hapticCueEnabled = uiPrefs.hapticCueEnabled,
                            onVisualCueChanged = { wiring.uiPreferencesStore.setVisualCueEnabled(it) },
                            onHapticCueChanged = { wiring.uiPreferencesStore.setHapticCueEnabled(it) },
                            onOpenHumanizer = { destination = AppDestination.Humanizer },
                            themeMode = uiPrefs.themeMode,
                            onThemeModeChange = { wiring.uiPreferencesStore.setThemeMode(it) },
                            panicKeys = uiPrefs.panicKeys,
                            onPanicKeysChanged = { wiring.uiPreferencesStore.setPanicKeys(it) },
                        )
                        AppDestination.Diagnostics -> DiagnosticsScreen(
                            wiring = wiring,
                            uncleanShutdown = uncleanShutdown,
                            exportStatusMessage = diagnosticsMessage,
                            onExportDiagnostics = onExportDiagnostics,
                        )
                        AppDestination.Resilience -> ResilienceScreen(
                            wiring = wiring,
                            settings = settings,
                            onRequestNotifications = onRequestNotifications,
                        )
                        AppDestination.PointPicker -> PointPickerScreen(
                            draft = draft,
                            capabilities = selection?.capabilities,
                            screen = screen,
                            onDone = { destination = AppDestination.Modes },
                        )
                        AppDestination.RegionPicker -> RegionPickerScreen(
                            draft = draft,
                            screen = screen,
                            onDone = { destination = AppDestination.Modes },
                        )
                        AppDestination.PathPicker -> PathPickerScreen(
                            draft = draft,
                            screen = screen,
                            onDone = { destination = AppDestination.Modes },
                        )
                        AppDestination.Authors -> AuthorsScreen()
                    }
                }
            }
        }
    }
}

@Composable
private fun UncleanShutdownBanner(
    profileId: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KlickerThemeTokens.colors
    SectionCard(modifier = modifier) {
        Text(
            text = stringResource(R.string.status_unclean_shutdown_title),
            style = MaterialTheme.typography.titleSmall,
            color = colors.warning,
        )
        Text(
            text = stringResource(
                R.string.status_unclean_shutdown_body_fmt,
                profileId ?: stringResource(R.string.status_unclean_shutdown_unknown),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        KlickerDestructiveOutlinedButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text = stringResource(R.string.action_dismiss))
        }
    }
}

@Composable
private fun KlickerBottomNav(
    current: AppDestination,
    onSelect: (AppDestination) -> Unit,
) {
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val compactLabels = config.screenWidthDp <= 380 || density.fontScale >= 1.15f
    val labelStyle = MaterialTheme.typography.labelMedium.let { base ->
        if (compactLabels) {
            base.copy(fontSize = (11f / density.fontScale * density.fontScale.coerceAtMost(1.10f)).sp)
        } else {
            base
        }
    }
    val primaryItems = remember {
        listOf(
            AppDestination.Harness to KlickerIconKind.Harness,
            AppDestination.Modes to KlickerIconKind.Modes,
            AppDestination.Profiles to KlickerIconKind.Profiles,
            AppDestination.Recorder to KlickerIconKind.Recorder,
        )
    }
    NavigationBar {
        primaryItems.forEach { (dest, iconKind) ->
            val label = stringResource(destinationTitleResIds[dest.ordinal])
            NavigationBarItem(
                selected = current == dest,
                onClick = { onSelect(dest) },
                icon = {
                    KlickerIcon(
                        kind = iconKind,
                        tint = androidx.compose.material3.LocalContentColor.current,
                        contentDescription = stringResource(R.string.cd_nav_icon, label),
                    )
                },
                label = {
                    Text(
                        text = label,
                        style = labelStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}
