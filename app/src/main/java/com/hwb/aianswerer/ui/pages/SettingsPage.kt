package com.hwb.aianswerer.ui.pages

import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.R
import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.api.vision.OpenAIVisionConfig
import com.hwb.aianswerer.api.vision.OpenAIVisionProvider
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.overlay.AntiScreenshotHelper
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.AppTextField
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19SheetDialog
import com.hwb.aianswerer.ui.components.V19StatusDot
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.V19ToggleChip
import com.hwb.aianswerer.ui.components.V19WarnBanner
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.solidCardSurface
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.icons.LocalIcons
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
import com.hwb.aianswerer.ui.theme.ThemeManager
import com.hwb.aianswerer.ui.theme.ThemePresets
import com.hwb.aianswerer.ui.theme.ThemeState
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.ClipboardUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

// =============================================================================
// Previews
// =============================================================================
@Preview(showSystemUi = true, showBackground = true, name = "设置 v1.9 — Light")
@Composable private fun SettingsLightPreview() { Themed(LH) { SettingsPage(it) } }

@Preview(showSystemUi = true, showBackground = true, name = "设置 v1.9 — Dark")
@Composable private fun SettingsDarkPreview() { Themed(DH) { SettingsPage(it) } }

// =============================================================================
// Internal State Types & Constants
// =============================================================================
private enum class SettingsSegment(val label: String) {
    FLOAT("悬浮窗"),
    OUTPUT("呈现"),
    THEME("外观"),
    ADVANCED("进阶")
}

private sealed class ConnTest {
    data object Idle : ConnTest()
    data object Testing : ConnTest()
    data class Ok(val ms: Int) : ConnTest()
    data class Fail(val msg: String) : ConnTest()
}

private val OUTPUT_LANGUAGES = listOf(
    "中文", "English", "Français", "Deutsch", "Español", "Português",
    "日本語 (VLM)", "한국어 (VLM)", "Русский (VLM)", "العربية (VLM)", "其他语言 (VLM)"
)

private val QUICK_OUTPUT_LANGUAGES = listOf("中文", "English", "日本語 (VLM)", "한국어 (VLM)")

// =============================================================================
// Settings Page (v1.9 — 4 Segments + Live Floating Sandbox)
// =============================================================================
@OptIn(ExperimentalLayoutApi::class)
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
    val scope = rememberCoroutineScope()
    val pageActive = LocalTabPageActive.current
    val configRevision = if (pageActive) ConfigRevision.current else 0
    val handledRevision = remember { mutableIntStateOf(-1) }

    // ── Segment navigation ──
    var activeSegment by rememberSaveable { mutableStateOf(SettingsSegment.FLOAT) }
    var sandboxDarkPaper by remember { mutableStateOf(false) }
    var sandboxCardOpen by remember { mutableStateOf(true) }
    var longPressDemoNonce by remember { mutableIntStateOf(0) }
    var showLangSheet by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }

    // ── Config-backed states ──
    var autoCopy by remember { mutableStateOf(if (isPreview) true else AppConfig.getAutoCopy()) }
    var stealthMode by remember { mutableStateOf(if (isPreview) true else AppConfig.isStealthModeEnabled()) }
    var autoExpandAnswer by remember { mutableStateOf(if (isPreview) true else AppConfig.isAutoExpandAnswerEnabled()) }
    var parallelMode by remember { mutableStateOf(if (isPreview) true else AppConfig.isParallelModeEnabled()) }
    var maxConcurrency by remember { mutableFloatStateOf(if (isPreview) 10f else AppConfig.getMaxConcurrency().toFloat()) }
    var debugLog by remember { mutableStateOf(if (isPreview) false else AppConfig.isDebugLogEnabled()) }
    var showQuestion by remember { mutableStateOf(if (isPreview) true else AppConfig.getShowAnswerCardQuestion()) }
    var showOptions by remember { mutableStateOf(if (isPreview) true else AppConfig.getShowAnswerCardOptions()) }
    var floatButtonSize by remember { mutableFloatStateOf(if (isPreview) 40f else AppConfig.getFloatButtonSize().toFloat()) }
    var floatButtonAlpha by remember { mutableFloatStateOf(if (isPreview) 0.9f else AppConfig.getFloatButtonAlpha()) }
    var floatCardAlpha by remember { mutableFloatStateOf(if (isPreview) 0.85f else AppConfig.getFloatCardAlpha()) }
    var floatIconScale by remember { mutableFloatStateOf(if (isPreview) 1.0f else AppConfig.getFloatIconScale()) }
    var longPressDuration by remember { mutableFloatStateOf(if (isPreview) 1000f else AppConfig.getLongPressDuration().toFloat()) }
    var customSystemPrompt by remember { mutableStateOf(if (isPreview) "" else AppConfig.getCustomSystemPrompt()) }
    var customVLMPrompt by remember { mutableStateOf(if (isPreview) "" else AppConfig.getCustomVLMPrompt()) }
    var outputLang by remember { mutableStateOf(if (isPreview) "中文" else AppConfig.getOutputLanguage()) }
    var appLang by remember { mutableStateOf(if (isPreview) AppConfig.LANGUAGE_ZH else AppConfig.getLanguage()) }
    var visionEnabled by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionEnabled()) }
    val darkMode = if (isPreview) 1 else ThemeState.darkMode

    // ── Diagnostics & feedback ──
    var isExporting by remember { mutableStateOf(false) }
    var llmTest by remember { mutableStateOf<ConnTest>(ConnTest.Idle) }
    var vlmTest by remember { mutableStateOf<ConnTest>(ConnTest.Idle) }
    var searchTest by remember { mutableStateOf<ConnTest>(ConnTest.Idle) }
    var llmConcurrencyTest by remember { mutableStateOf<ConnTest>(ConnTest.Idle) }
    var vlmConcurrencyTest by remember { mutableStateOf<ConnTest>(ConnTest.Idle) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    fun readConfigIntoUi() {
        autoCopy = AppConfig.getAutoCopy()
        stealthMode = AppConfig.isStealthModeEnabled()
        autoExpandAnswer = AppConfig.isAutoExpandAnswerEnabled()
        parallelMode = AppConfig.isParallelModeEnabled()
        maxConcurrency = AppConfig.getMaxConcurrency().toFloat()
        debugLog = AppConfig.isDebugLogEnabled()
        showQuestion = AppConfig.getShowAnswerCardQuestion()
        showOptions = AppConfig.getShowAnswerCardOptions()
        floatButtonSize = AppConfig.getFloatButtonSize().toFloat()
        floatButtonAlpha = AppConfig.getFloatButtonAlpha()
        floatCardAlpha = AppConfig.getFloatCardAlpha()
        floatIconScale = AppConfig.getFloatIconScale()
        longPressDuration = AppConfig.getLongPressDuration().toFloat()
        customSystemPrompt = AppConfig.getCustomSystemPrompt()
        customVLMPrompt = AppConfig.getCustomVLMPrompt()
        outputLang = AppConfig.getOutputLanguage()
        appLang = AppConfig.getLanguage()
        visionEnabled = AppConfig.isVisionEnabled()
    }

    fun writeConfig(block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
    }

    LaunchedEffect(pageActive) {
        if (!pageActive) {
            showLangSheet = false
            showImportDialog = false
            return@LaunchedEffect
        }
        if (isPreview) return@LaunchedEffect
        readConfigIntoUi()
        handledRevision.intValue = ConfigRevision.current
    }

    LaunchedEffect(configRevision) {
        if (isPreview || !pageActive || configRevision == handledRevision.intValue) return@LaunchedEffect
        readConfigIntoUi()
        handledRevision.intValue = ConfigRevision.current
    }

    // 120ms 防抖同步到正在运行的悬浮窗，拖动滑块可实时看到真机悬浮窗变化
    LaunchedEffect(
        autoCopy, stealthMode, autoExpandAnswer, parallelMode, maxConcurrency, debugLog,
        showQuestion, showOptions, floatButtonSize, floatButtonAlpha, floatCardAlpha,
        floatIconScale, longPressDuration, customSystemPrompt, customVLMPrompt, outputLang
    ) {
        if (isPreview || !FloatingWindowService.isRunning) return@LaunchedEffect
        delay(120)
        context.sendBroadcast(
            Intent(Constants.ACTION_REFRESH_SETTINGS).setPackage(context.packageName)
        )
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
                    .collapsingTopBarNestedScroll(topBarState)
                    .verticalScroll(scrollState)
                    .padding(top = contentTopPadding, start = 16.dp, end = 16.dp, bottom = 36.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // ── 4-Segment Control ──
                V19SegmentedBar(
                    options = SettingsSegment.entries.map { SegmentOption(it, it.label) },
                    selected = activeSegment,
                    t = t,
                    usePrimaryContainer = true,
                    onSelect = { activeSegment = it },
                    modifier = Modifier.tabEntrance(1)
                )

                when (activeSegment) {
                    SettingsSegment.FLOAT -> {
                        FloatingSandboxStage(
                            t = t,
                            floatSizeDp = floatButtonSize.roundToInt(),
                            floatAlpha = floatButtonAlpha,
                            cardAlpha = floatCardAlpha,
                            iconScale = floatIconScale,
                            longPressMs = longPressDuration.roundToInt(),
                            darkPaper = sandboxDarkPaper,
                            stealthMode = stealthMode,
                            autoCopy = autoCopy,
                            autoExpand = autoExpandAnswer,
                            cardOpen = sandboxCardOpen,
                            showQuestion = showQuestion,
                            showOptions = showOptions,
                            isEnglishOutput = outputLang == "English",
                            longPressDemoNonce = longPressDemoNonce,
                            onTogglePaper = { sandboxDarkPaper = !sandboxDarkPaper },
                            onTapBall = { sandboxCardOpen = !sandboxCardOpen },
                            modifier = Modifier.tabEntrance(2)
                        )

                        // 3 Quick Presets
                        val curPreset = detectFloatPreset(
                            floatButtonSize.roundToInt(),
                            (floatButtonAlpha * 100).roundToInt(),
                            (floatCardAlpha * 100).roundToInt()
                        )
                        Row(
                            Modifier.fillMaxWidth().tabEntrance(2),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                Triple("stealth", "隐秘极简", "36dp · 55%"),
                                Triple("balanced", "均衡推荐", "40dp · 90%"),
                                Triple("large", "大球醒目", "58dp · 96%")
                            ).forEach { (id, title, meta) ->
                                val selected = curPreset == id
                                val shape = RoundedCornerShape(14.dp)
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(shape)
                                        .background(if (selected) t.pc else t.gt)
                                        .border(1.dp, if (selected) t.p else t.hairlineBorder(), shape)
                                        .clickable {
                                            when (id) {
                                                "stealth" -> {
                                                    floatButtonSize = 36f; floatButtonAlpha = 0.55f
                                                    floatCardAlpha = 0.72f; floatIconScale = 0.9f
                                                }
                                                "balanced" -> {
                                                    floatButtonSize = 40f; floatButtonAlpha = 0.90f
                                                    floatCardAlpha = 0.85f; floatIconScale = 1.0f
                                                }
                                                "large" -> {
                                                    floatButtonSize = 58f; floatButtonAlpha = 0.96f
                                                    floatCardAlpha = 0.94f; floatIconScale = 1.2f
                                                }
                                            }
                                            writeConfig {
                                                AppConfig.saveFloatButtonSize(floatButtonSize.roundToInt())
                                                AppConfig.saveFloatButtonAlpha(floatButtonAlpha)
                                                AppConfig.saveFloatCardAlpha(floatCardAlpha)
                                                AppConfig.saveFloatIconScale(floatIconScale)
                                            }
                                            toastMsg = "已应用「$title」预设"
                                        }
                                        .padding(horizontal = 6.dp, vertical = 9.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        title,
                                        style = DW.LabelMedium.copy(
                                            color = if (selected) t.opc else t.ob,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        ),
                                        maxLines = 1
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        meta,
                                        style = DW.LabelSmall.copy(
                                            color = if (selected) t.opc.copy(alpha = 0.78f) else t.osv,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 9.5.sp
                                        ),
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        V19Card(t = t, modifier = Modifier.tabEntrance(3)) {
                            CardTitleRow("形态与通透度", t, trailingText = "UIConfig")
                            SettingsSliderBlock(
                                title = "悬浮球尺寸 (32–80dp)",
                                valueText = "${floatButtonSize.roundToInt()}dp",
                                value = floatButtonSize,
                                range = 32f..80f,
                                t = t,
                                onValueChange = {
                                    floatButtonSize = it
                                    writeConfig { AppConfig.saveFloatButtonSize(it.roundToInt()) }
                                }
                            )
                            Sep(t)
                            SettingsSliderBlock(
                                title = "悬浮球透明度 (10–100%)",
                                valueText = "${(floatButtonAlpha * 100).roundToInt()}%",
                                value = floatButtonAlpha,
                                range = 0.1f..1.0f,
                                t = t,
                                onValueChange = {
                                    floatButtonAlpha = it
                                    writeConfig { AppConfig.saveFloatButtonAlpha(it) }
                                }
                            )
                            Sep(t)
                            SettingsSliderBlock(
                                title = "答案卡片透明度 (10–100%)",
                                valueText = "${(floatCardAlpha * 100).roundToInt()}%",
                                value = floatCardAlpha,
                                range = 0.1f..1.0f,
                                t = t,
                                onValueChange = {
                                    floatCardAlpha = it
                                    writeConfig { AppConfig.saveFloatCardAlpha(it) }
                                }
                            )
                            Sep(t)
                            SettingsSliderBlock(
                                title = "图标缩放倍率 (0.5–2.0×)",
                                valueText = String.format(Locale.US, "%.1f×", floatIconScale),
                                value = floatIconScale,
                                range = 0.5f..2.0f,
                                t = t,
                                onValueChange = {
                                    val snapped = (it * 10f).roundToInt() / 10f
                                    floatIconScale = snapped.coerceIn(0.5f, 2.0f)
                                    writeConfig { AppConfig.saveFloatIconScale(floatIconScale) }
                                }
                            )
                        }

                        V19Card(t = t, modifier = Modifier.tabEntrance(4)) {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("长按交互手感 (300–3000ms)", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp))
                                Text(
                                    "演示时长 ↻",
                                    style = DW.LabelMedium.copy(color = t.p, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp),
                                    modifier = Modifier.clickable {
                                        longPressDemoNonce++
                                        toastMsg = "演示长按 ${longPressDuration.roundToInt()}ms 进度环"
                                    }
                                )
                            }
                            SettingsSliderBlock(
                                title = "按住多久呼出 Window B 快捷栏",
                                valueText = "${longPressDuration.roundToInt()}ms",
                                value = longPressDuration,
                                range = 300f..3000f,
                                steps = 26,
                                t = t,
                                onValueChange = {
                                    val snapped = ((it / 100f).roundToInt() * 100).coerceIn(300, 3000)
                                    longPressDuration = snapped.toFloat()
                                    writeConfig { AppConfig.saveLongPressDuration(snapped) }
                                    longPressDemoNonce++
                                }
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("300ms 灵敏", style = DW.LabelSmall.copy(color = t.osv, fontFamily = FontFamily.Monospace, fontSize = 10.sp))
                                Text("1000ms 默认", style = DW.LabelSmall.copy(color = t.osv, fontFamily = FontFamily.Monospace, fontSize = 10.sp))
                                Text("3000ms 防误触", style = DW.LabelSmall.copy(color = t.osv, fontFamily = FontFamily.Monospace, fontSize = 10.sp))
                            }
                        }
                    }

                    SettingsSegment.OUTPUT -> {
                        V19Card(t = t, modifier = Modifier.tabEntrance(2)) {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("答案输出语言", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp))
                                Text(
                                    "全部 ${OUTPUT_LANGUAGES.size} 种 ›",
                                    style = DW.LabelMedium.copy(color = t.p, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp),
                                    modifier = Modifier.clickable { showLangSheet = true }
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                QUICK_OUTPUT_LANGUAGES.forEach { lang ->
                                    V19ToggleChip(
                                        label = lang,
                                        selected = outputLang == lang,
                                        t = t,
                                        onClick = {
                                            outputLang = lang
                                            writeConfig { AppConfig.saveOutputLanguage(lang) }
                                        }
                                    )
                                }
                                if (outputLang !in QUICK_OUTPUT_LANGUAGES) {
                                    V19ToggleChip(
                                        label = outputLang,
                                        selected = true,
                                        t = t,
                                        onClick = { showLangSheet = true }
                                    )
                                }
                            }
                            if (outputLang.contains("(VLM)") && !visionEnabled) {
                                Spacer(Modifier.height(8.dp))
                                V19WarnBanner(
                                    text = "⚠ 当前所选语言标注为 (VLM)，建议在首页开启视觉模型以获得更准确的多语种识别。",
                                    t = t
                                )
                            }

                            Spacer(Modifier.height(10.dp))
                            Sep(t)
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                    Text("应用界面语言", style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
                                    Text("切换界面文案并刷新页面", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp))
                                }
                                Box(Modifier.width(150.dp)) {
                                    V19SegmentedBar(
                                        options = listOf(
                                            SegmentOption(AppConfig.LANGUAGE_ZH, "简体中文"),
                                            SegmentOption(AppConfig.LANGUAGE_EN, "English")
                                        ),
                                        selected = if (appLang == AppConfig.LANGUAGE_EN) AppConfig.LANGUAGE_EN else AppConfig.LANGUAGE_ZH,
                                        compact = true,
                                        t = t,
                                        onSelect = { code ->
                                            if (code != appLang) {
                                                appLang = code
                                                writeConfig { AppConfig.saveLanguage(code) }
                                                onLanguageChanged()
                                            }
                                        }
                                    )
                                }
                            }
                            Sep(t)
                            SettingsSwitchRow(
                                title = "自动复制纯答案",
                                subtitle = "选择题仅提取字母（如 B. 任天堂 → B）",
                                checked = autoCopy,
                                t = t,
                                onCheckedChange = {
                                    autoCopy = it
                                    writeConfig { AppConfig.saveAutoCopy(it) }
                                }
                            )
                            Sep(t)
                            val stealthDesc = if (isPreview || AntiScreenshotHelper.isSupported()) {
                                "Android 12+ 优先在截屏/录屏中隐藏悬浮窗（无黑块），并隐藏通知内容"
                            } else {
                                "隐藏悬浮窗和通知内容"
                            }
                            SettingsSwitchRow(
                                title = "防截屏保护（隐身模式）",
                                subtitle = stealthDesc,
                                checked = stealthMode,
                                t = t,
                                onCheckedChange = {
                                    stealthMode = it
                                    writeConfig { AppConfig.saveStealthMode(it) }
                                }
                            )
                        }

                        V19Card(t = t, modifier = Modifier.tabEntrance(3)) {
                            CardTitleRow("答案卡片内容", t, trailingText = "Window C / D")
                            SettingsSwitchRow(
                                title = "自动展开详情卡 (Window D)",
                                subtitle = "默认开启，关闭则停留于紧凑摘要态",
                                checked = autoExpandAnswer,
                                t = t,
                                onCheckedChange = {
                                    autoExpandAnswer = it
                                    writeConfig { AppConfig.saveAutoExpandAnswer(it) }
                                }
                            )
                            Sep(t)
                            SettingsSwitchRow(
                                title = "显示识别题干",
                                subtitle = "便于核对 OCR 或读屏是否准确",
                                checked = showQuestion,
                                t = t,
                                onCheckedChange = {
                                    showQuestion = it
                                    writeConfig { AppConfig.saveShowAnswerCardQuestion(it) }
                                }
                            )
                            Sep(t)
                            SettingsSwitchRow(
                                title = "显示选项列表",
                                subtitle = "隐藏后卡片更紧凑，专注看答案",
                                checked = showOptions,
                                t = t,
                                onCheckedChange = {
                                    showOptions = it
                                    writeConfig { AppConfig.saveShowAnswerCardOptions(it) }
                                }
                            )
                        }
                    }

                    SettingsSegment.THEME -> {
                        val currentPresetId = if (isPreview) ThemePresets.DEEP_CREAM else ThemeManager.currentPresetId
                        val builtInEntries = remember { ThemePresets.BUILT_IN.entries.toList() }

                        V19Card(t = t, modifier = Modifier.tabEntrance(2)) {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("内置主题配色 (${builtInEntries.size} 套)", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp))
                                V19MicroBadge("长按可导出 JSON", t)
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                builtInEntries.chunked(2).forEach { pair ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { (id, triple) ->
                                            val (displayName, lightTh, darkTh) = triple
                                            ThemeSwatchTile(
                                                id = id,
                                                name = displayName,
                                                previewTh = if (t.isLight) lightTh else darkTh,
                                                selected = id == currentPresetId,
                                                t = t,
                                                onSelect = { if (!isPreview) ThemeManager.selectPreset(id) },
                                                onExport = {
                                                    if (!isPreview) {
                                                        val json = ThemeManager.exportTheme(id)
                                                        if (json != null) {
                                                            ClipboardUtil.copyToClipboard(MyApplication.getAppContext(), json)
                                                            toastMsg = "已复制「$displayName」JSON 到剪贴板"
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }

                            Spacer(Modifier.height(12.dp))
                            Text("深浅色外观", style = DW.LabelSmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 6.dp))
                            V19SegmentedBar(
                                options = listOf(
                                    SegmentOption(0, "跟随系统"),
                                    SegmentOption(1, "☀ 亮色"),
                                    SegmentOption(2, "🌙 暗色")
                                ),
                                selected = darkMode,
                                t = t,
                                onSelect = { mode ->
                                    writeConfig { ThemeState.update(mode) }
                                }
                            )
                        }

                        V19Card(t = t, modifier = Modifier.tabEntrance(3)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                    Text("自定义主题 JSON", style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
                                    Text("支持导入或管理社区配色包", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp))
                                }
                                V19ActionButton(
                                    text = "+ 导入 JSON",
                                    t = t,
                                    primary = true,
                                    onClick = { showImportDialog = true }
                                )
                            }

                            val customList = if (isPreview) emptyList() else ThemeManager.customThemes.values.toList()
                            if (customList.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    customList.forEach { def ->
                                        val selected = currentPresetId == def.id
                                        val dotColor = Color(def.light.primary.toULong().toInt())
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (selected) t.pc else t.subtleSurface())
                                                .border(1.dp, if (selected) t.p else t.hairlineBorder(), RoundedCornerShape(12.dp))
                                                .clickable { ThemeManager.selectPreset(def.id) }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                V19StatusDot(dotColor, size = 10.dp)
                                                Text(
                                                    def.name,
                                                    style = DW.BodySmall.copy(
                                                        color = if (selected) t.opc else t.ob,
                                                        fontWeight = FontWeight.SemiBold
                                                    ),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                V19ActionButton(
                                                    text = "导出",
                                                    t = t,
                                                    onClick = {
                                                        val json = ThemeManager.exportTheme(def.id)
                                                        if (json != null) {
                                                            ClipboardUtil.copyToClipboard(MyApplication.getAppContext(), json)
                                                            toastMsg = "已导出「${def.name}」JSON"
                                                        }
                                                    }
                                                )
                                                V19ActionButton(
                                                    text = "删除",
                                                    t = t,
                                                    danger = true,
                                                    onClick = {
                                                        ThemeManager.removeCustomTheme(def.id)
                                                        toastMsg = "已删除「${def.name}」"
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsSegment.ADVANCED -> {
                        V19Card(t = t, modifier = Modifier.tabEntrance(2)) {
                            SettingsSwitchRow(
                                title = "多题并发答题",
                                subtitle = "批量录制与一图多题时并行请求模型",
                                checked = parallelMode,
                                t = t,
                                onCheckedChange = {
                                    parallelMode = it
                                    writeConfig { AppConfig.saveParallelMode(it) }
                                }
                            )
                            Sep(t)
                            SettingsSliderBlock(
                                title = "最大并发请求数 (1–50)",
                                valueText = "${maxConcurrency.roundToInt()} 题",
                                value = maxConcurrency,
                                range = 1f..50f,
                                enabled = parallelMode,
                                t = t,
                                onValueChange = {
                                    maxConcurrency = it
                                    writeConfig { AppConfig.saveMaxConcurrency(it.roundToInt()) }
                                }
                            )
                            if (maxConcurrency > 20f) {
                                Spacer(Modifier.height(4.dp))
                                V19WarnBanner(
                                    text = "⚠ 并发数 > 20 可能触发模型厂商 API 限流 (HTTP 429)",
                                    t = t
                                )
                            }
                        }

                        // Full 5 diagnostics preserved: LLM/VLM/Search connection + LLM/VLM concurrency
                        V19Card(t = t, modifier = Modifier.tabEntrance(3)) {
                            CardTitleRow("全局链路诊断与并发压测", t, trailingText = "${maxConcurrency.roundToInt()} 并发")
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DiagActionTile("⚡ 测试 LLM", llmTest, t, Modifier.weight(1f)) {
                                    if (llmTest is ConnTest.Testing || isPreview) return@DiagActionTile
                                    val key = AppConfig.getApiKey()
                                    val url = AppConfig.getApiUrl()
                                    if (key.isBlank()) { toastMsg = "请先在模型厂商设置中配置 LLM API Key"; return@DiagActionTile }
                                    llmTest = ConnTest.Testing
                                    scope.launch { llmTest = testConnection(url, key, "/models") }
                                }
                                DiagActionTile("⚡ 测试 VLM", vlmTest, t, Modifier.weight(1f)) {
                                    if (vlmTest is ConnTest.Testing || isPreview) return@DiagActionTile
                                    val key = AppConfig.getVisionApiKey()
                                    val url = AppConfig.getVisionBaseUrl()
                                    if (key.isBlank()) { toastMsg = "请先在视觉模型设置中配置 API Key"; return@DiagActionTile }
                                    vlmTest = ConnTest.Testing
                                    scope.launch { vlmTest = testConnection(url, key, "/models") }
                                }
                                DiagActionTile("🔍 测试搜索", searchTest, t, Modifier.weight(1f)) {
                                    if (searchTest is ConnTest.Testing || isPreview) return@DiagActionTile
                                    val enabled = WebSearchStorage.getEnabledProviders()
                                    if (enabled.isEmpty() || enabled.all { it.apiKey.isBlank() && it.requiresApiKey }) {
                                        toastMsg = "请先在扩展页启用并配置搜索服务商"; return@DiagActionTile
                                    }
                                    val provider = enabled.firstOrNull { it.apiKey.isNotBlank() } ?: enabled.first()
                                    val targetHost = provider.customApiHost?.takeIf { it.isNotBlank() } ?: provider.apiHost.ifBlank { provider.url }
                                    if (targetHost.isBlank()) { toastMsg = "${provider.name} 无需外部连接测试"; return@DiagActionTile }
                                    searchTest = ConnTest.Testing
                                    scope.launch { searchTest = testConnection(targetHost, provider.apiKey) }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DiagActionTile("🚀 LLM 并发压测", llmConcurrencyTest, t, Modifier.weight(1f), primary = true) {
                                    if (llmConcurrencyTest is ConnTest.Testing || isPreview) return@DiagActionTile
                                    val key = AppConfig.getApiKey()
                                    if (key.isBlank()) { toastMsg = "请先在模型厂商设置中配置 LLM API Key"; return@DiagActionTile }
                                    llmConcurrencyTest = ConnTest.Testing
                                    val n = maxConcurrency.roundToInt()
                                    scope.launch {
                                        llmConcurrencyTest = OpenAIClient.getInstance().testConcurrency(concurrency = n).fold(
                                            { ms -> ConnTest.Ok(ms.toInt()) },
                                            { e -> ConnTest.Fail(e.message ?: "并发测试失败") }
                                        )
                                    }
                                }
                                DiagActionTile("🚀 VLM 并发压测", vlmConcurrencyTest, t, Modifier.weight(1f), primary = true) {
                                    if (vlmConcurrencyTest is ConnTest.Testing || isPreview) return@DiagActionTile
                                    val key = AppConfig.getVisionApiKey()
                                    if (key.isBlank()) { toastMsg = "请先在视觉模型设置中配置 API Key"; return@DiagActionTile }
                                    vlmConcurrencyTest = ConnTest.Testing
                                    val n = maxConcurrency.roundToInt()
                                    scope.launch {
                                        vlmConcurrencyTest = OpenAIVisionProvider.testConcurrency(
                                            OpenAIVisionConfig.fromAppConfig(), concurrency = n
                                        ).fold(
                                            { ms -> ConnTest.Ok(ms.toInt()) },
                                            { e -> ConnTest.Fail(e.message ?: "并发测试失败") }
                                        )
                                    }
                                }
                            }
                            TestResultLine("LLM 连通", llmTest, t)
                            TestResultLine("VLM 连通", vlmTest, t)
                            TestResultLine("默认搜索", searchTest, t)
                            TestResultLine("LLM 并发", llmConcurrencyTest, t)
                            TestResultLine("VLM 并发", vlmConcurrencyTest, t)
                        }

                        V19Card(t = t, modifier = Modifier.tabEntrance(4)) {
                            CardTitleRow("自定义提示词", t, trailingText = "留空用内置模板")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(bottom = 10.dp)
                            ) {
                                listOf(
                                    "+ 极简一行解析" to "请直接给出正确答案，并用一句话说明核心依据。",
                                    "+ 标注易错陷阱" to "给出答案后，额外指出本题最容易选错的干扰项原因。",
                                    "+ 严格纯答案" to "仅输出最终答案，不要附加多余解释。"
                                ).forEach { (label, snippet) ->
                                    V19ToggleChip(
                                        label = label,
                                        selected = false,
                                        t = t,
                                        onClick = {
                                            customSystemPrompt = if (customSystemPrompt.isBlank()) snippet
                                            else "$customSystemPrompt\n$snippet"
                                            writeConfig { AppConfig.saveCustomSystemPrompt(customSystemPrompt) }
                                            toastMsg = "已填入提示词模板"
                                        }
                                    )
                                }
                            }
                            AppTextField(
                                value = customSystemPrompt,
                                onValueChange = {
                                    customSystemPrompt = it
                                    writeConfig { AppConfig.saveCustomSystemPrompt(it) }
                                },
                                label = "LLM 系统提示词",
                                placeholder = "留空使用内置答题提示词模板...",
                                singleLine = false,
                                maxLines = 5,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(10.dp))
                            AppTextField(
                                value = customVLMPrompt,
                                onValueChange = {
                                    customVLMPrompt = it
                                    writeConfig { AppConfig.saveCustomVLMPrompt(it) }
                                },
                                label = "VLM 视觉提示词",
                                placeholder = "留空使用内置图像提题模板...",
                                singleLine = false,
                                maxLines = 5,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        V19Card(t = t, modifier = Modifier.tabEntrance(4)) {
                            SettingsSwitchRow(
                                title = context.getString(R.string.debug_log_toggle),
                                subtitle = context.getString(R.string.debug_log_toggle_desc),
                                checked = debugLog,
                                t = t,
                                onCheckedChange = {
                                    debugLog = it
                                    writeConfig { AppConfig.saveDebugLogEnabled(it) }
                                    AppLog.refreshDebugState()
                                    if (it) AppLog.i("Debug", "Debug logging enabled by user")
                                }
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                V19ActionButton(
                                    text = if (isExporting) "导出中..." else "导出日志 ZIP",
                                    t = t,
                                    enabled = !isExporting,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        if (isExporting || isPreview) return@V19ActionButton
                                        isExporting = true
                                        scope.launch {
                                            val ok = onExportLogs?.invoke() ?: false
                                            isExporting = false
                                            toastMsg = if (ok) context.getString(R.string.debug_export_success)
                                            else context.getString(R.string.debug_no_logs)
                                        }
                                    }
                                )
                                V19ActionButton(
                                    text = "清理临时缓存",
                                    t = t,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        if (isPreview) return@V19ActionButton
                                        scope.launch {
                                            val freedMb = clearTempCache(context)
                                            toastMsg = if (freedMb > 0.01) {
                                                String.format(Locale.US, "已清理 %.2f MB 临时缓存", freedMb)
                                            } else {
                                                "当前暂无可清理的临时缓存"
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── Collapsing Top Bar with About (i) Action ──
        CollapsingTopAppBar(
            t = t,
            title = "设置",
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f),
            trailingAction = {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(t.gt)
                        .border(1.dp, t.hairlineBorder(), CircleShape)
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

        // ── Output Language Picker Sheet ──
        if (showLangSheet) {
            V19SheetDialog(
                title = "选择答案输出语言 (${OUTPUT_LANGUAGES.size} 种)",
                t = t,
                onDismiss = { showLangSheet = false }
            ) {
                OUTPUT_LANGUAGES.forEach { lang ->
                    SheetChoiceRow(
                        title = lang,
                        subtitle = if (lang.contains("(VLM)")) "建议配合视觉模型使用" else "本地 OCR 与视觉模型均支持",
                        selected = outputLang == lang,
                        monoTitle = false,
                        t = t,
                        onClick = {
                            outputLang = lang
                            writeConfig { AppConfig.saveOutputLanguage(lang) }
                            showLangSheet = false
                        }
                    )
                }
            }
        }

        // ── Custom Theme JSON Import Dialog ──
        if (showImportDialog) {
            CustomThemeImportDialog(
                t = t,
                onDismiss = { showImportDialog = false },
                onImported = { msg ->
                    showImportDialog = false
                    toastMsg = msg
                }
            )
        }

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

// =============================================================================
// Floating Sandbox Live Preview Stage
// =============================================================================

@Composable
private fun FloatingSandboxStage(
    t: Th,
    floatSizeDp: Int,
    floatAlpha: Float,
    cardAlpha: Float,
    iconScale: Float,
    longPressMs: Int,
    darkPaper: Boolean,
    stealthMode: Boolean,
    autoCopy: Boolean,
    autoExpand: Boolean,
    cardOpen: Boolean,
    showQuestion: Boolean,
    showOptions: Boolean,
    isEnglishOutput: Boolean,
    longPressDemoNonce: Int,
    onTogglePaper: () -> Unit,
    onTapBall: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lpProgress = remember { Animatable(0f) }
    LaunchedEffect(longPressDemoNonce) {
        if (longPressDemoNonce == 0) return@LaunchedEffect
        lpProgress.snapTo(0f)
        lpProgress.animateTo(1f, tween(durationMillis = longPressMs.coerceIn(300, 3000), easing = LinearEasing))
        delay(160)
        lpProgress.snapTo(0f)
    }

    val paperBrush = if (darkPaper) {
        Brush.linearGradient(listOf(Color(0xFF1E2026), Color(0xFF13151A)))
    } else {
        Brush.linearGradient(listOf(Color(0xFFFBF9F5), Color(0xFFEFE9DF)))
    }
    val paperLineColor = if (darkPaper) Color(0xFFE7E9EF).copy(alpha = 0.22f) else Color(0xFF2B2825).copy(alpha = 0.18f)
    val ballDp = floatSizeDp.coerceIn(32, 62).dp
    val showDetail = autoExpand || cardOpen

    V19Card(t = t, cornerRadius = 22.dp, contentPadding = 10.dp, modifier = modifier) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("悬浮窗实时画布", style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 12.5.sp))
                V19MicroBadge("${floatSizeDp}dp · ${(floatAlpha * 100).roundToInt()}%", t, mono = true)
            }
            V19ActionButton(
                text = if (darkPaper) "🌙 深色纸" else "☀ 浅色纸",
                t = t,
                onClick = onTogglePaper
            )
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(142.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(paperBrush)
                .border(
                    1.dp,
                    if (darkPaper) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.07f),
                    RoundedCornerShape(16.dp)
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            // Background simulated exam paper lines
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                listOf(0.42f, 0.78f, 0.56f, 0.68f, 0.48f).forEach { frac ->
                    Box(
                        Modifier
                            .fillMaxWidth(frac)
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(paperLineColor)
                    )
                }
            }

            if (stealthMode) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .clip(RoundedCornerShape(999.dp))
                        .background(t.ok.copy(alpha = 0.18f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        "● 防截屏保护中",
                        style = DW.LabelSmall.copy(color = t.ok, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                    )
                }
            }

            Row(
                Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Live answer card preview
                Column(
                    Modifier
                        .weight(1f)
                        .alpha(cardAlpha.coerceAtLeast(0.25f))
                        .shadow(8.dp, RoundedCornerShape(14.dp), spotColor = Color.Black.copy(alpha = 0.18f))
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.solidCardSurface())
                        .border(1.dp, t.hairlineBorder(), RoundedCornerShape(14.dp))
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            V19StatusDot(t.ok, size = 6.dp)
                            Text(
                                text = if (isEnglishOutput) "Ans: B. Nintendo" else "【答案】B. 任天堂",
                                style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 11.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (autoCopy) {
                            V19MicroBadge("已复制 B", t, tone = BadgeTone.OK)
                        }
                    }
                    if (showDetail) {
                        if (showQuestion) {
                            Text(
                                text = if (isEnglishOutput) "Q: Which studio created Zelda?" else "题：以下哪家公司开发了塞尔达？",
                                style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp, letterSpacing = 0.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (showOptions) {
                            Text(
                                text = if (isEnglishOutput) "A.Sony  B.Nintendo  C.Sega" else "A.索尼  B.任天堂  C.世嘉",
                                style = DW.LabelSmall.copy(color = t.osv, fontFamily = FontFamily.Monospace, fontSize = 9.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Text(
                            text = "收起摘要态 · 点右侧悬浮球可展开",
                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.sp, letterSpacing = 0.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Live floating ball preview with animated long-press ring
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(ballDp + 12.dp)) {
                        if (lpProgress.value > 0f) {
                            Canvas(Modifier.matchParentSize()) {
                                drawArc(
                                    color = t.p,
                                    startAngle = -90f,
                                    sweepAngle = 360f * lpProgress.value,
                                    useCenter = false,
                                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                                )
                            }
                        }
                        Box(
                            Modifier
                                .size(ballDp)
                                .alpha(floatAlpha.coerceIn(0.15f, 1f))
                                .shadow(6.dp, CircleShape, spotColor = Color.Black.copy(alpha = 0.24f))
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(t.p, t.pe)))
                                .border(1.5.dp, Color.White.copy(alpha = 0.50f), CircleShape)
                                .clickable(onClick = onTapBall),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                LocalIcons.Search,
                                contentDescription = "悬浮球预览",
                                tint = t.p.contrastOnColor(),
                                modifier = Modifier.size(18.dp).scale(iconScale.coerceIn(0.5f, 2.0f))
                            )
                        }
                    }
                    Text(
                        text = "${longPressMs}ms",
                        style = DW.LabelSmall.copy(
                            color = if (darkPaper) Color(0xFFE7E9EF).copy(alpha = 0.72f) else Color(0xFF2B2825).copy(alpha = 0.72f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp
                        )
                    )
                }
            }
        }
    }
}

private fun detectFloatPreset(sizeDp: Int, alphaPct: Int, cardAlphaPct: Int): String = when {
    sizeDp <= 38 && alphaPct <= 65 -> "stealth"
    sizeDp >= 56 && alphaPct >= 92 -> "large"
    sizeDp == 40 && alphaPct == 90 && cardAlphaPct == 85 -> "balanced"
    else -> "custom"
}

// =============================================================================
// Settings Sub-Composables
// =============================================================================

@Composable
private fun CardTitleRow(title: String, t: Th, trailingText: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp))
        if (!trailingText.isNullOrBlank()) {
            Text(trailingText, style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp))
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    t: Th,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 0.sp))
        }
        V19Switch(checked = checked, t = t, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsSliderBlock(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    t: Th,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit
) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                style = DW.BodySmall.copy(
                    color = if (enabled) t.ob else t.osv.copy(alpha = 0.55f),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            )
            V19MicroBadge(valueText, t, tone = BadgeTone.ACCENT, mono = true)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = if (enabled) t.p else t.osv.copy(alpha = 0.4f),
                activeTrackColor = if (enabled) t.p else t.p.copy(alpha = 0.3f),
                inactiveTrackColor = t.to
            )
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThemeSwatchTile(
    id: String,
    name: String,
    previewTh: Th,
    selected: Boolean,
    t: Th,
    onSelect: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }
    val pageActive = LocalTabPageActive.current
    LaunchedEffect(pageActive) { if (!pageActive) menuOpen = false }

    val shape = RoundedCornerShape(15.dp)
    Box(modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(t.solidCardSurface())
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) t.p else t.hairlineBorder(),
                    shape = shape
                )
                .combinedClickable(onClick = onSelect, onLongClick = { menuOpen = true })
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(previewTh.bg1, previewTh.bg3)))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    id,
                    style = DW.LabelSmall.copy(
                        color = previewTh.ob.copy(alpha = 0.72f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 8.5.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 4.dp)
                )
                Box(
                    Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(previewTh.p)
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    name,
                    style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 11.5.sp),
                    maxLines = 1
                )
                if (selected) {
                    Text("✓", style = DW.LabelSmall.copy(color = t.p, fontWeight = FontWeight.Bold))
                }
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text("导出 JSON 到剪贴板") },
                onClick = { menuOpen = false; onExport() }
            )
        }
    }
}

@Composable
private fun DiagActionTile(
    label: String,
    state: ConnTest,
    t: Th,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(11.dp)
    val bg = when (state) {
        is ConnTest.Ok -> t.ok.copy(alpha = 0.14f)
        is ConnTest.Fail -> t.err.copy(alpha = 0.14f)
        else -> if (primary) t.p else t.subtleSurface()
    }
    val fg = when (state) {
        is ConnTest.Ok -> t.ok
        is ConnTest.Fail -> t.err
        else -> if (primary) t.p.contrastOnColor() else t.ob
    }
    val border = when (state) {
        is ConnTest.Ok -> t.ok.copy(alpha = 0.35f)
        is ConnTest.Fail -> t.err.copy(alpha = 0.35f)
        else -> if (primary) t.p else t.hairlineBorder()
    }
    Box(
        modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        if (state is ConnTest.Testing) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.8.dp, color = fg)
        } else {
            Text(
                text = when (state) {
                    is ConnTest.Ok -> "✓ ${state.ms}ms"
                    is ConnTest.Fail -> "✕ 失败"
                    else -> label
                },
                style = DW.LabelMedium.copy(color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TestResultLine(name: String, state: ConnTest, t: Th) {
    when (state) {
        is ConnTest.Ok -> Text(
            "✓ $name 成功 (${state.ms}ms)",
            style = DW.BodySmall.copy(color = t.ok, fontSize = 11.5.sp),
            modifier = Modifier.padding(top = 6.dp)
        )
        is ConnTest.Fail -> Text(
            "✕ $name 失败：${state.msg}",
            style = DW.BodySmall.copy(color = t.err, fontSize = 11.5.sp),
            modifier = Modifier.padding(top = 6.dp)
        )
        else -> Unit
    }
}

@Composable
private fun CustomThemeImportDialog(
    t: Th,
    onDismiss: () -> Unit,
    onImported: (String) -> Unit
) {
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入自定义主题 JSON", style = DW.TitleMedium.copy(color = t.ob, fontWeight = FontWeight.Bold)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("粘贴自定义主题 JSON（支持 // 与 /* */ 注释）", style = DW.BodySmall.copy(color = t.osv))
                OutlinedTextField(
                    value = importText,
                    onValueChange = { importText = it; importError = null },
                    placeholder = { Text("{\"id\":\"my_theme\",\"name\":\"我的主题\",...}") },
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
                importError?.let { err ->
                    Text(err, style = DW.BodySmall.copy(color = t.err))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (val res = ThemeManager.importCustomTheme(importText)) {
                    is ThemeManager.ImportResult.Success -> {
                        ThemeManager.selectPreset(res.themeId)
                        onImported("已导入并应用自定义主题")
                    }
                    is ThemeManager.ImportResult.Error -> {
                        importError = res.message
                    }
                }
            }) {
                Text("导入", color = t.p, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = t.osv) }
        }
    )
}

private suspend fun testConnection(apiUrl: String, apiKey: String, path: String = ""): ConnTest {
    return withContext(Dispatchers.IO) {
        try {
            val url = if (path.isNotEmpty()) {
                val base = apiUrl.trimEnd('/')
                val apiBase = if (base.matches(Regex(".*/v\\d+\\w*/.*"))) {
                    Regex("(.*/v\\d+\\w*)/.*").find(base)?.groupValues?.get(1) ?: base
                } else if (base.matches(Regex(".*/v\\d+\\w*$"))) {
                    base
                } else {
                    base.substringBeforeLast("/")
                }
                "$apiBase$path"
            } else apiUrl
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS).build()
            val reqBuilder = Request.Builder().url(url).get()
            if (apiKey.isNotBlank()) reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            val start = System.currentTimeMillis()
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val ms = (System.currentTimeMillis() - start).toInt()
                if (resp.isSuccessful) ConnTest.Ok(ms)
                else ConnTest.Fail("HTTP ${resp.code}")
            }
        } catch (e: Exception) {
            ConnTest.Fail(e.message ?: "未知错误")
        }
    }
}

private suspend fun clearTempCache(context: Context): Double = withContext(Dispatchers.IO) {
    val cacheDir = context.cacheDir ?: return@withContext 0.0
    var freedBytes = 0L
    fun deleteSafely(file: File) {
        if (!file.exists()) return
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteSafely(it) }
            if (file != cacheDir) file.delete()
        } else {
            val len = file.length()
            if (file.delete()) freedBytes += len
        }
    }
    cacheDir.listFiles()?.forEach { child ->
        // 保留调试日志目录，避免误删待导出日志
        if (child.isDirectory && child.name == "logs") return@forEach
        deleteSafely(child)
    }
    freedBytes / (1024.0 * 1024.0)
}

@Composable
internal fun Sep(t: Th) {
    HorizontalDivider(
        color = t.hairlineBorder().copy(alpha = 0.75f),
        thickness = 0.5.dp,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}
