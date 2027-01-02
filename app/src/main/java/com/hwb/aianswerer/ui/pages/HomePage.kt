package com.hwb.aianswerer.ui.pages

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.R
import com.hwb.aianswerer.ScreenReaderService
import com.hwb.aianswerer.api.diagnostics.AvailabilityCheckCoordinator
import com.hwb.aianswerer.api.diagnostics.AvailabilityRemediation
import com.hwb.aianswerer.api.diagnostics.AvailabilitySnapshotCollector
import com.hwb.aianswerer.api.diagnostics.StealthProtectionAvailabilityChecker
import com.hwb.aianswerer.api.search.WebSearchSelection
import com.hwb.aianswerer.bank.BankRepository
import com.hwb.aianswerer.capture.root.RootCaptureAccess
import com.hwb.aianswerer.capture.shizuku.ShizukuManager
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.overlay.StealthProbeChannel
import com.hwb.aianswerer.overlay.StealthSelfTestCache
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.providers.ProviderConfigResolver
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.HomeBrandTitle
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.dialogs.StealthSelfTestDialog
import com.hwb.aianswerer.ui.dialogs.StealthSelfTestRequest
import com.hwb.aianswerer.ui.navigation.AppTab
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.CollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.LocalTabPageVisible
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.pages.home.HomeAvailabilityCheckCard
import com.hwb.aianswerer.ui.pages.home.HomeCaptureStepCard
import com.hwb.aianswerer.ui.pages.home.HomeExtensionsStepCard
import com.hwb.aianswerer.ui.pages.home.HomeHeroCard
import com.hwb.aianswerer.ui.pages.home.HomeModelStepCard
import com.hwb.aianswerer.ui.pages.home.HomePermissionCard
import com.hwb.aianswerer.ui.pages.home.HomePickerSheets
import com.hwb.aianswerer.ui.pages.home.HomeSheet
import com.hwb.aianswerer.ui.pages.home.ModelChoiceItem
import com.hwb.aianswerer.ui.pages.home.handleReadinessItemAction
import com.hwb.aianswerer.ui.pages.home.notifyFloatingSettings
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =============================================================================
// Previews
// =============================================================================
@Preview(showSystemUi = true, showBackground = true, name = "首页 v1.9 — Light")
@Composable private fun HomeLightPreview() = Themed(LH) { t -> HomePage(t, {}) }

@Preview(showSystemUi = true, showBackground = true, name = "首页 v1.9 — Dark")
@Composable private fun HomeDarkPreview() = Themed(DH) { t -> HomePage(t, {}) }

// =============================================================================
// Home Page (v1.9 Pipeline Coordinator — Cross-Card State Only)
// =============================================================================
@Composable
internal fun HomePage(
    t: Th,
    onStartClick: () -> Unit,
    isAnswerModeActive: Boolean = false,
    onStopClick: () -> Unit = {},
    onNavigateTab: (AppTab) -> Unit = {},
    bottomInset: Dp = 0.dp,
    modeSyncVersion: Int = 0,
    onLeaveRootMode: () -> Unit = {},
    onRequestStealthMediaProjection: ((Int, Intent?) -> Unit) -> Unit = { cb -> cb(Activity.RESULT_CANCELED, null) }
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val pageActive = LocalTabPageActive.current
    val pageVisible = LocalTabPageVisible.current
    val handledRevision = remember {
        mutableIntStateOf(Snapshot.withoutReadObservation { ConfigRevision.current })
    }
    var permissionExpandSignal by remember { mutableIntStateOf(0) }
    val checkScope = rememberCoroutineScope()
    var availabilityTesting by remember { mutableStateOf(false) }
    var checkedAvailability by remember { mutableStateOf<CheckedHomeAvailability?>(null) }
    var activeStealthTestRequest by remember { mutableStateOf<StealthSelfTestRequest?>(null) }

    val scrollState = rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(scrollState, estimatedLargeTitleHeight = 56.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 4.dp

    // ── Live system & permission status ──
    var storageSyncVersion by remember { mutableIntStateOf(0) }
    var externalSyncVersion by remember { mutableIntStateOf(0) }
    var overlayGranted by remember {
        mutableStateOf(if (isPreview) true else runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false))
    }
    var accessibilityGranted by remember {
        mutableStateOf(if (isPreview) true else runCatching { ScreenReaderService.isAccessibilityServiceEnabled(context) }.getOrDefault(false))
    }
    val notificationsRequired = !isPreview && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    var notificationsGranted by remember {
        mutableStateOf(
            if (!notificationsRequired) true
            else ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var recordAudioPermissionGranted by remember {
        mutableStateOf(
            isPreview || ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val shizukuStatus by if (isPreview) {
        remember { mutableStateOf(ShizukuStatus.READY) }
    } else {
        ShizukuManager.status.collectAsState()
    }

    // ── Cross-card pipeline state (Hero + Readiness + Step headers + Pickers) ──
    var channel by remember { mutableStateOf(if (isPreview) CaptureChannel.SHIZUKU else AppConfig.getCaptureChannel()) }
    val shizukuMode = channel == CaptureChannel.SHIZUKU
    val rootMode = channel == CaptureChannel.ROOT
    var accessibilityMode by remember { mutableStateOf(if (isPreview) false else AppConfig.isAccessibilityCaptureMode()) }
    var visionEnabled by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionEnabled()) }
    var visionRequested by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionRequested()) }
    var shizukuForceVision by remember { mutableStateOf(if (isPreview) false else AppConfig.isShizukuForceVisionEnabled()) }
    var llmRoute by remember { mutableStateOf(if (isPreview) null else AppConfig.resolveLlmRoute()) }
    var vlmRoute by remember { mutableStateOf(if (isPreview) null else AppConfig.resolveVlmRoute()) }
    var sameRuntimeModel by remember { mutableStateOf(isPreview || AppConfig.isVlmSameAsLlm()) }
    var searchGlobalEnabled by remember { mutableStateOf(if (isPreview) true else WebSearchStorage.isSearchEnabled()) }
    var selectedSearchName by remember { mutableStateOf(if (isPreview) "Tavily" else AppConfig.getWebSearchProvider()) }
    var bankMode by remember { mutableStateOf(if (isPreview) BankMode.DISABLED else BankConfig.getMode()) }
    var bankHasEnabled by remember { mutableStateOf(false) }
    var bankOfflineReady by remember { mutableStateOf(false) }
    var bankReadinessGen by remember { mutableIntStateOf(0) }
    var activeSheet by remember { mutableStateOf<HomeSheet?>(null) }

    fun refreshBankReadinessAsync() {
        if (isPreview) return
        val gen = ++bankReadinessGen
        val currentMode = BankConfig.getMode()
        bankMode = currentMode
        checkScope.launch {
            val hasEnabled = withContext(Dispatchers.IO) {
                BankRepository.hasEnabledQuestionsSafe()
            }
            if (gen != bankReadinessGen) return@launch
            bankHasEnabled = hasEnabled
            bankOfflineReady = bankMode == BankMode.OFFLINE_ONLY && hasEnabled
        }
    }

    LaunchedEffect(isPreview) {
        if (!isPreview) refreshBankReadinessAsync()
    }

    fun refreshModelRoutes() {
        if (isPreview) return
        llmRoute = AppConfig.resolveLlmRoute()
        vlmRoute = AppConfig.resolveVlmRoute()
        visionEnabled = AppConfig.isVisionEnabled()
        visionRequested = AppConfig.isVisionRequested()
        sameRuntimeModel = AppConfig.isVlmSameAsLlm()
    }

    fun writeConfig(notifyOverlay: Boolean = false, block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
        if (notifyOverlay) notifyFloatingSettings(context)
    }

    fun refreshExternalSnapshots() {
        if (isPreview) return
        val revision = ConfigRevision.current
        overlayGranted = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        accessibilityGranted = runCatching { ScreenReaderService.isAccessibilityServiceEnabled(context) }.getOrDefault(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationsGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        recordAudioPermissionGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        ShizukuManager.refreshStatus(context)
        channel = AppConfig.getCaptureChannel()
        accessibilityMode = AppConfig.isAccessibilityCaptureMode()
        refreshModelRoutes()
        shizukuForceVision = AppConfig.isShizukuForceVisionEnabled()
        searchGlobalEnabled = WebSearchStorage.isSearchEnabled()
        selectedSearchName = AppConfig.getWebSearchProvider()
        refreshBankReadinessAsync()
        handledRevision.intValue = revision
        storageSyncVersion++
        externalSyncVersion++
    }

    // 失活时收起弹窗；激活时刷新系统权限与快照；预组合页面在横滑揭开首帧即按需同步过期配置，
    // 避免缓慢横滑切回首页时看到旧路由、松手才突然跳变。
    LaunchedEffect(pageActive, isPreview) {
        if (!pageActive) {
            activeSheet = null
            return@LaunchedEffect
        }
        if (isPreview) return@LaunchedEffect
        refreshExternalSnapshots()
    }
    LaunchedEffect(pageVisible, isPreview) {
        if (!pageVisible || isPreview) return@LaunchedEffect
        if (ConfigRevision.current != handledRevision.intValue) {
            refreshExternalSnapshots()
        }
        snapshotFlow { ConfigRevision.current }.collect { rev ->
            if (rev == handledRevision.intValue) return@collect
            refreshExternalSnapshots()
        }
    }

    LaunchedEffect(modeSyncVersion) {
        if (isPreview || !pageActive || modeSyncVersion == 0) return@LaunchedEffect
        refreshExternalSnapshots()
    }

    val currentPageActive by rememberUpdatedState(pageActive)
    val currentRefreshSnapshots by rememberUpdatedState(::refreshExternalSnapshots)

    DisposableEffect(lifecycleOwner) {
        if (!isPreview) ShizukuManager.init(context)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && currentPageActive) {
                currentRefreshSnapshots()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 仅在外部配置变化/切回主页/ON_RESUME 时重读，避免拖动抽屉滑块时重复读存储
    val enabledProviders: List<LocalProviderConfig> = remember(storageSyncVersion, isPreview) {
        if (isPreview) emptyList() else ProviderStorage.getEnabledProvidersFromUserConfigs()
    }
    val enabledSearchProviders: List<LocalWebSearchConfig> = remember(storageSyncVersion, isPreview) {
        if (isPreview) emptyList() else WebSearchStorage.getEnabledProviders()
    }

    val allModelChoices: List<ModelChoiceItem> = remember(enabledProviders, isPreview) {
        if (isPreview) {
            listOf(
                ModelChoiceItem("deepseek", "deepseek-flash", "DeepSeek", supportsTools = true, isVision = true),
                ModelChoiceItem("deepseek", "deepseek-reasoner", "DeepSeek", supportsTools = false, isVision = false),
                ModelChoiceItem("gemini", "gemini-2.5-flash", "Google Gemini", supportsTools = true, isVision = true)
            )
        } else {
            enabledProviders.filter(ProviderConfigResolver::isProviderUsable).flatMap { p ->
                p.selectedModels.filter { it.isNotBlank() }.map { mid ->
                    ModelChoiceItem(
                        providerId = p.id,
                        modelId = mid,
                        providerName = p.name,
                        supportsTools = ModelCapabilityChecker.isFunctionCallingModel(mid, p.id),
                        isVision = ModelCapabilityChecker.isVisionModel(mid, p.id)
                    )
                }
            }.distinctBy { it.providerId to it.modelId }
        }
    }
    val visionModelChoices = remember(allModelChoices) { allModelChoices.filter { it.isVision } }

    val modelConfigured = isPreview || llmRoute != null || bankOfflineReady
    val effectiveLlmChoice = if (isPreview) allModelChoices.firstOrNull() else llmRoute?.let {
        ModelChoiceItem(it.providerId, it.modelId, it.providerName, it.supportsTools, it.supportsVision)
    }
    val effectiveLlmId = effectiveLlmChoice?.modelId ?: stringResource(R.string.home_status_not_configured)
    val effectiveLlmProvider = effectiveLlmChoice?.providerName ?: stringResource(R.string.home_status_not_configured)
    val llmSupportsTools = effectiveLlmChoice?.supportsTools == true

    val effectiveVlmChoice = if (!visionEnabled) null
    else if (isPreview) visionModelChoices.firstOrNull() else vlmRoute?.let {
        ModelChoiceItem(it.providerId, it.modelId, it.providerName, it.supportsTools, it.supportsVision)
    }
    val sameModelDirect = visionEnabled && sameRuntimeModel

    val activeSearchProvider = WebSearchSelection.resolve(searchGlobalEnabled, selectedSearchName, enabledSearchProviders)

    val rootSupportedOnDevice = isPreview || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val readiness = remember(
        shizukuMode, rootMode, accessibilityMode, overlayGranted, shizukuStatus,
        accessibilityGranted, notificationsRequired, notificationsGranted, rootSupportedOnDevice
    ) {
        computeHomeReadiness(
            shizukuMode = shizukuMode,
            rootMode = rootMode,
            accessibilityCaptureMode = accessibilityMode,
            overlayGranted = overlayGranted,
            shizukuStatus = shizukuStatus,
            accessibilityGranted = accessibilityGranted,
            notificationsRequired = notificationsRequired,
            notificationsGranted = notificationsGranted,
            rootSupportedOnDevice = rootSupportedOnDevice
        )
    }

    val captureLabel = stringResource(captureChannelLabelRes(shizukuMode, accessibilityMode, visionEnabled, shizukuForceVision, rootMode))
    val sameModelLabel = stringResource(R.string.home_same_model_answer)

    Box(Modifier.fillMaxSize()) {
        PageBackground(topBackdrop, t)
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(top = contentTopPadding, start = 16.dp, end = 16.dp, bottom = 28.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // ── 1. Hero Start/Stop Status Card ──
                HomeHeroCard(
                    t = t,
                    isRunning = isAnswerModeActive,
                    modelConfigured = modelConfigured,
                    allPermissionsReady = readiness.allReady,
                    subtitle = if (!modelConfigured && !isAnswerModeActive) {
                        stringResource(R.string.home_configure_model_hint)
                    } else if (bankOfflineReady && llmRoute == null) {
                        stringResource(R.string.home_bank_offline_only_summary, captureLabel)
                    } else {
                        val hybridSuffix = stringResource(R.string.home_bank_hybrid_suffix)
                        val offlineSuffix = stringResource(R.string.home_bank_offline_suffix)
                        buildString {
                            append(captureLabel)
                            append(" · ")
                            append(effectiveLlmId)
                            if (sameModelDirect) append(" · $sameModelLabel")
                            if (bankMode == BankMode.HYBRID && bankHasEnabled) append(hybridSuffix)
                            if (bankMode == BankMode.OFFLINE_ONLY && bankHasEnabled) append(offlineSuffix)
                            if (activeSearchProvider != null && llmSupportsTools) {
                                append(" + ")
                                append(activeSearchProvider.name)
                            }
                        }
                    },
                    onClick = {
                        when {
                            isAnswerModeActive -> onStopClick()
                            !modelConfigured -> onNavigateTab(AppTab.MODELS)
                            else -> onStartClick()
                        }
                    },
                    modifier = Modifier.tabEntrance(1)
                )

                // ── 2. Step 01 · 获取内容 ──
                HomeCaptureStepCard(
                    t = t,
                    channel = channel,
                    shizukuStatus = shizukuStatus,
                    accessibilityMode = accessibilityMode,
                    visionEnabled = visionEnabled,
                    shizukuForceVision = shizukuForceVision,
                    hasVisionModels = visionModelChoices.isNotEmpty(),
                    externalSyncVersion = externalSyncVersion,
                    onChannelChange = { next ->
                        if (channel == CaptureChannel.ROOT && next != channel) onLeaveRootMode()
                        writeConfig(notifyOverlay = true) { AppConfig.saveCaptureChannel(next) }
                        channel = if (isPreview) next else AppConfig.getCaptureChannel()
                        if (channel == CaptureChannel.SHIZUKU && !isPreview) ShizukuManager.refreshStatus(context)
                    },
                    onAccessibilityModeChange = { wantA11y ->
                        accessibilityMode = wantA11y
                        writeConfig(notifyOverlay = true) {
                            AppConfig.saveCaptureMode(
                                if (wantA11y) AppConfig.CAPTURE_MODE_ACCESSIBILITY
                                else AppConfig.CAPTURE_MODE_SCREENSHOT
                            )
                        }
                        if (!isPreview) {
                            accessibilityGranted = ScreenReaderService.isAccessibilityServiceEnabled(context)
                        }
                    },
                    onVisionEnabledChange = { enableVlm ->
                        if (!isPreview && enableVlm && vlmRoute == null) {
                            if (visionModelChoices.isEmpty()) {
                                onNavigateTab(AppTab.MODELS)
                            } else {
                                activeSheet = HomeSheet.VLM
                            }
                        } else {
                            visionEnabled = enableVlm
                            visionRequested = enableVlm
                            writeConfig(notifyOverlay = true) { AppConfig.saveVisionEnabled(enableVlm) }
                            refreshModelRoutes()
                        }
                    },
                    onShizukuForceVisionChange = { force ->
                        shizukuForceVision = force
                        writeConfig(notifyOverlay = true) { AppConfig.saveShizukuForceVision(force) }
                    },
                    onWriteLocalConfig = { notifyOverlay, block -> writeConfig(notifyOverlay, block) },
                    modifier = Modifier.tabEntrance(2)
                )

                // ── 3. Step 02 · 模型与模式 ──
                HomeModelStepCard(
                    t = t,
                    effectiveLlmId = effectiveLlmId,
                    effectiveLlmProvider = effectiveLlmProvider,
                    effectiveVlmId = effectiveVlmChoice?.modelId,
                    effectiveVlmProvider = effectiveVlmChoice?.providerName,
                    visionRequested = visionRequested,
                    sameModelDirect = sameModelDirect,
                    modelConfigured = modelConfigured,
                    llmSupportsTools = llmSupportsTools,
                    hasAnyModels = allModelChoices.isNotEmpty(),
                    hasVisionModels = visionModelChoices.isNotEmpty(),
                    externalSyncVersion = externalSyncVersion,
                    onOpenModelsTab = { onNavigateTab(AppTab.MODELS) },
                    onOpenLlmSheet = { activeSheet = HomeSheet.LLM },
                    onOpenVlmSheet = { activeSheet = HomeSheet.VLM },
                    onWriteLocalConfig = { notifyOverlay, block -> writeConfig(notifyOverlay, block) },
                    modifier = Modifier.tabEntrance(3)
                )

                // ── 4. Step 03 · 扩展能力 ──
                HomeExtensionsStepCard(
                    t = t,
                    llmSupportsTools = llmSupportsTools,
                    searchGlobalEnabled = searchGlobalEnabled,
                    activeSearchProviderName = activeSearchProvider?.name,
                    hasEnabledSearchProviders = enabledSearchProviders.isNotEmpty(),
                    externalSyncVersion = externalSyncVersion,
                    onOpenExtensionsTab = { onNavigateTab(AppTab.EXTENSIONS) },
                    onOpenSearchSheet = { activeSheet = HomeSheet.SEARCH },
                    onSearchGlobalEnabledChange = { enabled ->
                        searchGlobalEnabled = enabled
                        val restoredName = if (enabled) {
                            WebSearchSelection.restoredProviderName(
                                selectedSearchName,
                                enabledSearchProviders.map { it.name }
                            )
                        } else null
                        if (restoredName != null) selectedSearchName = restoredName
                        writeConfig(notifyOverlay = true) {
                            if (restoredName != null) AppConfig.saveWebSearchProvider(restoredName)
                            WebSearchStorage.saveSearchEnabled(enabled)
                        }
                    },
                    onWriteLocalConfig = { notifyOverlay, block -> writeConfig(notifyOverlay, block) },
                    modifier = Modifier.tabEntrance(4)
                )

                // ── 5. Dynamic Environment & Permission Bar ──
                HomePermissionCard(
                    t = t,
                    readiness = readiness,
                    onItemAction = { itemId ->
                        handleReadinessItemAction(context, itemId, shizukuStatus)
                    },
                    expandSignal = permissionExpandSignal,
                    modifier = Modifier.tabEntrance(5)
                )

                // ── 6. One-Click Availability Self-Check ──
                HomeAvailabilityCheckCard(
                    t = t,
                    isTesting = availabilityTesting,
                    report = checkedAvailability?.report,
                    isStaleProvider = {
                        pageActive && checkedAvailability?.isStale(
                            HomeAvailabilityVersion(ConfigRevision.current, readiness, recordAudioPermissionGranted)
                        ) == true
                    },
                    onRunTest = {
                        if (availabilityTesting || isPreview) return@HomeAvailabilityCheckCard
                        refreshExternalSnapshots()
                        val liveShizukuStatus = ShizukuManager.getStatus(context)
                        val currentReadiness = computeHomeReadiness(
                            shizukuMode = shizukuMode,
                            rootMode = rootMode,
                            accessibilityCaptureMode = accessibilityMode,
                            overlayGranted = overlayGranted,
                            shizukuStatus = liveShizukuStatus,
                            accessibilityGranted = accessibilityGranted,
                            notificationsRequired = notificationsRequired,
                            notificationsGranted = notificationsGranted,
                            rootSupportedOnDevice = rootSupportedOnDevice
                        )
                        val missingTitles = currentReadiness.items
                            .filter { it.severity != ReadinessSeverity.OK }
                            .map { "${it.title}（${it.badgeText}）" }
                        availabilityTesting = true
                        val testedVersion = HomeAvailabilityVersion(
                            ConfigRevision.current, currentReadiness, recordAudioPermissionGranted
                        )
                        val shouldProbeRoot = channel == CaptureChannel.ROOT && rootSupportedOnDevice
                        checkScope.launch {
                            try {
                                val rootGranted = if (shouldProbeRoot) {
                                    RootCaptureAccess.probeIfNotAuthorized {
                                        AppConfig.isRootCaptureModeEnabled()
                                    }
                                } else {
                                    false
                                }
                                val effectiveMissingTitles = if (shouldProbeRoot && !rootGranted) {
                                    missingTitles + "Root 权限（未授权）"
                                } else {
                                    missingTitles
                                }
                                val effectiveReadyCount = currentReadiness.readyCount +
                                    if (shouldProbeRoot && rootGranted) 1 else 0
                                val effectiveTotalCount = currentReadiness.totalCount +
                                    if (shouldProbeRoot) 1 else 0
                                val snapshot = AvailabilitySnapshotCollector.collect(
                                    missingPermissionTitles = effectiveMissingTitles,
                                    readyPermissionCount = effectiveReadyCount,
                                    totalPermissionCount = effectiveTotalCount,
                                    overlayGranted = overlayGranted
                                )
                                checkedAvailability = CheckedHomeAvailability(
                                    AvailabilityCheckCoordinator.runFullCheck(snapshot), testedVersion
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                Toast.makeText(context, R.string.home_availability_check_failed, Toast.LENGTH_SHORT).show()
                            } finally {
                                availabilityTesting = false
                            }
                        }
                    },
                    onFixAction = { remediation ->
                        when (remediation) {
                            AvailabilityRemediation.MODEL_CONFIG -> onNavigateTab(AppTab.MODELS)
                            AvailabilityRemediation.EXTENSION_CONFIG -> onNavigateTab(AppTab.EXTENSIONS)
                            AvailabilityRemediation.AUDIO_CONFIG -> onNavigateTab(AppTab.EXTENSIONS)
                            AvailabilityRemediation.PERMISSIONS -> {
                                val firstActionable = readiness.items.firstOrNull {
                                    it.severity != ReadinessSeverity.OK && it.actionLabel != null
                                }
                                if (firstActionable != null) {
                                    handleReadinessItemAction(context, firstActionable.id, shizukuStatus)
                                } else {
                                    permissionExpandSignal++
                                }
                            }
                            AvailabilityRemediation.STEALTH_SELF_TEST -> {
                                if (isPreview || activeStealthTestRequest != null) return@HomeAvailabilityCheckCard
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@HomeAvailabilityCheckCard
                                val canDraw = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
                                overlayGranted = canDraw
                                if (!canDraw) {
                                    Toast.makeText(
                                        context,
                                        R.string.stealth_self_test_overlay_required,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    handleReadinessItemAction(context, ReadinessItemId.OVERLAY, shizukuStatus)
                                    return@HomeAvailabilityCheckCard
                                }
                                val currentChannel = AppConfig.getCaptureChannel()
                                when {
                                    currentChannel == CaptureChannel.SHIZUKU &&
                                        ShizukuManager.getStatus(context) == ShizukuStatus.READY -> {
                                        activeStealthTestRequest = StealthSelfTestRequest(
                                            channel = StealthProbeChannel.SHIZUKU
                                        )
                                    }

                                    currentChannel == CaptureChannel.ROOT &&
                                        RootCaptureAccess.isAuthorized -> {
                                        activeStealthTestRequest = StealthSelfTestRequest(
                                            channel = StealthProbeChannel.ROOT
                                        )
                                    }

                                    FloatingWindowService.isRunning &&
                                        FloatingWindowService.isScreenCaptureAuthorized -> {
                                        activeStealthTestRequest = StealthSelfTestRequest(
                                            channel = StealthProbeChannel.MEDIA_PROJECTION,
                                            useActiveServiceProjection = true
                                        )
                                    }

                                    else -> {
                                        onRequestStealthMediaProjection { resultCode, data ->
                                            if (resultCode == Activity.RESULT_OK && data != null) {
                                                activeStealthTestRequest = StealthSelfTestRequest(
                                                    channel = StealthProbeChannel.MEDIA_PROJECTION,
                                                    mediaProjectionResultCode = resultCode,
                                                    mediaProjectionData = data
                                                )
                                            } else {
                                                Toast.makeText(
                                                    context,
                                                    R.string.stealth_self_test_cancelled,
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    }
                                }
                            }
                            AvailabilityRemediation.NONE -> Unit
                        }
                    },
                    modifier = Modifier.tabEntrance(6)
                )
            }
        }

        // ── Collapsing Top Bar with Compact Start/Stop Action on Scroll ──
        CollapsingTopAppBar(
            t = t,
            title = "FloatyAnswer",
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f),
            compactTitleContent = { HomeBrandTitle(t, compact = true) },
            largeTitleContent = { HomeBrandTitle(t, compact = false, modifier = Modifier.fillMaxWidth()) },
            trailingAction = {
                HomeTopBarTrailingAction(
                    t = t,
                    topBarState = topBarState,
                    isAnswerModeActive = isAnswerModeActive,
                    modelConfigured = modelConfigured,
                    onStartClick = onStartClick,
                    onStopClick = onStopClick
                )
            }
        )

        // ── Bottom Sheet Pickers ──
        HomePickerSheets(
            activeSheet = activeSheet,
            t = t,
            shizukuMode = shizukuMode,
            rootMode = rootMode,
            visionEnabled = visionEnabled,
            allModelChoices = allModelChoices,
            visionModelChoices = visionModelChoices,
            effectiveLlmChoice = effectiveLlmChoice,
            effectiveVlmChoice = effectiveVlmChoice,
            enabledSearchProviders = enabledSearchProviders,
            activeSearchProvider = activeSearchProvider,
            onSelectLlm = { choice ->
                writeConfig {
                    AppConfig.saveLlmSelection(choice.modelId, choice.providerId)
                }
                refreshModelRoutes()
            },
            onDisableVlm = {
                visionEnabled = false
                visionRequested = false
                writeConfig(notifyOverlay = true) { AppConfig.saveVisionEnabled(false) }
                refreshModelRoutes()
            },
            onSelectVlm = { choice ->
                writeConfig(notifyOverlay = true) {
                    AppConfig.saveVlmSelection(choice.modelId, choice.providerId)
                    AppConfig.saveVisionEnabled(true)
                }
                refreshModelRoutes()
            },
            onDisableSearch = {
                selectedSearchName = WebSearchSelection.DISABLED_PROVIDER
                searchGlobalEnabled = false
                writeConfig(notifyOverlay = true) {
                    AppConfig.saveWebSearchProvider(WebSearchSelection.DISABLED_PROVIDER)
                    WebSearchStorage.saveSearchEnabled(false)
                }
            },
            onSelectSearch = { sp ->
                selectedSearchName = sp.name
                searchGlobalEnabled = true
                writeConfig(notifyOverlay = true) {
                    AppConfig.saveWebSearchProvider(sp.name)
                    WebSearchStorage.saveSearchEnabled(true)
                }
            },
            onDismiss = { activeSheet = null }
        )

        // ── Stealth Protection Self-Test Dialog ──
        activeStealthTestRequest?.let { request ->
            StealthSelfTestDialog(
                t = t,
                request = request,
                onCompleted = { probeResult ->
                    activeStealthTestRequest = null
                    val osFingerprint = Build.VERSION.INCREMENTAL.orEmpty()
                    val sdkInt = Build.VERSION.SDK_INT
                    val cache = StealthSelfTestCache(
                        verdict = probeResult.verdict,
                        channel = probeResult.channel,
                        osFingerprint = osFingerprint,
                        sdkInt = sdkInt,
                        testedAtMs = System.currentTimeMillis(),
                        detailReason = probeResult.detailReason
                    )
                    val wasStale = checkedAvailability?.isStale(
                        HomeAvailabilityVersion(ConfigRevision.current, readiness, recordAudioPermissionGranted)
                    ) == true
                    AppConfig.saveStealthSelfTestCache(cache)
                    handledRevision.intValue = ConfigRevision.current

                    val liveOverlay = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(overlayGranted)
                    overlayGranted = liveOverlay
                    checkedAvailability?.let { existing ->
                        val updatedItem = StealthProtectionAvailabilityChecker.check(
                            stealthModeEnabled = AppConfig.isStealthModeEnabled(),
                            sdkInt = sdkInt,
                            overlayGranted = liveOverlay,
                            currentOsFingerprint = osFingerprint,
                            cache = cache
                        )
                        val updatedItems = StealthProtectionAvailabilityChecker.replaceInItems(
                            existing.report.items,
                            updatedItem
                        )
                        checkedAvailability = existing.copy(
                            report = existing.report.copy(items = updatedItems),
                            version = if (wasStale) {
                                existing.version
                            } else {
                                existing.version.copy(configRevision = ConfigRevision.current)
                            }
                        )
                    }
                }
            )
        }
    }
}

@Composable
private fun HomeTopBarTrailingAction(
    t: Th,
    topBarState: CollapsingTopBarState,
    isAnswerModeActive: Boolean,
    modelConfigured: Boolean,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit
) {
    if (!isAnswerModeActive && !modelConfigured) return

    val showCompactTopCta by remember(topBarState) {
        derivedStateOf { topBarState.collapsedFraction > 0.55f }
    }
    if (showCompactTopCta) {
        val pillBg = if (isAnswerModeActive) Color(0xFF2D8A56) else t.p
        val pillFg = pillBg.contrastOnColor()
        Box(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(pillBg)
                .clickable(onClick = if (isAnswerModeActive) onStopClick else onStartClick)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = stringResource(
                    if (isAnswerModeActive) R.string.home_action_stop_short else R.string.home_action_start_short
                ),
                style = DW.LabelSmall.copy(color = pillFg, fontWeight = FontWeight.Bold)
            )
        }
    }
}

@Composable
internal fun SheetChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    monoTitle: Boolean,
    t: Th,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(13.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) t.pc else t.subtleSurface())
            .border(1.dp, if (selected) t.p else t.hairlineBorder(), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = DW.LabelLarge.copy(
                    color = if (selected) t.opc else t.ob,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = if (monoTitle) FontFamily.Monospace else FontFamily.SansSerif
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = DW.LabelSmall.copy(
                    color = if (selected) t.opc.copy(alpha = 0.78f) else t.osv,
                    fontSize = 10.5.sp,
                    letterSpacing = 0.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (selected) {
            Text("✓", style = DW.LabelLarge.copy(color = t.p, fontWeight = FontWeight.Bold))
        }
    }
}
