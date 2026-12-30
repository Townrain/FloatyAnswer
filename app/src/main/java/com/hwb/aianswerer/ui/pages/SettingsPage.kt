package com.hwb.aianswerer.ui.pages

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.R
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.solidCardSurface
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.LocalSubTabEntrance
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.SubTabEntranceSpec
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.rememberSubTabEntranceState
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.pages.settings.SettingsAdvancedSegment
import com.hwb.aianswerer.ui.pages.settings.SettingsDiagnosticsState
import com.hwb.aianswerer.ui.pages.settings.SettingsFloatSegment
import com.hwb.aianswerer.ui.pages.settings.SettingsOutputSegment
import com.hwb.aianswerer.ui.pages.settings.SettingsSandboxState
import com.hwb.aianswerer.ui.pages.settings.SettingsThemeSegment
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest

// =============================================================================
// Previews
// =============================================================================
@Preview(showSystemUi = true, showBackground = true, name = "设置 v1.9 — Light")
@Composable private fun SettingsLightPreview() { Themed(LH) { SettingsPage(it) } }

@Preview(showSystemUi = true, showBackground = true, name = "设置 v1.9 — Dark")
@Composable private fun SettingsDarkPreview() { Themed(DH) { SettingsPage(it) } }

private enum class SettingsSegment(val label: String, val blockCount: Int) {
    FLOAT("悬浮窗", 4),
    OUTPUT("呈现", 2),
    THEME("外观", 2),
    ADVANCED("进阶", 4)
}

// =============================================================================
// Settings Page (v1.9 — 4 Segments + Isolated Recomposition Scopes)
// =============================================================================
@Composable
fun SettingsPage(
    t: Th,
    onExportLogs: (suspend () -> Boolean)? = null,
    onOpenAbout: () -> Unit = {},
    onLanguageChanged: () -> Unit = {},
    bottomInset: Dp = 0.dp
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val pageActive = LocalTabPageActive.current
    val actionScope = rememberCoroutineScope()

    var activeSegment by rememberSaveable { mutableStateOf(SettingsSegment.FLOAT) }
    // 设置页区块是少量大卡片：单独用更慢、错峰更大的 Gentle 节奏，逐张从容落位。
    val subTabAnim = rememberSubTabEntranceState(SubTabEntranceSpec.Gentle)
    var toastMsg by remember { mutableStateOf<String?>(null) }
    val diagnostics = remember { SettingsDiagnosticsState() }
    val sandbox = remember { SettingsSandboxState() }

    // 120ms 防抖广播到运行中的悬浮窗；使用 SharedFlow 避免触发 SettingsPage 顶层重组，且切分段不中断同步
    val overlaySyncEvents = remember {
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
    LaunchedEffect(isPreview) {
        if (isPreview) return@LaunchedEffect
        overlaySyncEvents.collectLatest {
            delay(120)
            if (FloatingWindowService.isRunning) {
                context.sendBroadcast(
                    Intent(Constants.ACTION_REFRESH_SETTINGS).setPackage(context.packageName)
                )
            }
        }
    }
    val notifyFloatingSettings = remember(overlaySyncEvents) {
        { overlaySyncEvents.tryEmit(Unit); Unit }
    }

    val scrollState = rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(scrollState, estimatedLargeTitleHeight = 46.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 4.dp

    LaunchedEffect(activeSegment) {
        scrollState.scrollTo(0)
    }

    Box(Modifier.fillMaxSize()) {
        PageBackground(topBackdrop, t)
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(top = contentTopPadding, start = 16.dp, end = 16.dp, bottom = 36.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                V19SegmentedBar(
                    options = SettingsSegment.entries.map { SegmentOption(it, it.label) },
                    selected = activeSegment,
                    t = t,
                    usePrimaryContainer = true,
                    onSelect = { segment ->
                        // 切换分段时先同步复位入场时钟，新分段首帧即从上方开始依次滑入。
                        if (segment != activeSegment) subTabAnim.prepare(segment.blockCount)
                        activeSegment = segment
                    },
                    modifier = Modifier.tabEntrance(1)
                )

                CompositionLocalProvider(LocalSubTabEntrance provides subTabAnim) {
                when (activeSegment) {
                    SettingsSegment.FLOAT -> SettingsFloatSegment(
                        t = t,
                        pageActive = pageActive,
                        sandbox = sandbox,
                        onNotifyFloatingSettings = notifyFloatingSettings,
                        onToast = { toastMsg = it }
                    )
                    SettingsSegment.OUTPUT -> SettingsOutputSegment(
                        t = t,
                        pageActive = pageActive,
                        onLanguageChanged = onLanguageChanged,
                        onNotifyFloatingSettings = notifyFloatingSettings
                    )
                    SettingsSegment.THEME -> SettingsThemeSegment(
                        t = t,
                        pageActive = pageActive,
                        onToast = { toastMsg = it }
                    )
                    SettingsSegment.ADVANCED -> SettingsAdvancedSegment(
                        t = t,
                        pageActive = pageActive,
                        diagnostics = diagnostics,
                        actionScope = actionScope,
                        onExportLogs = onExportLogs,
                        onNotifyFloatingSettings = notifyFloatingSettings,
                        onToast = { toastMsg = it }
                    )
                }
                }
            }
        }

        // ── Collapsing Top Bar with About (i) Action ──
        CollapsingTopAppBar(
            t = t,
            title = stringResource(R.string.tab_settings),
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f),
            trailingAction = {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (t.isLiquidGlass) t.solidCardSurface() else t.gt)
                        .border(1.dp, if (t.isLiquidGlass) t.gb else t.hairlineBorder(), CircleShape)
                        .clickable(onClick = onOpenAbout),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        LocalIcons.Info,
                        contentDescription = "关于 FloatyAnswer",
                        tint = t.ob,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        )

        // ── Floating Toast Pill ──
        toastMsg?.let { msg ->
            LaunchedEffect(msg) { delay(2200); toastMsg = null }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp + bottomInset).zIndex(20f)) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xEB14161C))
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(msg, style = DW.LabelMedium.copy(color = Color.White, fontSize = 12.sp))
                }
            }
        }
    }
}

@Composable
internal fun Sep(t: Th) {
    if (t.isLiquidGlass) {
        // CY Liquid Glass 柔和光学虹彩分割细线
        val sheen = if (t.isLight) {
            listOf(
                Color.Transparent,
                Color(0x88FFFFFF),
                t.p.copy(alpha = 0.24f),
                Color(0x557CE2FF),
                Color(0x88FFFFFF),
                Color.Transparent
            )
        } else {
            listOf(
                Color.Transparent,
                Color(0x28FFFFFF),
                t.p.copy(alpha = 0.34f),
                Color(0x3866D9FF),
                Color(0x28FFFFFF),
                Color.Transparent
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp)
                .height(1.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Brush.horizontalGradient(sheen))
        )
    } else {
        HorizontalDivider(
            color = t.hairlineBorder(),
            thickness = 0.5.dp,
            modifier = Modifier.padding(vertical = 2.dp)
        )
    }
}
