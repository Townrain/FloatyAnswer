package com.hwb.aianswerer.ui.pages

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.R
import com.hwb.aianswerer.ScreenReaderService
import com.hwb.aianswerer.capture.shizuku.ShizukuManager
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerConfig
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.mcp.McpToolPolicy
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.LocalProviderConfig
import com.hwb.aianswerer.providers.LocalWebSearchConfig
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.HomeBrandTitle
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19AccordionDrawer
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19FlushCard
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19SelectionTile
import com.hwb.aianswerer.ui.components.V19SheetDialog
import com.hwb.aianswerer.ui.components.V19StatusDot
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.V19ToggleChip
import com.hwb.aianswerer.ui.components.V19VersionPill
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.components.warnColor
import com.hwb.aianswerer.ui.navigation.AppTab
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.collapsingTopBarNestedScroll
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor
import java.util.Locale

// =============================================================================
// Previews
// =============================================================================
@Preview(showSystemUi = true, showBackground = true, name = "首页 v1.9 — Light")
@Composable private fun HomeLightPreview() = Themed(LH) { t -> HomePage(t, {}) }

@Preview(showSystemUi = true, showBackground = true, name = "首页 v1.9 — Dark")
@Composable private fun HomeDarkPreview() = Themed(DH) { t -> HomePage(t, {}) }

private enum class HomeSheet { LLM, VLM, SEARCH }

private data class ModelChoiceItem(
    val providerId: String,
    val modelId: String,
    val providerName: String,
    val supportsTools: Boolean,
    val isVision: Boolean
)

private fun notifyFloatingSettings(context: Context) {
    if (!FloatingWindowService.isRunning) return
    try {
        context.sendBroadcast(
            Intent(Constants.ACTION_REFRESH_SETTINGS).setPackage(context.packageName)
        )
    } catch (_: Exception) {
    }
}

// =============================================================================
// Home Page (v1.9 Pipeline Architecture)
// =============================================================================
@OptIn(ExperimentalLayoutApi::class)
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
    val configRevision = if (pageActive) ConfigRevision.current else 0
    val handledRevision = remember { mutableIntStateOf(-1) }

    val scrollState = rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(scrollState, estimatedLargeTitleHeight = 56.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 4.dp

    // ── Live system & permission status ──
    var resumeVersion by remember { mutableIntStateOf(0) }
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

    // ── Capture & Step 01 state ──
    var shizukuMode by remember { mutableStateOf(if (isPreview) true else AppConfig.isShizukuModeEnabled()) }
    var accessibilityMode by remember { mutableStateOf(if (isPreview) false else AppConfig.isAccessibilityCaptureMode()) }
    var visionEnabled by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionEnabled()) }
    var shizukuForceVision by remember { mutableStateOf(if (isPreview) false else AppConfig.isShizukuForceVisionEnabled()) }
    var cropMode by remember { mutableStateOf(if (isPreview) AppConfig.CROP_MODE_FULL else AppConfig.getCropMode()) }
    var questionTypes by remember {
        mutableStateOf(if (isPreview) setOf("单选题", "多选题", "不定项", "填空题", "问答题") else AppConfig.getQuestionTypes())
    }

    // ── Models & Step 02 state ──
    var llmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getModelName()) }
    var llmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else AppConfig.getLlmProviderId()) }
    var vlmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getVisionModelName()) }
    var vlmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else AppConfig.getVlmProviderId()) }
    var reasoningLevel by remember { mutableStateOf(if (isPreview) AppConfig.REASONING_MEDIUM else AppConfig.getReasoningEffortLevel()) }
    var llmTemperature by remember { mutableDoubleStateOf(if (isPreview) 0.3 else AppConfig.getLlmTemperature()) }
    var quickModes by remember { mutableStateOf(if (isPreview) AppConfig.DEFAULT_QUICK_MODES else AppConfig.getQuickModes()) }

    // ── Extensions & Step 03 state ──
    var searchGlobalEnabled by remember { mutableStateOf(if (isPreview) true else WebSearchStorage.isSearchEnabled()) }
    var selectedSearchName by remember { mutableStateOf(if (isPreview) "Tavily" else AppConfig.getWebSearchProvider()) }
    var toolPolicy by remember { mutableStateOf(if (isPreview) McpToolPolicy.AUTO else McpServerStorage.getToolPolicy()) }
    var mcpServers by remember { mutableStateOf<List<McpServerConfig>>(emptyList()) }

    // ── Local UI expansion states ──
    var permsExpanded by remember { mutableStateOf(false) }
    var drawer01Open by remember { mutableStateOf(false) }
    var drawer02Open by remember { mutableStateOf(false) }
    var drawer03Open by remember { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf<HomeSheet?>(null) }

    fun writeConfig(notifyOverlay: Boolean = false, block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
        if (notifyOverlay) notifyFloatingSettings(context)
    }

    fun refreshLocalSnapshots() {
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
        cropMode = AppConfig.getCropMode()
        questionTypes = AppConfig.getQuestionTypes()
        llmModel = AppConfig.getModelName()
        llmProviderId = AppConfig.getLlmProviderId()
        vlmModel = AppConfig.getVisionModelName()
        vlmProviderId = AppConfig.getVlmProviderId()
        reasoningLevel = AppConfig.getReasoningEffortLevel()
        llmTemperature = AppConfig.getLlmTemperature()
        quickModes = AppConfig.getQuickModes()
        searchGlobalEnabled = WebSearchStorage.isSearchEnabled()
        selectedSearchName = AppConfig.getWebSearchProvider()
        toolPolicy = McpServerStorage.getToolPolicy()
        mcpServers = McpServerStorage.getServers()
        handledRevision.intValue = ConfigRevision.current
    }

    LaunchedEffect(pageActive) {
        if (!pageActive) {
            activeSheet = null
            return@LaunchedEffect
        }
        refreshLocalSnapshots()
    }

    LaunchedEffect(configRevision, modeSyncVersion) {
        if (isPreview || !pageActive) return@LaunchedEffect
        if (configRevision == handledRevision.intValue && modeSyncVersion == 0) return@LaunchedEffect
        refreshLocalSnapshots()
    }

    DisposableEffect(lifecycleOwner) {
        if (!isPreview) ShizukuManager.init(context)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeVersion++
                refreshLocalSnapshots()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ── Read enabled providers from cached storage (updates live when ProviderStorage writes bump ConfigRevision) ──
    val enabledProviders: List<LocalProviderConfig> = remember(resumeVersion, configRevision, pageActive) {
        if (isPreview) emptyList() else ProviderStorage.getEnabledProvidersFromUserConfigs()
    }
    val enabledSearchProviders: List<LocalWebSearchConfig> = remember(resumeVersion, configRevision, pageActive) {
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
    val enabledMcpServers = remember(mcpServers) { mcpServers.filter { it.enabled } }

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

    val showCompactTopCta by remember(topBarState) {
        derivedStateOf { topBarState.collapsedFraction > 0.55f }
    }

    val allQuestionTypes = remember(isPreview) {
        if (isPreview) listOf("单选题", "多选题", "不定项", "填空题", "问答题")
        else listOf(
            MyApplication.getString(R.string.question_type_single),
            MyApplication.getString(R.string.question_type_multiple),
            MyApplication.getString(R.string.question_type_uncertain),
            MyApplication.getString(R.string.question_type_blank),
            MyApplication.getString(R.string.question_type_essay)
        )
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
                    expanded = permsExpanded,
                    onToggleExpand = { permsExpanded = !permsExpanded },
                    onItemAction = { itemId ->
                        when (itemId) {
                            ReadinessItemId.OVERLAY -> {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                            ReadinessItemId.SHIZUKU -> {
                                when (shizukuStatus) {
                                    ShizukuStatus.PERMISSION_REQUIRED -> {
                                        ShizukuManager.requestPermission(context) { granted ->
                                            if (!granted) {
                                                Toast.makeText(context, "未获得 Shizuku 授权，可在 Shizuku 应用中手动开启", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                    ShizukuStatus.NOT_RUNNING -> {
                                        if (!ShizukuManager.openShizukuApp(context)) {
                                            Toast.makeText(context, "无法拉起 Shizuku，请手动打开", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                            ReadinessItemId.ACCESSIBILITY -> {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                            ReadinessItemId.NOTIFICATIONS -> {
                                runCatching {
                                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                }
                            }
                        }
                    },
                    modifier = Modifier.tabEntrance(2)
                )

                // ── 3. Step 01 · 获取内容 ──
                V19FlushCard(t = t, modifier = Modifier.tabEntrance(3)) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val (szBadgeText, szBadgeTone) = when {
                            !shizukuMode -> "默认通道" to BadgeTone.NEUTRAL
                            shizukuStatus == ShizukuStatus.READY -> "Shizuku 已就绪" to BadgeTone.OK
                            shizukuStatus == ShizukuStatus.PERMISSION_REQUIRED -> "待授权 Shizuku" to BadgeTone.WARN
                            shizukuStatus == ShizukuStatus.NOT_RUNNING -> "Shizuku 未运行" to BadgeTone.WARN
                            else -> "Shizuku 不可用" to BadgeTone.ERR
                        }
                        StepCardHeader(
                            stepNumber = "01",
                            title = "获取内容",
                            t = t,
                            badges = { V19MicroBadge(szBadgeText, t, tone = szBadgeTone) }
                        )

                        V19SegmentedBar(
                            options = listOf(
                                SegmentOption(false, "默认模式", "录屏 / 无障碍"),
                                SegmentOption(true, "Shizuku 模式", "静默读屏优先")
                            ),
                            selected = shizukuMode,
                            t = t,
                            onSelect = { wantShizuku ->
                                if (wantShizuku == shizukuMode) return@V19SegmentedBar
                                if (wantShizuku) {
                                    if (!isPreview && FloatingWindowService.isRunning &&
                                        ShizukuManager.getStatus(context) != ShizukuStatus.READY
                                    ) {
                                        Toast.makeText(context, "请先完成 Shizuku 授权，或停止答题模式后重新进入", Toast.LENGTH_SHORT).show()
                                        return@V19SegmentedBar
                                    }
                                    shizukuMode = true
                                    writeConfig(notifyOverlay = true) { AppConfig.saveShizukuMode(true) }
                                    if (!isPreview) ShizukuManager.refreshStatus(context)
                                } else {
                                    if (!isPreview && FloatingWindowService.isRunning &&
                                        !FloatingWindowService.isScreenCaptureAuthorized &&
                                        (!accessibilityMode || AppConfig.isVisionEnabled())
                                    ) {
                                        Toast.makeText(context, "当前会话未授权录屏，请先停止答题模式再切换", Toast.LENGTH_SHORT).show()
                                        return@V19SegmentedBar
                                    }
                                    shizukuMode = false
                                    writeConfig(notifyOverlay = true) { AppConfig.saveShizukuMode(false) }
                                }
                            }
                        )

                        if (shizukuMode) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("读屏降级", style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp))
                                Box(Modifier.width(196.dp)) {
                                    V19SegmentedBar(
                                        options = listOf(
                                            SegmentOption(true, "降级 VLM"),
                                            SegmentOption(false, "降级 OCR")
                                        ),
                                        selected = visionEnabled,
                                        t = t,
                                        compact = true,
                                        onSelect = { enableVlm ->
                                            visionEnabled = enableVlm
                                            writeConfig(notifyOverlay = true) { AppConfig.saveVisionEnabled(enableVlm) }
                                        }
                                    )
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("静默直截", style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp))
                                V19ToggleChip(
                                    label = if (shizukuForceVision) "已开：直截（跳过读屏）" else "直截（跳过读屏）",
                                    selected = shizukuForceVision,
                                    leadingDot = true,
                                    t = t,
                                    onClick = {
                                        shizukuForceVision = !shizukuForceVision
                                        writeConfig(notifyOverlay = true) {
                                            AppConfig.saveShizukuForceVision(shizukuForceVision)
                                        }
                                    }
                                )
                            }
                        } else {
                            V19SegmentedBar(
                                options = listOf(
                                    SegmentOption(false, "截图模式", "MediaProjection"),
                                    SegmentOption(true, "屏幕读取", "无障碍节点树")
                                ),
                                selected = accessibilityMode,
                                t = t,
                                onSelect = { wantA11y ->
                                    if (wantA11y == accessibilityMode) return@V19SegmentedBar
                                    if (!wantA11y && !isPreview && FloatingWindowService.isRunning &&
                                        !FloatingWindowService.isScreenCaptureAuthorized
                                    ) {
                                        Toast.makeText(context, "当前会话未授权录屏，请先停止答题模式再切换", Toast.LENGTH_SHORT).show()
                                        return@V19SegmentedBar
                                    }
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
                                }
                            )
                            if (!accessibilityMode) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "使用 VLM 视觉模型直传截图",
                                        style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp),
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    V19Switch(
                                        checked = visionEnabled,
                                        t = t,
                                        onCheckedChange = { enableVlm ->
                                            if (enableVlm && !isPreview && FloatingWindowService.isRunning &&
                                                !FloatingWindowService.isScreenCaptureAuthorized
                                            ) {
                                                Toast.makeText(context, "当前会话未授权录屏，请先停止答题模式再开启 VLM", Toast.LENGTH_SHORT).show()
                                                return@V19Switch
                                            }
                                            visionEnabled = enableVlm
                                            writeConfig(notifyOverlay = true) { AppConfig.saveVisionEnabled(enableVlm) }
                                        }
                                    )
                                }
                            }
                        }

                        // Crop mode stacked cleanly so it never overflows on 360dp / large fonts
                        val cropDisabled = !shizukuMode && accessibilityMode
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("识别区域", style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp))
                            V19SegmentedBar(
                                options = listOf(
                                    SegmentOption(AppConfig.CROP_MODE_FULL, "全屏"),
                                    SegmentOption(AppConfig.CROP_MODE_EACH, "逐题裁剪"),
                                    SegmentOption(AppConfig.CROP_MODE_ONCE, "单次固定")
                                ),
                                selected = cropMode,
                                enabled = !cropDisabled,
                                compact = true,
                                t = t,
                                onSelect = { mode ->
                                    cropMode = mode
                                    writeConfig(notifyOverlay = true) { AppConfig.saveCropMode(mode) }
                                }
                            )
                            Text(
                                text = when {
                                    cropDisabled -> "⚠ 屏幕读取模式下不可用"
                                    shizukuMode -> "单次固定同时限定读屏区域，逐题裁剪直接框选静默截屏"
                                    else -> "支持全屏识图、逐题自由框选或复用固定答题区"
                                },
                                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, letterSpacing = 0.sp)
                            )
                        }
                    }

                    V19AccordionDrawer(
                        summary = "识别题型 (${questionTypes.size}/${allQuestionTypes.size}) · 降级策略",
                        expanded = drawer01Open,
                        t = t,
                        onToggle = { drawer01Open = !drawer01Open }
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            allQuestionTypes.take(3).forEach { qt ->
                                V19ToggleChip(
                                    label = qt,
                                    selected = qt in questionTypes,
                                    t = t,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val next = if (qt in questionTypes) {
                                            if (questionTypes.size > 1) questionTypes - qt else questionTypes
                                        } else questionTypes + qt
                                        questionTypes = next
                                        writeConfig { AppConfig.saveQuestionTypes(next) }
                                    }
                                )
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            allQuestionTypes.drop(3).forEach { qt ->
                                V19ToggleChip(
                                    label = qt,
                                    selected = qt in questionTypes,
                                    t = t,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val next = if (qt in questionTypes) {
                                            if (questionTypes.size > 1) questionTypes - qt else questionTypes
                                        } else questionTypes + qt
                                        questionTypes = next
                                        writeConfig { AppConfig.saveQuestionTypes(next) }
                                    }
                                )
                            }
                        }
                        Text(
                            text = if (visionEnabled && visionModelChoices.isNotEmpty()) {
                                "遇到题图、公式图或节点不完整时自动静默降级至 VLM 视觉模型。"
                            } else {
                                "遇到题图、公式图或节点不完整时自动静默降级至本地 OCR。"
                            },
                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, letterSpacing = 0.sp)
                        )
                    }
                }

                // ── 4. Step 02 · 模型与模式 ──
                V19FlushCard(t = t, modifier = Modifier.tabEntrance(4)) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StepCardHeader(
                            stepNumber = "02",
                            title = "模型与模式",
                            t = t,
                            badges = {
                                if (sameModelDirect) V19MicroBadge("同模型直答", t, tone = BadgeTone.OK)
                                if (modelConfigured && !llmSupportsTools) V19MicroBadge("无 Tools", t, tone = BadgeTone.WARN)
                            },
                            trailingLink = "管理厂商 ›",
                            onTrailingClick = { onNavigateTab(AppTab.MODELS) }
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            V19SelectionTile(
                                topLabel = "主推理 LLM",
                                value = effectiveLlmId,
                                subtitle = effectiveLlmProvider,
                                t = t,
                                onClick = {
                                    if (allModelChoices.isEmpty()) onNavigateTab(AppTab.MODELS)
                                    else activeSheet = HomeSheet.LLM
                                },
                                modifier = Modifier.weight(1f)
                            )
                            V19SelectionTile(
                                topLabel = "视觉 VLM",
                                value = effectiveVlmChoice?.modelId ?: "关闭",
                                subtitle = effectiveVlmChoice?.providerName ?: "仅本地 OCR",
                                t = t,
                                onClick = {
                                    if (visionModelChoices.isEmpty()) onNavigateTab(AppTab.MODELS)
                                    else activeSheet = HomeSheet.VLM
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    val formattedTemp = String.format(Locale.US, "%.1f", llmTemperature)
                    V19AccordionDrawer(
                        summary = "思考 ${formatReasoningLevelLabel(reasoningLevel)} · 温度 $formattedTemp · 快捷栏 (${quickModes.size}/6)",
                        expanded = drawer02Open,
                        t = t,
                        onToggle = { drawer02Open = !drawer02Open }
                    ) {
                        Text("全局深度思考强度 (Reasoning Effort · 5 档)", style = DW.LabelSmall.copy(color = t.osv))
                        V19SegmentedBar(
                            options = listOf(
                                SegmentOption(AppConfig.REASONING_OFF, "关闭"),
                                SegmentOption(AppConfig.REASONING_LOW, "Low"),
                                SegmentOption(AppConfig.REASONING_MEDIUM, "Med"),
                                SegmentOption(AppConfig.REASONING_HIGH, "High"),
                                SegmentOption(AppConfig.REASONING_MAX, "Max")
                            ),
                            selected = reasoningLevel,
                            compact = true,
                            t = t,
                            onSelect = { level ->
                                reasoningLevel = level
                                writeConfig(notifyOverlay = true) { AppConfig.saveReasoningEffortLevel(level) }
                            }
                        )

                        Column {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("全局温度 (Temperature)", style = DW.LabelSmall.copy(color = t.osv))
                                V19MicroBadge(formattedTemp, t, tone = BadgeTone.ACCENT, mono = true)
                            }
                            Slider(
                                value = llmTemperature.toFloat(),
                                onValueChange = { raw ->
                                    val snapped = kotlin.math.round(raw * 10.0) / 10.0
                                    llmTemperature = snapped.coerceIn(0.0, 2.0)
                                    writeConfig { AppConfig.saveLlmTemperature(llmTemperature) }
                                },
                                valueRange = 0f..2f,
                                steps = 19,
                                colors = SliderDefaults.colors(
                                    thumbColor = t.p,
                                    activeTrackColor = t.p,
                                    inactiveTrackColor = t.to
                                )
                            )
                        }

                        Text("长按悬浮球快捷面板自定义 (Window B)", style = DW.LabelSmall.copy(color = t.osv))
                        val quickItems = listOf(
                            AppConfig.QUICK_MODE_VLM to "VLM 视觉",
                            AppConfig.QUICK_MODE_SEARCH to "联网搜索",
                            AppConfig.QUICK_MODE_THINKING to "深度思考",
                            AppConfig.QUICK_MODE_RECORD to "录制模式",
                            AppConfig.QUICK_MODE_MULTI_IMAGE to "多图采集",
                            AppConfig.QUICK_MODE_FORCE_SHOT to "直截 (Shizuku)"
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            quickItems.forEach { (id, label) ->
                                val isOn = id in quickModes
                                V19ToggleChip(
                                    label = label,
                                    selected = isOn,
                                    t = t,
                                    onClick = {
                                        if (isOn && quickModes.size <= 1) {
                                            Toast.makeText(context, "快捷面板至少保留 1 项功能", Toast.LENGTH_SHORT).show()
                                            return@V19ToggleChip
                                        }
                                        val next = if (isOn) quickModes - id else quickModes + id
                                        quickModes = next
                                        writeConfig(notifyOverlay = true) { AppConfig.saveQuickModes(next) }
                                    }
                                )
                            }
                        }
                    }
                }

                // ── 5. Step 03 · 扩展能力 ──
                V19FlushCard(t = t, modifier = Modifier.tabEntrance(5)) {
                    val (extBadgeText, extBadgeTone) = when {
                        !llmSupportsTools -> "已旁路" to BadgeTone.WARN
                        searchGlobalEnabled && (activeSearchProvider != null || enabledMcpServers.isNotEmpty()) ->
                            (if (McpRegistry.isClientReady()) "MCP 就绪" else "搜索就绪") to BadgeTone.OK
                        else -> "已暂停" to BadgeTone.NEUTRAL
                    }
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StepCardHeader(
                            stepNumber = "03",
                            title = "扩展能力",
                            t = t,
                            badges = { V19MicroBadge(extBadgeText, t, tone = extBadgeTone) },
                            trailingLink = "全部扩展 ›",
                            onTrailingClick = { onNavigateTab(AppTab.EXTENSIONS) }
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            V19SelectionTile(
                                topLabel = "联网搜索",
                                value = activeSearchProvider?.name ?: "已关闭",
                                subtitle = if (activeSearchProvider != null) "默认源 · 点击切换" else "点击选择默认搜索源",
                                highlighted = searchGlobalEnabled && activeSearchProvider != null && llmSupportsTools,
                                monoValue = false,
                                t = t,
                                onClick = {
                                    if (enabledSearchProviders.isEmpty()) onNavigateTab(AppTab.EXTENSIONS)
                                    else activeSheet = HomeSheet.SEARCH
                                },
                                modifier = Modifier.weight(1f)
                            )
                            V19SelectionTile(
                                topLabel = "外部 MCP",
                                value = if (enabledMcpServers.isEmpty()) "预留接口" else "${enabledMcpServers.size} 个已配置",
                                subtitle = if (enabledMcpServers.isNotEmpty()) {
                                    enabledMcpServers.joinToString(" · ") { it.name }
                                } else {
                                    if (McpRegistry.isClientReady()) "点击管理 MCP" else "接口就绪 · 待接入协议"
                                },
                                highlighted = searchGlobalEnabled && enabledMcpServers.isNotEmpty() && McpRegistry.isClientReady(),
                                trailingHint = "›",
                                monoValue = false,
                                t = t,
                                onClick = { onNavigateTab(AppTab.EXTENSIONS) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    val policyLabel = if (toolPolicy == McpToolPolicy.AUTO) "按需自动调用" else "仅不确定时调用"
                    V19AccordionDrawer(
                        summary = "调用策略：$policyLabel · 总开关${if (searchGlobalEnabled) "开" else "关"}",
                        expanded = drawer03Open,
                        t = t,
                        onToggle = { drawer03Open = !drawer03Open }
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("启用全局工具调用 (Function Calling)", style = DW.BodySmall.copy(color = t.ob, fontSize = 12.sp))
                            V19Switch(
                                checked = searchGlobalEnabled,
                                t = t,
                                onCheckedChange = { enabled ->
                                    searchGlobalEnabled = enabled
                                    writeConfig(notifyOverlay = true) { WebSearchStorage.saveSearchEnabled(enabled) }
                                }
                            )
                        }
                        V19SegmentedBar(
                            options = listOf(
                                SegmentOption(McpToolPolicy.AUTO, "按需自动调用"),
                                SegmentOption(McpToolPolicy.UNCERTAIN, "仅不确定时调用")
                            ),
                            selected = toolPolicy,
                            compact = true,
                            t = t,
                            onSelect = { policy ->
                                toolPolicy = policy
                                if (!isPreview) McpServerStorage.saveToolPolicy(policy)
                            }
                        )
                        if (mcpServers.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                mcpServers.forEach { server ->
                                    V19ToggleChip(
                                        label = server.name,
                                        selected = server.enabled,
                                        t = t,
                                        onClick = {
                                            if (!isPreview) {
                                                McpServerStorage.setServerEnabled(server.id, !server.enabled)
                                                mcpServers = McpServerStorage.getServers()
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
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
                                    !modelConfigured -> onNavigateTab(AppTab.MODELS)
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
        )

        // ── Bottom Sheet Pickers ──
        when (activeSheet) {
            HomeSheet.LLM -> {
                V19SheetDialog(
                    title = "选择主推理模型 (LLM)",
                    t = t,
                    onDismiss = { activeSheet = null }
                ) {
                    allModelChoices.forEach { choice ->
                        val selected = choice.modelId == effectiveLlmChoice?.modelId &&
                            choice.providerId == effectiveLlmChoice.providerId
                        SheetChoiceRow(
                            title = choice.modelId,
                            subtitle = buildString {
                                append(choice.providerName)
                                if (!choice.supportsTools) append(" · 不支持 Tools")
                                if (choice.isVision) append(" · 支持视觉")
                            },
                            selected = selected,
                            monoTitle = true,
                            t = t,
                            onClick = {
                                llmModel = choice.modelId
                                llmProviderId = choice.providerId
                                writeConfig {
                                    AppConfig.saveModelName(choice.modelId)
                                    AppConfig.saveLlmProviderId(choice.providerId)
                                }
                                activeSheet = null
                            }
                        )
                    }
                }
            }
            HomeSheet.VLM -> {
                V19SheetDialog(
                    title = "选择视觉模型 (VLM)",
                    t = t,
                    onDismiss = { activeSheet = null }
                ) {
                    SheetChoiceRow(
                        title = "关闭视觉模型",
                        subtitle = "仅使用本地 OCR 识别文字",
                        selected = !visionEnabled,
                        monoTitle = false,
                        t = t,
                        onClick = {
                            visionEnabled = false
                            writeConfig(notifyOverlay = true) { AppConfig.saveVisionEnabled(false) }
                            activeSheet = null
                        }
                    )
                    visionModelChoices.forEach { choice ->
                        val selected = visionEnabled &&
                            choice.modelId == effectiveVlmChoice?.modelId &&
                            choice.providerId == effectiveVlmChoice.providerId
                        SheetChoiceRow(
                            title = choice.modelId,
                            subtitle = choice.providerName,
                            selected = selected,
                            monoTitle = true,
                            t = t,
                            onClick = {
                                if (!isPreview && FloatingWindowService.isRunning &&
                                    !shizukuMode && !FloatingWindowService.isScreenCaptureAuthorized
                                ) {
                                    Toast.makeText(context, "当前会话未授权录屏，请先停止答题模式再开启 VLM", Toast.LENGTH_SHORT).show()
                                    return@SheetChoiceRow
                                }
                                vlmModel = choice.modelId
                                vlmProviderId = choice.providerId
                                visionEnabled = true
                                writeConfig(notifyOverlay = true) {
                                    AppConfig.saveVisionModelName(choice.modelId)
                                    AppConfig.saveVlmProviderId(choice.providerId)
                                    AppConfig.saveVisionEnabled(true)
                                }
                                activeSheet = null
                            }
                        )
                    }
                }
            }
            HomeSheet.SEARCH -> {
                V19SheetDialog(
                    title = "选择默认联网搜索源",
                    t = t,
                    onDismiss = { activeSheet = null }
                ) {
                    SheetChoiceRow(
                        title = "关闭联网搜索",
                        subtitle = "答题时不调用外部搜索引擎",
                        selected = activeSearchProvider == null,
                        monoTitle = false,
                        t = t,
                        onClick = {
                            selectedSearchName = "关闭"
                            searchGlobalEnabled = false
                            writeConfig(notifyOverlay = true) {
                                AppConfig.saveWebSearchProvider("关闭")
                                WebSearchStorage.saveSearchEnabled(false)
                            }
                            activeSheet = null
                        }
                    )
                    enabledSearchProviders.forEach { sp ->
                        val selected = activeSearchProvider?.id == sp.id
                        SheetChoiceRow(
                            title = sp.name,
                            subtitle = sp.apiHost.ifBlank { sp.url }.ifBlank { "内置搜索源" },
                            selected = selected,
                            monoTitle = false,
                            t = t,
                            onClick = {
                                selectedSearchName = sp.name
                                searchGlobalEnabled = true
                                writeConfig(notifyOverlay = true) {
                                    AppConfig.saveWebSearchProvider(sp.name)
                                    WebSearchStorage.saveSearchEnabled(true)
                                }
                                activeSheet = null
                            }
                        )
                    }
                }
            }
            null -> Unit
        }
    }
}

// =============================================================================
// Home Sub-Composables
// =============================================================================

@Composable
private fun HomeHeroCard(
    t: Th,
    isRunning: Boolean,
    modelConfigured: Boolean,
    allPermissionsReady: Boolean,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgBrush = when {
        isRunning -> Brush.linearGradient(listOf(Color(0xFF2D8A56), Color(0xFF4BB574)), Offset.Zero, Offset(900f, 360f))
        !modelConfigured -> Brush.linearGradient(listOf(Color(0xFF7C7E85), Color(0xFF999BA3)), Offset.Zero, Offset(900f, 360f))
        else -> Brush.linearGradient(listOf(t.p, t.pe), Offset.Zero, Offset(900f, 360f))
    }
    val fg = when {
        isRunning || !modelConfigured -> Color.White
        else -> t.p.contrastOnColor()
    }
    val statusDotColor = when {
        isRunning -> Color(0xFF7CF7A0)
        !modelConfigured -> Color(0xFFF87171)
        allPermissionsReady -> fg
        else -> Color(0xFFFCD34D)
    }
    val statusLabel = when {
        isRunning -> "运行中"
        !modelConfigured -> "未配置"
        allPermissionsReady -> "就绪"
        else -> "待授权"
    }
    val shape = RoundedCornerShape(24.dp)

    Row(
        modifier
            .fillMaxWidth()
            .shadow(if (!modelConfigured && !isRunning) 0.dp else 10.dp, shape, spotColor = Color.Black.copy(alpha = 0.22f))
            .clip(shape)
            .background(bgBrush)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(fg.copy(alpha = 0.20f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isRunning) "■" else "▶",
                style = DW.TitleMedium.copy(color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = when {
                    isRunning -> "答题悬浮窗运行中"
                    !modelConfigured -> "请先配置模型与密钥"
                    else -> "开启答题模式"
                },
                style = DW.TitleMedium.copy(color = fg, fontSize = 16.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = DW.LabelSmall.copy(color = fg.copy(alpha = 0.90f), fontSize = 11.sp, letterSpacing = 0.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(fg.copy(alpha = 0.18f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            V19StatusDot(statusDotColor, size = 6.dp)
            Text(
                text = statusLabel,
                style = DW.LabelSmall.copy(color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

@Composable
private fun HomePermissionCard(
    t: Th,
    readiness: HomeReadinessSummary,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onItemAction: (ReadinessItemId) -> Unit,
    modifier: Modifier = Modifier
) {
    val chevRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 420f),
        label = "permChev"
    )
    val warnBg = if (!readiness.allReady) t.warnColor().copy(alpha = 0.12f) else null
    val border = if (!readiness.allReady) t.warnColor().copy(alpha = 0.36f) else t.hairlineBorder()

    V19FlushCard(
        t = t,
        cornerRadius = 16.dp,
        borderColor = border,
        backgroundColor = warnBg,
        modifier = modifier
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpand)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V19StatusDot(if (readiness.allReady) t.ok else t.warnColor(), size = 7.dp)
                Text(
                    text = if (readiness.allReady) {
                        "运行环境就绪 (${readiness.readyCount}/${readiness.totalCount})"
                    } else {
                        "运行环境待检查 (${readiness.readyCount}/${readiness.totalCount})"
                    },
                    style = DW.LabelMedium.copy(color = t.ob, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (expanded) "收起" else "详情", style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp))
                Text(
                    "▾",
                    style = DW.LabelMedium.copy(color = t.osv),
                    modifier = Modifier.graphicsLayer { rotationZ = chevRot }
                )
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 420f)) + fadeIn(tween(180)),
            exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 500f)) + fadeOut(tween(140))
        ) {
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider(color = t.hairlineBorder(), thickness = 0.5.dp)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    readiness.items.forEach { item ->
                        val tone = when (item.severity) {
                            ReadinessSeverity.OK -> BadgeTone.OK
                            ReadinessSeverity.WARN -> BadgeTone.WARN
                            ReadinessSeverity.ERR -> BadgeTone.ERR
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.title,
                                style = DW.BodySmall.copy(color = t.ob, fontSize = 12.sp),
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                V19MicroBadge(item.badgeText, t, tone = tone)
                                if (item.actionLabel != null) {
                                    V19ActionButton(
                                        text = item.actionLabel,
                                        t = t,
                                        primary = true,
                                        onClick = { onItemAction(item.id) }
                                    )
                                }
                            }
                        }
                    }
                    if (!readiness.note.isNullOrBlank()) {
                        HorizontalDivider(color = t.hairlineBorder().copy(alpha = 0.6f), thickness = 0.5.dp)
                        Text(
                            text = "注：${readiness.note}",
                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, lineHeight = 15.sp, letterSpacing = 0.sp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepCardHeader(
    stepNumber: String,
    title: String,
    t: Th,
    badges: @Composable () -> Unit = {},
    trailingLink: String? = null,
    onTrailingClick: (() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(t.pc)
                    .border(1.dp, t.p.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stepNumber,
                    style = DW.LabelSmall.copy(
                        color = t.p,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 0.sp
                    )
                )
            }
            Text(
                text = title,
                style = DW.TitleMedium.copy(color = t.ob, fontSize = 14.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            badges()
        }
        if (!trailingLink.isNullOrBlank() && onTrailingClick != null) {
            Text(
                text = trailingLink,
                style = DW.LabelMedium.copy(color = t.p, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onTrailingClick
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp)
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
