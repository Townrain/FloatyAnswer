package com.hwb.aianswerer.capture.shizuku

import com.hwb.aianswerer.capture.ScreenReadStatus
import com.hwb.aianswerer.capture.ShizukuScreenReadResult
import com.hwb.aianswerer.config.AppConfig

/**
 * Shizuku 模式下的「读屏优先 → 失败/含图自动降级 VLM 或 OCR」决策引擎。
 *
 * 纯 Kotlin 实现（零 Android 框架依赖），确保所有分支可被快速单元测试 100% 覆盖。
 */
object ShizukuScreenReadAdvisor {

    enum class FallbackReason {
        /** 用户在快捷面板开启了“强制视觉/跳过读屏” */
        FORCE_VISION,
        /** 当前处于“逐题裁剪”模式，需要直接截屏框选 */
        CROP_EACH_REQUIRED,
        /** 当前处于“单次固定区域裁剪”但尚未建立首次选区 */
        CROP_ONCE_UNSET,
        /** Shizuku UiAutomation 读屏不可用或异常（如连接冲突/ROM 限制） */
        READ_UNAVAILABLE,
        /** 读屏返回空文本 */
        EMPTY_TEXT,
        /** 单次固定裁剪区内有文本节点部分越界或 bounds 无效，提取文本可能残缺 */
        CROP_TEXT_INCOMPLETE,
        /** 在主体区域检测到题目图片/公式图/画布 */
        IMAGE_DETECTED,
        /** 文本中出现疑似公式乱码或图片占位符 */
        FORMULA_OR_GARBLED,
        /** 读屏文本过短或不像有效题目 */
        NOT_A_QUESTION
    }

    sealed class Decision {
        /** 直接使用 Shizuku 读屏提取的文本提交 LLM（最快、零截屏、省 VLM 费用） */
        data class UseScreenText(
            val text: String,
            val channelLabel: String
        ) : Decision()

        /** 降级到 Shizuku 静默截屏，再按配置走 VLM 或本地 OCR */
        data class FallbackToScreenshot(
            val useVlm: Boolean,
            val reason: FallbackReason,
            val channelLabel: String,
            val warningMessage: String? = null
        ) : Decision()
    }

    /** 判断是否应直接跳过读屏阶段，优先进入 Shizuku 静默截屏 */
    fun shouldSkipScreenRead(
        forceVision: Boolean,
        cropMode: String,
        hasSavedCropRect: Boolean
    ): FallbackReason? = when {
        forceVision -> FallbackReason.FORCE_VISION
        cropMode == AppConfig.CROP_MODE_EACH -> FallbackReason.CROP_EACH_REQUIRED
        cropMode == AppConfig.CROP_MODE_ONCE && !hasSavedCropRect -> FallbackReason.CROP_ONCE_UNSET
        else -> null
    }

    /**
     * 当跳过读屏时，构建直接截屏决策。
     */
    fun decideDirectScreenshot(
        reason: FallbackReason,
        vlmEnabled: Boolean,
        vlmConfigured: Boolean,
        outputLanguage: String
    ): Decision.FallbackToScreenshot {
        val effectiveVlm = vlmEnabled && vlmConfigured
        val label = when (reason) {
            FallbackReason.FORCE_VISION ->
                if (effectiveVlm) "Shizuku 直截 → VLM" else "Shizuku 直截 → OCR"
            FallbackReason.CROP_EACH_REQUIRED, FallbackReason.CROP_ONCE_UNSET ->
                if (effectiveVlm) "Shizuku 框选 → VLM" else "Shizuku 框选 → OCR"
            else ->
                if (effectiveVlm) "Shizuku 截屏 → VLM" else "Shizuku 截屏 → OCR"
        }
        return Decision.FallbackToScreenshot(
            useVlm = effectiveVlm,
            reason = reason,
            channelLabel = label,
            warningMessage = buildFallbackWarning(effectiveVlm, vlmEnabled, vlmConfigured, outputLanguage)
        )
    }

    /**
     * 综合 Shizuku 读屏结果、启发式检测信号与 VLM 配置，决策走读屏文本还是降级截屏。
     */
    fun decideAfterRead(
        readResult: ShizukuScreenReadResult,
        looksLikeQuestion: (String) -> Boolean,
        vlmEnabled: Boolean,
        vlmConfigured: Boolean,
        outputLanguage: String,
        requireQuestion: Boolean = true
    ): Decision {
        val effectiveVlm = vlmEnabled && vlmConfigured
        val targetTag = if (effectiveVlm) "VLM" else "OCR"
        val warning = buildFallbackWarning(effectiveVlm, vlmEnabled, vlmConfigured, outputLanguage)

        if (readResult.status == ScreenReadStatus.UNAVAILABLE || readResult.status == ScreenReadStatus.ERROR) {
            return Decision.FallbackToScreenshot(
                useVlm = effectiveVlm,
                reason = FallbackReason.READ_UNAVAILABLE,
                channelLabel = "读屏不可用 → $targetTag",
                warningMessage = warning
            )
        }

        val trimmed = readResult.text.trim()
        if (readResult.status == ScreenReadStatus.EMPTY || trimmed.isEmpty()) {
            return Decision.FallbackToScreenshot(
                useVlm = effectiveVlm,
                reason = FallbackReason.EMPTY_TEXT,
                channelLabel = "无文本内容 → $targetTag",
                warningMessage = warning
            )
        }

        // 固定裁剪下有文本节点越界/边界无效：文本可能缺行缺字，不能直接提交 LLM。
        // 必须在状态与空文本检查之后判断，保证不可用/空结果仍归入更明确的降级原因。
        if (readResult.textSelectionIncomplete) {
            return Decision.FallbackToScreenshot(
                useVlm = effectiveVlm,
                reason = FallbackReason.CROP_TEXT_INCOMPLETE,
                channelLabel = "裁剪文本不完整 → $targetTag",
                warningMessage = warning
            )
        }

        // 主体区域检测到题图/画布：
        // - 有 VLM：必须降级 VLM，避免丢掉几何图/图表/公式图关键信息
        // - 无 VLM：若读屏文本本身残缺/不像完整题目，降级本地 OCR 提取图内文字；若文字已完整则直接用读屏避免丢图再降质
        if (readResult.hasContentImage) {
            if (effectiveVlm) {
                return Decision.FallbackToScreenshot(
                    useVlm = true,
                    reason = FallbackReason.IMAGE_DETECTED,
                    channelLabel = "检测到题图 → VLM",
                    warningMessage = null
                )
            }
            if (trimmed.length < MIN_RICH_TEXT_WHEN_IMAGE_PRESENT ||
                !looksLikeQuestion(trimmed) ||
                hasFormulaOrGarbledMarkers(trimmed)
            ) {
                return Decision.FallbackToScreenshot(
                    useVlm = false,
                    reason = FallbackReason.IMAGE_DETECTED,
                    channelLabel = "检测到图片 → OCR",
                    warningMessage = warning
                )
            }
        }

        if (hasFormulaOrGarbledMarkers(trimmed)) {
            return Decision.FallbackToScreenshot(
                useVlm = effectiveVlm,
                reason = FallbackReason.FORMULA_OR_GARBLED,
                channelLabel = "疑似公式/缺字 → $targetTag",
                warningMessage = warning
            )
        }

        // 多页阅读材料不要求每页独立成题。读屏完整性、图像和乱码检查仍适用。
        if (requireQuestion && !looksLikeQuestion(trimmed)) {
            return Decision.FallbackToScreenshot(
                useVlm = effectiveVlm,
                reason = FallbackReason.NOT_A_QUESTION,
                channelLabel = "未识出题干 → $targetTag",
                warningMessage = warning
            )
        }

        return Decision.UseScreenText(
            text = trimmed,
            channelLabel = "Shizuku 读屏"
        )
    }

    /**
     * 检测文本中是否存在疑似公式丢字、乱码占位符或图片占位标签。
     */
    internal fun hasFormulaOrGarbledMarkers(text: String): Boolean {
        if (text.contains('\uFFFD') || text.contains('\uFFFC') || text.contains('□')) {
            return true
        }
        return IMAGE_PLACEHOLDER_REGEX.containsMatchIn(text)
    }

    private fun buildFallbackWarning(
        effectiveVlm: Boolean,
        vlmEnabled: Boolean,
        vlmConfigured: Boolean,
        outputLanguage: String
    ): String? {
        if (effectiveVlm) return null
        if (vlmEnabled && !vlmConfigured) {
            return "未配置视觉模型，已自动降级为本地 OCR"
        }
        if (outputLanguage.contains("(VLM)", ignoreCase = true)) {
            return "当前语言建议开启 VLM，已尝试本地 OCR 降级"
        }
        return null
    }

    private const val MIN_RICH_TEXT_WHEN_IMAGE_PRESENT = 24
    private val IMAGE_PLACEHOLDER_REGEX = Regex(
        """\[(图片|公式|图像|image|formula|img)]""",
        RegexOption.IGNORE_CASE
    )
}
