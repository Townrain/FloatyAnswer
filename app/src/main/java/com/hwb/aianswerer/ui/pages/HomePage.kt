package com.hwb.aianswerer.ui.pages

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.ui.components.*
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.collapsingTopBarNestedScroll
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.theme.*

// =============================================================================
// Previews
// =============================================================================
@Preview(showSystemUi = true, showBackground = true, name = "主页 — Light")
@Composable private fun HomeLightPreview() = Themed { t -> HomePage(t, {}) }

@Preview(showSystemUi = true, showBackground = true, name = "主页 — Dark")
@Composable private fun HomeDarkPreview() = Themed(DH) { t -> HomePage(t, {}) }

// =============================================================================
// Home Page
// =============================================================================
@Composable
fun HomePage(t: Th, onStartClick: () -> Unit, isAnswerModeActive: Boolean = false, onStopClick: () -> Unit = {}, bottomInset: Dp = 0.dp, modeSyncVersion: Int = 0) {
    val isPreview = LocalInspectionMode.current
    val pageActive = LocalTabPageActive.current
    // 只在主页活动时订阅配置修订号：失活期间其他页面/悬浮窗的写入不会让屏外主页重组。
    val configRevision = if (pageActive) ConfigRevision.current else 0

    val scrollState = rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(scrollState, estimatedLargeTitleHeight = 68.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 4.dp
    val expandedMenu = remember { mutableStateOf<String?>(null) }
    // 主页失活后整页被平移到屏外，但模型下拉是独立 Popup 窗口，必须主动收起，避免残留浮层。
    LaunchedEffect(pageActive) {
        if (!pageActive) expandedMenu.value = null
    }

    // Shared capture mode state — SettingsCard and CaptureModeCard both observe this
    val captureMode = remember {
        mutableStateOf(if (isPreview) "截图模式" else if (AppConfig.isAccessibilityCaptureMode()) "屏幕读取" else "截图模式")
    }
    val shizukuMode = remember { mutableStateOf(if (isPreview) false else AppConfig.isShizukuModeEnabled()) }

    // 常驻页面切回主页不会触发 Activity ON_RESUME：在切回主页、模式同步或配置写入后刷新本地快照。
    LaunchedEffect(pageActive, configRevision, modeSyncVersion) {
        if (isPreview || !pageActive) return@LaunchedEffect
        shizukuMode.value = AppConfig.isShizukuModeEnabled()
        captureMode.value = if (AppConfig.isAccessibilityCaptureMode()) "屏幕读取" else "截图模式"
    }

    // 从设置页返回时强制刷新模型菜单数据与 Shizuku 模式状态
    var resumeVersion by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeVersion++
                shizukuMode.value = AppConfig.isShizukuModeEnabled()
                captureMode.value = if (AppConfig.isAccessibilityCaptureMode()) "屏幕读取" else "截图模式"
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 检查是否已配置语言模型（最基础需求：有已启用且选了模型的厂商）
    // 检查是否已配置语言模型 — 同时需要 API Key 和至少一个选中模型，
    // 少一样都会让 CTA 按钮灰掉，避免“点击后才弹“请先配置模型”的两步赛男人体验
    // 模型面板与 CTA 共用同一次读取，切页首帧不再重复解密 API Key
    // 厂商配置在独立 Activity 中修改，返回时由 ON_RESUME（resumeVersion）触发重读；
    // 不把切 Tab 的 pageActive / configRevision 放进 key，避免每次切回主页都重复解密 API Key。
    val enabledProviders: List<com.hwb.aianswerer.providers.LocalProviderConfig> = remember(resumeVersion) {
        if (isPreview) emptyList() else ProviderStorage.getEnabledProvidersFromUserConfigs()
    }
    val modelConfigured = isPreview || enabledProviders.any { it.apiKey.isNotBlank() && it.selectedModels.any { m -> m.isNotBlank() } }

    Box(Modifier.fillMaxSize()) {
        // 独立预览（无 AppTabsHost 提供 topBackdrop）时补画同款渐变底板；真实 App 内由共享底板绘制，不重复。
        PageBackground(topBackdrop, t)
        // 背景渐变由 AppTabsHost 共享静态底板常驻绘制；页面根节点保持透明，整页横移时不会出现底色接缝。
        // 顶部采集层在 AppTabsHost 中通过 topBackdrop.onDraw 先补画同款渐变再录页面内容。
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop)) {
            Column(
                Modifier.fillMaxSize()
                    .collapsingTopBarNestedScroll(topBarState)
                    .verticalScroll(scrollState)
                    .padding(top = contentTopPadding)
            ) {
                Box(Modifier.zIndex(12f).tabEntrance(1)) { key(resumeVersion) { MergedCard(t, expandedMenu, enabledProviders) } }
                Spacer(Modifier.height(16.dp))
                Box(Modifier.zIndex(1f).tabEntrance(2)) { SettingsCard(t, captureMode, shizukuMode) }
                Spacer(Modifier.height(16.dp))
                Box(Modifier.fillMaxWidth().tabEntrance(3)) {
                    CaptureModeCard(t, scrollState, captureMode, shizukuMode)
                }
                // CTA 按钮高度预留空间
                Spacer(Modifier.height(80.dp + bottomInset))
            }
            CtaBar(t, Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset).tabEntrance(4), onStartClick, isAnswerModeActive, onStopClick, hasModel = modelConfigured)
        }
        CollapsingTopAppBar(
            t = t,
            title = "FloatyAnswer",
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f),
            compactTitleContent = { HomeBrandTitle(t, compact = true) },
            largeTitleContent = {
                HomeBrandTitle(t, compact = false, modifier = Modifier.fillMaxWidth())
            }
        )
    }
}
