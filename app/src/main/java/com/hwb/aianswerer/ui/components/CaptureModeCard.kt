package com.hwb.aianswerer.ui.components

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.ScreenReaderService
import com.hwb.aianswerer.capture.shizuku.ShizukuManager
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.theme.*

@Composable
internal fun CaptureModeCard(
    t: Th,
    scrollState: androidx.compose.foundation.ScrollState,
    captureMode: MutableState<String>,
    shizukuMode: MutableState<Boolean> = remember { mutableStateOf(AppConfig.isShizukuModeEnabled()) }
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isPreview = LocalInspectionMode.current
    val pageActive = LocalTabPageActive.current
    // 只在主页活动时订阅配置修订号：失活期间其他页面的写入不会让屏外卡片重组。
    val configRevision = if (pageActive) ConfigRevision.current else 0
    // 记录本卡片自己写入后的修订号：本地选择已即时生效，跳过回读避免“降级 VLM”在配置不完整时被重置。
    val handledRevision = remember { mutableIntStateOf(-1) }
    var isAccessibilityEnabled by remember {
        mutableStateOf(if (isPreview) false else runCatching { ScreenReaderService.isAccessibilityServiceEnabled(context) }.getOrDefault(false))
    }
    val shizukuStatus by ShizukuManager.status.collectAsState()
    var vlmFallbackEnabled by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionEnabled()) }
    var vlmConfigured by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionConfigValid()) }

    fun writeConfig(block: () -> Unit) {
        block()
        handledRevision.intValue = ConfigRevision.current
    }

    // 切回主页时刷新系统状态与 VLM 状态（常驻页面切 Tab 不会触发 Activity ON_RESUME）。
    LaunchedEffect(pageActive) {
        if (isPreview || !pageActive) return@LaunchedEffect
        isAccessibilityEnabled = ScreenReaderService.isAccessibilityServiceEnabled(context)
        ShizukuManager.refreshStatus(context)
        vlmFallbackEnabled = AppConfig.isVisionEnabled()
        vlmConfigured = AppConfig.isVisionConfigValid()
        handledRevision.intValue = ConfigRevision.current
    }

    // 主页活动期间响应外部配置写入（如悬浮窗快捷面板切换 visionEnabled）；本卡片自己的写入跳过回读。
    LaunchedEffect(configRevision) {
        if (isPreview || !pageActive || configRevision == handledRevision.intValue) return@LaunchedEffect
        vlmFallbackEnabled = AppConfig.isVisionEnabled()
        vlmConfigured = AppConfig.isVisionConfigValid()
        handledRevision.intValue = ConfigRevision.current
    }

    // Re-check accessibility status when returning from system settings
    DisposableEffect(lifecycleOwner) {
        ShizukuManager.init(context)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAccessibilityEnabled = ScreenReaderService.isAccessibilityServiceEnabled(context)
                ShizukuManager.refreshStatus(context)
                vlmFallbackEnabled = AppConfig.isVisionEnabled()
                vlmConfigured = AppConfig.isVisionConfigValid()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            .background(Brush.verticalGradient(listOf(t.gt, t.gdp), endY = Float.POSITIVE_INFINITY), RoundedCornerShape(CardR))
            .border(1.dp, t.gb, RoundedCornerShape(CardR))
            .padding(CardPad)
    ) {
        Column {
            Text("运行模式", style = DW.TitleMedium.copy(color = t.ob))
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    SelectChip("默认模式", selected = !shizukuMode.value, t) {
                        if (shizukuMode.value && !isPreview && FloatingWindowService.isRunning &&
                            !FloatingWindowService.isScreenCaptureAuthorized &&
                            (captureMode.value == "截图模式" || AppConfig.isVisionEnabled())
                        ) {
                            Toast.makeText(
                                context,
                                "当前会话未授权录屏，请先停止答题模式再切换",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@SelectChip
                        }
                        shizukuMode.value = false
                        writeConfig { AppConfig.saveShizukuMode(false) }
                    }
                }
                Box(Modifier.weight(1f)) {
                    SelectChip("Shizuku 模式", selected = shizukuMode.value, t) {
                        if (!isPreview && FloatingWindowService.isRunning &&
                            ShizukuManager.getStatus(context) != ShizukuStatus.READY
                        ) {
                            Toast.makeText(
                                context,
                                "请先完成 Shizuku 授权，或停止答题模式后重新进入",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@SelectChip
                        }
                        shizukuMode.value = true
                        writeConfig { AppConfig.saveShizukuMode(true) }
                        ShizukuManager.refreshStatus(context)
                        vlmFallbackEnabled = AppConfig.isVisionEnabled()
                        vlmConfigured = AppConfig.isVisionConfigValid()
                    }
                }
            }

            HorizontalDivider(
                color = t.ac.copy(alpha = 0.15f),
                thickness = 0.5.dp,
                modifier = Modifier.padding(vertical = 14.dp)
            )

            if (!shizukuMode.value) {
                // ── 默认模式：截图 (OCR/VLM) 或 无障碍屏幕读取 ──
                Text("题目识别方式", style = DW.BodySmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("截图模式", "屏幕读取").forEach { mode ->
                        key(mode) {
                            Box(Modifier.weight(1f)) {
                                SelectChip(mode, selected = captureMode.value == mode, t) {
                                    if (mode == "截图模式" && !isPreview &&
                                        FloatingWindowService.isRunning &&
                                        !FloatingWindowService.isScreenCaptureAuthorized
                                    ) {
                                        Toast.makeText(
                                            context,
                                            "当前会话未授权录屏，请先停止答题模式再切换",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@SelectChip
                                    }
                                    captureMode.value = mode
                                    writeConfig {
                                        AppConfig.saveCaptureMode(
                                            if (mode == "屏幕读取") AppConfig.CAPTURE_MODE_ACCESSIBILITY
                                            else AppConfig.CAPTURE_MODE_SCREENSHOT
                                        )
                                    }
                                    isAccessibilityEnabled = ScreenReaderService.isAccessibilityServiceEnabled(context)
                                }
                            }
                        }
                    }
                }
                if (captureMode.value == "屏幕读取") {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(if (isAccessibilityEnabled) t.ok else t.err))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (isAccessibilityEnabled) "无障碍服务: 已启用" else "无障碍服务: 未启用",
                            style = DW.BodySmall.copy(color = if (isAccessibilityEnabled) t.ok else t.err)
                        )
                    }
                    if (!isAccessibilityEnabled) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "请在系统设置中开启 FloatyAnswer 的无障碍服务 →",
                            style = DW.BodySmall.copy(color = t.p),
                            modifier = Modifier.clickable {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        )
                    }
                }
            } else {
                // ── Shizuku 模式：读屏优先 → 失败/含图自动降级 VLM 或 OCR ──
                val (statusDotColor, statusText) = when (shizukuStatus) {
                    ShizukuStatus.READY -> t.ok to "Shizuku: 已就绪（免录屏弹窗 · 智能读屏）"
                    ShizukuStatus.PERMISSION_REQUIRED -> t.p to "Shizuku: 服务已运行，待授权"
                    ShizukuStatus.NOT_RUNNING -> t.err to "Shizuku: 服务未启动（重启手机后需重开）"
                    ShizukuStatus.NOT_INSTALLED -> t.err to "Shizuku: 未安装"
                    ShizukuStatus.UNSUPPORTED_VERSION -> t.err to "Shizuku: 版本过低，请更新至 v11+"
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(statusDotColor))
                    Spacer(Modifier.width(8.dp))
                    Text(statusText, style = DW.BodySmall.copy(color = statusDotColor))
                }

                when (shizukuStatus) {
                    ShizukuStatus.PERMISSION_REQUIRED -> {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "点击一键授权 Shizuku →",
                            style = DW.BodySmall.copy(color = t.p),
                            modifier = Modifier.clickable {
                                ShizukuManager.requestPermission(context) { granted ->
                                    if (!granted) {
                                        Toast.makeText(context, "未获得 Shizuku 授权，可在 Shizuku 应用中手动开启", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        )
                    }
                    ShizukuStatus.NOT_RUNNING -> {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "打开 Shizuku 启动无线调试服务 →",
                            style = DW.BodySmall.copy(color = t.p),
                            modifier = Modifier.clickable {
                                if (!ShizukuManager.openShizukuApp(context)) {
                                    Toast.makeText(context, "无法拉起 Shizuku，请手动打开", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                    ShizukuStatus.NOT_INSTALLED -> {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "请先安装并启动 Shizuku，或切回「默认模式」直接使用",
                            style = DW.BodySmall.copy(color = t.osv)
                        )
                    }
                    else -> Unit
                }

                Spacer(Modifier.height(14.dp))
                Text("读屏失败 / 检测到题图时的降级方案", style = DW.BodySmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        SelectChip("降级 VLM", selected = vlmFallbackEnabled, t) {
                            vlmFallbackEnabled = true
                            writeConfig { AppConfig.saveVisionEnabled(true) }
                            vlmConfigured = AppConfig.isVisionConfigValid()
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        SelectChip("降级 OCR", selected = !vlmFallbackEnabled, t) {
                            vlmFallbackEnabled = false
                            writeConfig { AppConfig.saveVisionEnabled(false) }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                val pipelineHint = when {
                    !vlmConfigured ->
                        "尚未配置可用的视觉模型，触发降级时将自动回退到本地 OCR"
                    vlmFallbackEnabled ->
                        "优先 Shizuku 读屏（零截屏最快），失败或检测到题图自动静默截屏转 VLM"
                    else ->
                        "优先 Shizuku 读屏，读屏失败或未识出题干时自动静默截屏转本地 OCR"
                }
                Text(
                    pipelineHint,
                    style = DW.BodySmall.copy(color = if (!vlmConfigured) t.err else t.osv)
                )
            }
        }
    }

    LaunchedEffect(captureMode.value, shizukuMode.value) {
        if (shizukuMode.value || captureMode.value == "屏幕读取") {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }
}

// =============================================================================
// Preview — 截图模式（不会访问无障碍服务）
// =============================================================================
@Preview(showBackground = true, widthDp = 390)
@Composable
private fun CaptureModeCardPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1)) {
            CaptureModeCard(
                t = t,
                scrollState = rememberScrollState(),
                captureMode = remember { mutableStateOf("截图模式") }
            )
        }
    }
}
