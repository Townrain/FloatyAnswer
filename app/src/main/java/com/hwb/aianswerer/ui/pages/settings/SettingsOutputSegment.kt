package com.hwb.aianswerer.ui.pages.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.overlay.AntiScreenshotHelper
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19SheetDialog
import com.hwb.aianswerer.ui.components.V19ToggleChip
import com.hwb.aianswerer.ui.components.V19WarnBanner
import com.hwb.aianswerer.ui.navigation.subTabEntrance
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.pages.Sep
import com.hwb.aianswerer.ui.pages.SheetChoiceRow
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

private val OUTPUT_LANGUAGES = listOf(
    "中文", "English", "Français", "Deutsch", "Español", "Português",
    "日本語 (VLM)", "한국어 (VLM)", "Русский (VLM)", "العربية (VLM)", "其他语言 (VLM)"
)

private val QUICK_OUTPUT_LANGUAGES = listOf("中文", "English", "日本語 (VLM)", "한국어 (VLM)")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsOutputSegment(
    t: Th,
    pageActive: Boolean,
    onLanguageChanged: () -> Unit,
    onNotifyFloatingSettings: () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val handledRevision = remember { mutableIntStateOf(-1) }

    var showLangSheet by remember { mutableStateOf(false) }
    var outputLang by remember { mutableStateOf(if (isPreview) "中文" else AppConfig.getOutputLanguage()) }
    var appLang by remember { mutableStateOf(if (isPreview) AppConfig.LANGUAGE_ZH else AppConfig.getLanguage()) }
    var visionEnabled by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionEnabled()) }
    var autoCopy by remember { mutableStateOf(if (isPreview) true else AppConfig.getAutoCopy()) }
    var stealthMode by remember { mutableStateOf(if (isPreview) true else AppConfig.isStealthModeEnabled()) }
    var autoExpandAnswer by remember { mutableStateOf(if (isPreview) true else AppConfig.isAutoExpandAnswerEnabled()) }
    var showQuestion by remember { mutableStateOf(if (isPreview) true else AppConfig.getShowAnswerCardQuestion()) }
    var showOptions by remember { mutableStateOf(if (isPreview) true else AppConfig.getShowAnswerCardOptions()) }

    fun writeOutputConfig(notifyOverlay: Boolean = true, block: () -> Unit) {
        if (isPreview) return
        block()
        handledRevision.intValue = ConfigRevision.current
        if (notifyOverlay) onNotifyFloatingSettings()
    }

    LaunchedEffect(pageActive) {
        if (!pageActive) showLangSheet = false
    }

    SettingsConfigSyncEffect(
        isPreview = isPreview,
        pageActive = pageActive,
        handledRevision = handledRevision
    ) {
        outputLang = AppConfig.getOutputLanguage()
        appLang = AppConfig.getLanguage()
        visionEnabled = AppConfig.isVisionEnabled()
        autoCopy = AppConfig.getAutoCopy()
        stealthMode = AppConfig.isStealthModeEnabled()
        autoExpandAnswer = AppConfig.isAutoExpandAnswerEnabled()
        showQuestion = AppConfig.getShowAnswerCardQuestion()
        showOptions = AppConfig.getShowAnswerCardOptions()
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        V19Card(t = t, modifier = Modifier.tabEntrance(2).subTabEntrance(0)) {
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
                            writeOutputConfig { AppConfig.saveOutputLanguage(lang) }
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
                    text = "当前所选语言标注为 (VLM)，建议在首页开启视觉模型以获得更准确的多语种识别。",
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
                                writeOutputConfig(notifyOverlay = false) { AppConfig.saveLanguage(code) }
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
                    writeOutputConfig { AppConfig.saveAutoCopy(it) }
                }
            )
            Sep(t)
            val stealthDesc = if (isPreview || AntiScreenshotHelper.isSupported()) {
                "保护悬浮窗并隐藏通知内容。Android 12+ 会尝试从截屏和录屏中省略悬浮窗，部分设备可能显示黑块"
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
                    writeOutputConfig { AppConfig.saveStealthMode(it) }
                }
            )
        }

        V19Card(t = t, modifier = Modifier.tabEntrance(3).subTabEntrance(1)) {
            CardTitleRow("答案卡片内容", t, trailingText = "Window C / D")
            SettingsSwitchRow(
                title = "自动展开详情卡 (Window D)",
                subtitle = "默认开启，关闭则停留于紧凑摘要态",
                checked = autoExpandAnswer,
                t = t,
                onCheckedChange = {
                    autoExpandAnswer = it
                    writeOutputConfig { AppConfig.saveAutoExpandAnswer(it) }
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
                    writeOutputConfig { AppConfig.saveShowAnswerCardQuestion(it) }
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
                    writeOutputConfig { AppConfig.saveShowAnswerCardOptions(it) }
                }
            )
        }
    }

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
                        writeOutputConfig { AppConfig.saveOutputLanguage(lang) }
                        requestDismiss()
                    }
                )
            }
        }
    }
}
