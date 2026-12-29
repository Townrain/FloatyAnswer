package com.hwb.aianswerer.ui.pages

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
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
import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.ScreenReaderService
import com.hwb.aianswerer.api.diagnostics.AvailabilityCheckCoordinator
import com.hwb.aianswerer.api.diagnostics.AvailabilityRemediation
import com.hwb.aianswerer.api.diagnostics.AvailabilityReport
import com.hwb.aianswerer.capture.shizuku.ShizukuManager
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.HomeBrandTitle
import com.hwb.aianswerer.ui.components.V19VersionPill
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.navigation.AppTab
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.CollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.collapsingTopBarNestedScroll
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
import kotlinx.coroutines.launch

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
    modeSyncVersion: Int = 0
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val pageActive = LocalTabPageActive.current
    val handledRevision = remember { mutableIntStateOf(-1) }
    val checkScope = rememberCoroutineScope()
    var availabilityTesting by remember { mutableStateOf(false) }
    var availabilityReport by remember { mutableStateOf<AvailabilityReport?>(null) }
    var availabilityTestedSyncVersion by remember { mutableIntStateOf(-1) }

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
    val shizukuStatus by if (isPreview) {
        remember { mutableStateOf(ShizukuStatus.READY) }
    } else {
        ShizukuManager.status.collectAsState()
    }

    // ── Cross-card pipeline state (Hero + Readiness + Step headers + Pickers) ──
    var shizukuMode by remember { mutableStateOf(if (isPreview) true else AppConfig.isShizukuModeEnabled()) }
    var accessibilityMode by remember { mutableStateOf(if (isPreview) false else AppConfig.isAccessibilityCaptureMode()) }
    var visionEnabled by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionEnabled()) }
    var shizukuForceVision by remember { mutableStateOf(if (isPreview) false else AppConfig.isShizukuForceVisionEnabled()) }
    var llmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getModelName()) }
    var llmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else AppConfig.getLlmProviderId()) }
    var vlmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getVisionModelName()) }
    var vlmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else AppConfig.getVlmProviderId()) }
    var searchGlobalEnabled by remember { mutableStateOf(if (isPreview) true else WebSearchStorage.isSearchEnabled()) }
    var selectedSearchName by remember { mutableStateOf(if (isPreview) "Tavily" else AppConfig.getWebSearchProvider()) }
    var activeSheet by remember { mutableStateOf<HomeSheet?>(null) }

    fun writeConfig(notifyOverlay: Boolean = false, block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
        if (notifyOverlay) notifyFloatingSettings(context)
    }

    fun refreshExternalSnapshots() {
        if (isPreview) return
        overlayGranted = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        accessibilityGranted = runCatching { ScreenReaderService.isAccessibilityServiceEnabled(context) }.getOrDefault(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationsGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        ShizukuManager.refreshStatus(context)
        shizukuMode = AppConfig.isShizukuModeEnabled()
        accessibilityMode = AppConfig.isAccessibilityCaptureMode()
        visionEnabled = AppConfig.isVisionEnabled()
        shizukuForceVision = AppConfig.isShizukuForceVisionEnabled()
        llmModel = AppConfig.getModelName()
        llmProviderId = AppConfig.getLlmProviderId()
        vlmModel = AppConfig.getVisionModelName()
        vlmProviderId = AppConfig.getVlmProviderId()
        searchGlobalEnabled = WebSearchStorage.isSearchEnabled()
        selectedSearchName = AppConfig.getWebSearchProvider()
        handledRevision.intValue = ConfigRevision.current
        storageSyncVersion++
        externalSyncVersion++
    }

    // 仅在主页激活时通过 snapshotFlow 观察外部 ConfigRevision 变化：
    // 1) 失活时自动取消，屏外零重组；
    // 2) 本页/子抽屉写入同步更新 handledRevision，避免触发顶层重组或重复读取厂商列表。
    LaunchedEffect(pageActive, isPreview) {
        if (!pageActive) {
            activeSheet = null
            return@LaunchedEffect
        }
        if (isPreview) return@LaunchedEffect
        refreshExternalSnapshots()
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
            enabledProviders.flatMap { p ->
                p.selectedModels.filter { it.isNotBlank() }.map { mid ->
                    val cfg = p.modelConfigs[mid]
                    val isVis = cfg?.inputModalities?.takeIf { it.isNotEmpty() }
                        ?.any { it.equals("image", ignoreCase = true) }
                        ?: ModelCapabilityChecker.isVisionModel(mid)
                    val tools = cfg?.supportsTools ?: ModelCapabilityChecker.isFunctionCallingModel(mid)
                    ModelChoiceItem(
                        providerId = p.id,
                        modelId = mid,
                        providerName = p.name,
                        supportsTools = tools,
                        isVision = isVis
                    )
                }
            }.distinctBy { it.providerId to it.modelId }
        }
    }
    val visionModelChoices = remember(allModelChoices) { allModelChoices.filter { it.isVision } }

    val modelConfigured = isPreview || enabledProviders.any { p ->
        (p.apiKey.isNotBlank() || p.type.equals("ollama", ignoreCase = true)) &&
            p.selectedModels.any { it.isNotBlank() }
    }
    val effectiveLlmChoice = allModelChoices.firstOrNull {
        it.modelId == llmModel && (llmProviderId.isBlank() || it.providerId == llmProviderId)
    } ?: allModelChoices.firstOrNull { it.modelId == llmModel } ?: allModelChoices.firstOrNull()
    val effectiveLlmId = effectiveLlmChoice?.modelId ?: llmModel.ifBlank { "未配置" }
    val effectiveLlmProvider = effectiveLlmChoice?.providerName ?: if (modelConfigured) "自定义配置" else "待配置厂商"
    val llmSupportsTools = effectiveLlmChoice?.supportsTools ?: (
        effectiveLlmId.isBlank() || ModelCapabilityChecker.isFunctionCallingModel(effectiveLlmId)
    )

    val effectiveVlmChoice = if (!visionEnabled || visionModelChoices.isEmpty()) null
    else visionModelChoices.firstOrNull {
        it.modelId == vlmModel && (vlmProviderId.isBlank() || it.providerId == vlmProviderId)
    } ?: visionModelChoices.firstOrNull { it.modelId == vlmModel } ?: visionModelChoices.firstOrNull()
    val sameModelDirect = visionEnabled &&
        effectiveLlmChoice != null &&
        effectiveVlmChoice != null &&
        effectiveVlmChoice.modelId == effectiveLlmChoice.modelId &&
        effectiveVlmChoice.providerId == effectiveLlmChoice.providerId

    val activeSearchProvider = if (!searchGlobalEnabled || selectedSearchName == "关闭") null
    else enabledSearchProviders.firstOrNull { it.name == selectedSearchName }
        ?: enabledSearchProviders.firstOrNull()

    val readiness = remember(
        shizukuMode, accessibilityMode, overlayGranted, shizukuStatus,
        accessibilityGranted, notificationsRequired, notificationsGranted
    ) {
        computeHomeReadiness(
            shizukuMode = shizukuMode,
            accessibilityCaptureMode = accessibilityMode,
            overlayGranted = overlayGranted,
            shizukuStatus = shizukuStatus,
            accessibilityGranted = accessibilityGranted,
            notificationsRequired = notificationsRequired,
            notificationsGranted = notificationsGranted
        )
    }

    val captureLabel = remember(shizukuMode, accessibilityMode, visionEnabled, shizukuForceVision) {
        formatCaptureChannelLabel(shizukuMode, accessibilityMode, visionEnabled, shizukuForceVision)
    }

    Box(Modifier.fillMaxSize()) {
        PageBackground(topBackdrop, t)
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .collapsingTopBarNestedScroll(topBarState)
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
                        "请前往「模型」页启用厂商并填写 API Key"
                    } else {
                        buildString {
                            append(captureLabel)
                            append(" · ")
                            append(effectiveLlmId)
                            if (sameModelDirect) append(" · 同模型直答")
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

                // ── 2. Dynamic Environment & Permission Bar ──
                HomePermissionCard(
                    t = t,
                    readiness = readiness,
                    onItemAction = { itemId ->
                        handleReadinessItemAction(context, itemId, shizukuStatus)
                    },
                    modifier = Modifier.tabEntrance(2)
                )

                // ── 3. Step 01 · 获取内容 ──
                HomeCaptureStepCard(
                    t = t,
                    shizukuMode = shizukuMode,
                    shizukuStatus = shizukuStatus,
                    accessibilityMode = accessibilityMode,
                    visionEnabled = visionEnabled,
                    shizukuForceVision = shizukuForceVision,
                    hasVisionModels = visionModelChoices.isNotEmpty(),
                    externalSyncVersion = externalSyncVersion,
                    onShizukuModeChange = { wantShizuku ->
                        shizukuMode = wantShizuku
                        writeConfig(notifyOverlay = true) { AppConfig.saveShizukuMode(wantShizuku) }
                        if (wantShizuku && !isPreview) ShizukuManager.refreshStatus(context)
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
                        visionEnabled = enableVlm
                        writeConfig(notifyOverlay = true) { AppConfig.saveVisionEnabled(enableVlm) }
                    },
                    onShizukuForceVisionChange = { force ->
                        shizukuForceVision = force
                        writeConfig(notifyOverlay = true) { AppConfig.saveShizukuForceVision(force) }
                    },
                    onWriteLocalConfig = { notifyOverlay, block -> writeConfig(notifyOverlay, block) },
                    modifier = Modifier.tabEntrance(3)
                )

                // ── 4. Step 02 · 模型与模式 ──
                HomeModelStepCard(
                    t = t,
                    effectiveLlmId = effectiveLlmId,
                    effectiveLlmProvider = effectiveLlmProvider,
                    effectiveVlmId = effectiveVlmChoice?.modelId,
                    effectiveVlmProvider = effectiveVlmChoice?.providerName,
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
                    modifier = Modifier.tabEntrance(4)
                )

                // ── 5. Step 03 · 扩展能力 ──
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
                        writeConfig(notifyOverlay = true) { WebSearchStorage.saveSearchEnabled(enabled) }
                    },
                    onWriteLocalConfig = { notifyOverlay, block -> writeConfig(notifyOverlay, block) },
                    modifier = Modifier.tabEntrance(5)
                )

                // ── 6. One-Click Availability Self-Check ──
                HomeAvailabilityCheckCard(
                    t = t,
                    isTesting = availabilityTesting,
                    report = availabilityReport,
                    isStale = availabilityReport != null && availabilityTestedSyncVersion != externalSyncVersion,
                    onRunTest = {
                        if (availabilityTesting || isPreview) return@HomeAvailabilityCheckCard
                        refreshExternalSnapshots()
                        val liveShizukuStatus = ShizukuManager.getStatus(context)
                        val currentReadiness = computeHomeReadiness(
                            shizukuMode = shizukuMode,
                            accessibilityCaptureMode = accessibilityMode,
                            overlayGranted = overlayGranted,
                            shizukuStatus = liveShizukuStatus,
                            accessibilityGranted = accessibilityGranted,
                            notificationsRequired = notificationsRequired,
                            notificationsGranted = notificationsGranted
                        )
                        val missingTitles = currentReadiness.items
                            .filter { it.severity != ReadinessSeverity.OK }
                            .map { "${it.title}（${it.badgeText}）" }
                        availabilityTesting = true
                        val testedVersion = externalSyncVersion
                        checkScope.launch {
                            try {
                                availabilityReport = AvailabilityCheckCoordinator.runCurrentCheck(
                                    missingPermissionTitles = missingTitles,
                                    readyPermissionCount = currentReadiness.readyCount,
                                    totalPermissionCount = currentReadiness.totalCount
                                )
                                availabilityTestedSyncVersion = testedVersion
                            } finally {
                                availabilityTesting = false
                            }
                        }
                    },
                    onFixAction = { remediation ->
                        when (remediation) {
                            AvailabilityRemediation.MODEL_CONFIG -> onNavigateTab(AppTab.MODELS)
                            AvailabilityRemediation.EXTENSION_CONFIG -> onNavigateTab(AppTab.EXTENSIONS)
                            AvailabilityRemediation.PERMISSIONS -> {
                                val firstActionable = readiness.items.firstOrNull {
                                    it.severity != ReadinessSeverity.OK && it.actionLabel != null
                                }
                                if (firstActionable != null) {
                                    handleReadinessItemAction(context, firstActionable.id, shizukuStatus)
                                } else {
                                    checkScope.launch { scrollState.animateScrollTo(0) }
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
                    onStopClick = onStopClick,
                    onOpenModelsTab = { onNavigateTab(AppTab.MODELS) }
                )
            }
        )

        // ── Bottom Sheet Pickers ──
        HomePickerSheets(
            activeSheet = activeSheet,
            t = t,
            shizukuMode = shizukuMode,
            visionEnabled = visionEnabled,
            allModelChoices = allModelChoices,
            visionModelChoices = visionModelChoices,
            effectiveLlmChoice = effectiveLlmChoice,
            effectiveVlmChoice = effectiveVlmChoice,
            enabledSearchProviders = enabledSearchProviders,
            activeSearchProvider = activeSearchProvider,
            onSelectLlm = { choice ->
                llmModel = choice.modelId
                llmProviderId = choice.providerId
                writeConfig {
                    AppConfig.saveModelName(choice.modelId)
                    AppConfig.saveLlmProviderId(choice.providerId)
                }
            },
            onDisableVlm = {
                visionEnabled = false
                writeConfig(notifyOverlay = true) { AppConfig.saveVisionEnabled(false) }
            },
            onSelectVlm = { choice ->
                vlmModel = choice.modelId
                vlmProviderId = choice.providerId
                visionEnabled = true
                writeConfig(notifyOverlay = true) {
                    AppConfig.saveVisionModelName(choice.modelId)
                    AppConfig.saveVlmProviderId(choice.providerId)
                    AppConfig.saveVisionEnabled(true)
                }
            },
            onDisableSearch = {
                selectedSearchName = "关闭"
                searchGlobalEnabled = false
                writeConfig(notifyOverlay = true) {
                    AppConfig.saveWebSearchProvider("关闭")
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
    }
}

@Composable
private fun HomeTopBarTrailingAction(
    t: Th,
    topBarState: CollapsingTopBarState,
    isAnswerModeActive: Boolean,
    modelConfigured: Boolean,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    onOpenModelsTab: () -> Unit
) {
    val showCompactTopCta by remember(topBarState) {
        derivedStateOf { topBarState.collapsedFraction > 0.55f }
    }
    if (showCompactTopCta) {
        val pillBg = when {
            isAnswerModeActive -> Color(0xFF2D8A56)
            !modelConfigured -> Color(0xFF7C7E85)
            else -> t.p
        }
        val pillFg = pillBg.contrastOnColor()
        Box(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(pillBg)
                .clickable {
                    when {
                        isAnswerModeActive -> onStopClick()
                        !modelConfigured -> onOpenModelsTab()
                        else -> onStartClick()
                    }
                }
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = when {
                    isAnswerModeActive -> "■ 停止"
                    !modelConfigured -> "去配置"
                    else -> "▶ 开启"
                },
                style = DW.LabelSmall.copy(color = pillFg, fontWeight = FontWeight.Bold)
            )
        }
    } else {
        V19VersionPill(text = "v${BuildConfig.VERSION_NAME}", t = t)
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
