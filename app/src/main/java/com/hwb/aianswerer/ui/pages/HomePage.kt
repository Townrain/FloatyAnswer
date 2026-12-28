package com.hwb.aianswerer.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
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
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.ui.components.*
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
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
    val bgGradient = Brush.linearGradient(
        listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
        start = Offset(0f, 0f), end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
    )

    val scrollState = rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(scrollState, estimatedLargeTitleHeight = 68.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 4.dp
    val expandedMenu = remember { mutableStateOf<String?>(null) }

    // Shared capture mode state — SettingsCard and CaptureModeCard both observe this
    val captureMode = remember {
        mutableStateOf(if (isPreview) "截图模式" else if (AppConfig.isAccessibilityCaptureMode()) "屏幕读取" else "截图模式")
    }
    val shizukuMode = remember { mutableStateOf(if (isPreview) false else AppConfig.isShizukuModeEnabled()) }

    LaunchedEffect(modeSyncVersion) {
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
    val enabledProviders: List<com.hwb.aianswerer.providers.LocalProviderConfig> = remember(resumeVersion) {
        if (isPreview) emptyList() else ProviderStorage.getEnabledProvidersFromUserConfigs()
    }
    val modelConfigured = isPreview || enabledProviders.any { it.apiKey.isNotBlank() && it.selectedModels.any { m -> m.isNotBlank() } }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop).background(bgGradient)) {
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
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f).tabEntrance(0),
            compactTitleContent = { HomeBrandTitle(t, compact = true) },
            largeTitleContent = {
                HomeBrandTitle(t, compact = false, modifier = Modifier.fillMaxWidth())
            }
        )
    }
}
