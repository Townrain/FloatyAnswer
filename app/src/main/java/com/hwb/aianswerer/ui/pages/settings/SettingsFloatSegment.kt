package com.hwb.aianswerer.ui.pages.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19StatusDot
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.solidCardSurface
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.navigation.subTabEntrance
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.pages.Sep
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 悬浮窗实时画布的本地预览状态（深浅考卷纸、预览卡展开态），由 [com.hwb.aianswerer.ui.pages.SettingsPage]
 * 持有以在切换设置分段时保留，但仅在 [SettingsFloatSegment] 内读取，避免触发外层重组。
 */
@Stable
internal class SettingsSandboxState {
    var darkPaper by mutableStateOf(false)
    var cardOpen by mutableStateOf(true)
}

@Composable
internal fun SettingsFloatSegment(
    t: Th,
    pageActive: Boolean,
    sandbox: SettingsSandboxState = remember { SettingsSandboxState() },
    onNotifyFloatingSettings: () -> Unit,
    onToast: (String) -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val handledRevision = remember { mutableIntStateOf(-1) }

    var longPressDemoNonce by remember { mutableIntStateOf(0) }

    var floatButtonSize by remember { mutableFloatStateOf(if (isPreview) 40f else AppConfig.getFloatButtonSize().toFloat()) }
    var floatButtonAlpha by remember { mutableFloatStateOf(if (isPreview) 0.9f else AppConfig.getFloatButtonAlpha()) }
    var floatCardAlpha by remember { mutableFloatStateOf(if (isPreview) 0.85f else AppConfig.getFloatCardAlpha()) }
    var floatIconScale by remember { mutableFloatStateOf(if (isPreview) 1.0f else AppConfig.getFloatIconScale()) }
    var longPressDuration by remember { mutableFloatStateOf(if (isPreview) 1000f else AppConfig.getLongPressDuration().toFloat()) }

    // 实时画布同步展示呈现段配置（仅在此分段读取，避免跨段联动重组）
    var stealthMode by remember { mutableStateOf(if (isPreview) true else AppConfig.isStealthModeEnabled()) }
    var autoCopy by remember { mutableStateOf(if (isPreview) true else AppConfig.getAutoCopy()) }
    var autoExpandAnswer by remember { mutableStateOf(if (isPreview) true else AppConfig.isAutoExpandAnswerEnabled()) }
    var showQuestion by remember { mutableStateOf(if (isPreview) true else AppConfig.getShowAnswerCardQuestion()) }
    var showOptions by remember { mutableStateOf(if (isPreview) true else AppConfig.getShowAnswerCardOptions()) }
    var outputLang by remember { mutableStateOf(if (isPreview) "中文" else AppConfig.getOutputLanguage()) }

    fun writeFloatConfig(block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
        onNotifyFloatingSettings()
    }

    SettingsConfigSyncEffect(
        isPreview = isPreview,
        pageActive = pageActive,
        handledRevision = handledRevision
    ) {
        floatButtonSize = AppConfig.getFloatButtonSize().toFloat()
        floatButtonAlpha = AppConfig.getFloatButtonAlpha()
        floatCardAlpha = AppConfig.getFloatCardAlpha()
        floatIconScale = AppConfig.getFloatIconScale()
        longPressDuration = AppConfig.getLongPressDuration().toFloat()
        stealthMode = AppConfig.isStealthModeEnabled()
        autoCopy = AppConfig.getAutoCopy()
        autoExpandAnswer = AppConfig.isAutoExpandAnswerEnabled()
        showQuestion = AppConfig.getShowAnswerCardQuestion()
        showOptions = AppConfig.getShowAnswerCardOptions()
        outputLang = AppConfig.getOutputLanguage()
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FloatingSandboxStage(
            t = t,
            floatSizeDp = floatButtonSize.roundToInt(),
            floatAlpha = floatButtonAlpha,
            cardAlpha = floatCardAlpha,
            iconScale = floatIconScale,
            longPressMs = longPressDuration.roundToInt(),
            darkPaper = sandbox.darkPaper,
            stealthMode = stealthMode,
            autoCopy = autoCopy,
            autoExpand = autoExpandAnswer,
            cardOpen = sandbox.cardOpen,
            showQuestion = showQuestion,
            showOptions = showOptions,
            isEnglishOutput = outputLang == "English",
            longPressDemoNonce = longPressDemoNonce,
            onTogglePaper = { sandbox.darkPaper = !sandbox.darkPaper },
            onTapBall = { sandbox.cardOpen = !sandbox.cardOpen },
            modifier = Modifier.tabEntrance(2).subTabEntrance(0)
        )

        // 3 Quick Presets
        val curPreset = detectFloatPreset(
            floatButtonSize.roundToInt(),
            (floatButtonAlpha * 100).roundToInt(),
            (floatCardAlpha * 100).roundToInt()
        )
        V19EqualHeightRow(modifier = Modifier.tabEntrance(2).subTabEntrance(1)) {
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
                        .fillMaxHeight()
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
                            writeFloatConfig {
                                AppConfig.saveFloatButtonSize(floatButtonSize.roundToInt())
                                AppConfig.saveFloatButtonAlpha(floatButtonAlpha)
                                AppConfig.saveFloatCardAlpha(floatCardAlpha)
                                AppConfig.saveFloatIconScale(floatIconScale)
                            }
                            onToast("已应用「$title」预设")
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

        V19Card(t = t, modifier = Modifier.tabEntrance(3).subTabEntrance(2)) {
            CardTitleRow("形态与通透度", t, trailingText = "UIConfig")
            SettingsSliderBlock(
                title = "悬浮球尺寸 (32–80dp)",
                valueText = "${floatButtonSize.roundToInt()}dp",
                value = floatButtonSize,
                range = 32f..80f,
                t = t,
                // 拖动期间只实时更新本地预览，避免每个指针事件都触发窗口几何更新。
                // 松手与点击轨道都在此提交最终尺寸并刷新运行中的悬浮窗。
                onValueChangeFinished = {
                    writeFloatConfig {
                        AppConfig.saveFloatButtonSize(floatButtonSize.roundToInt())
                    }
                },
                onValueChange = {
                    floatButtonSize = it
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
                    writeFloatConfig { AppConfig.saveFloatButtonAlpha(it) }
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
                    writeFloatConfig { AppConfig.saveFloatCardAlpha(it) }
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
                    writeFloatConfig { AppConfig.saveFloatIconScale(floatIconScale) }
                }
            )
        }

        V19Card(t = t, modifier = Modifier.tabEntrance(4).subTabEntrance(3)) {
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
                        onToast("演示长按 ${longPressDuration.roundToInt()}ms 进度环")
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
                    writeFloatConfig { AppConfig.saveLongPressDuration(snapped) }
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
                text = if (darkPaper) "深色纸" else "浅色纸",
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

internal fun detectFloatPreset(sizeDp: Int, alphaPct: Int, cardAlphaPct: Int): String = when {
    sizeDp <= 38 && alphaPct <= 65 -> "stealth"
    sizeDp >= 56 && alphaPct >= 92 -> "large"
    sizeDp == 40 && alphaPct == 90 && cardAlphaPct == 85 -> "balanced"
    else -> "custom"
}

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun SettingsFloatSegmentPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1).padding(16.dp)) {
            SettingsFloatSegment(
                t = t,
                pageActive = true,
                onNotifyFloatingSettings = {},
                onToast = {}
            )
        }
    }
}
