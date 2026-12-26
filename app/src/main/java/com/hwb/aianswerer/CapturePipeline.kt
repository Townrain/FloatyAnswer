package com.hwb.aianswerer

import android.graphics.Bitmap
import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.api.vision.VisionFilterResult
import com.hwb.aianswerer.api.vision.VisionProviderFactory
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.FollowUpTurn
import com.hwb.aianswerer.utils.AppLog

/**
 * 答题流水线 — 纯粹的识别、搜索、AI 调用逻辑。
 *
 * 依赖通过构造函数注入，支持单元测试用 fake 替换。
 * 生产环境使用默认参数（全局单例），测试环境可注入 mock/fake。
 */
class CapturePipeline(
    private val textRecognitionManager: TextRecognitionManager,
    private val openAiClient: OpenAIClient = OpenAIClient.getInstance(),
    private val createVisionProvider: () -> com.hwb.aianswerer.api.vision.VisionProvider? = { VisionProviderFactory.create() }
) {
    /** ML Kit OCR 识别图片中的文字 */
    suspend fun recognizeOcr(bitmap: Bitmap): Result<String> =
        textRecognitionManager.recognizeText(bitmap)

    /**
     * 视觉模型识别图片。
     * 如果 VLM provider 不可用，返回 Result.failure。
     * 调用方需自行处理降级到 OCR。
     */
    suspend fun recognizeVlm(bitmap: Bitmap): Result<VisionFilterResult> {
        val provider = createVisionProvider()
            ?: return Result.failure(Exception("VLM provider not available"))
        return provider.analyze(bitmap)
    }

    /**
     * 多图视觉模型识别 — 将多张截图合并发送给 VLM（长文阅读模式）
     */
    suspend fun recognizeVlmMulti(bitmaps: List<Bitmap>): Result<VisionFilterResult> {
        val provider = createVisionProvider()
            ?: return Result.failure(Exception("VLM provider not available"))
        return provider.analyzeMultiple(bitmaps)
    }

    /**
     * 识别图片并提取文本 — VLM 优先，失败或未提取到题目时降级 OCR。
     * 与录制模式的识别策略一致（RecordingCoordinator.processWithVlm/processWithOcr），
     * 供多图采集模式复用，避免两处重复实现。
     */
    suspend fun recognizeToText(bitmap: Bitmap): Result<String> {
        val vlm = recognizeVlm(bitmap)
        if (vlm.isSuccess) {
            val filter = vlm.getOrThrow()
            if (filter.hasQuestions && filter.extractedText.isNotBlank()) {
                return Result.success(filter.extractedText)
            }
            AppLog.d("VLM", "VLM succeeded but no question text, falling back to OCR")
        } else {
            AppLog.w("VLM", "VLM failed, fallback to OCR")
        }
        return recognizeOcr(bitmap)
    }

    /** 专职去重 LLM — 合并多页识别文本，去除相邻页重叠与识别噪声，输出完整干净文本 */
    suspend fun dedupeText(rawText: String): Result<String> = openAiClient.dedupeText(rawText)

    /** 悬浮窗内多轮追问 — 基于原题目与解答及历史追问上下文获取 AI 回复 */
    suspend fun askFollowUp(
        originalContext: String,
        history: List<FollowUpTurn>,
        followUpQuestion: String
    ): Result<String> = openAiClient.askFollowUp(originalContext, history, followUpQuestion)

    /** 调用大模型获取答案 */
    suspend fun askLlm(
        text: String,
        questionTypes: Set<String>,
        searchContext: String,
        systemPrompt: String? = null
    ): Result<List<AIAnswer>> {
        return openAiClient.analyzeQuestion(
            text, questionTypes, searchContext, systemPrompt = systemPrompt
        )
    }

    /**
     * 同模型 VLM 多模态直答：跳过“VLM 提字 → 再次转发 LLM”的二次请求，
     * 直接把图片发给同一模型完成识图与作答。
     */
    suspend fun askVlmDirect(
        bitmap: Bitmap,
        questionTypes: Set<String>,
        systemPrompt: String? = null
    ): Result<List<AIAnswer>> {
        return openAiClient.analyzeImageQuestion(
            bitmap = bitmap,
            questionTypes = questionTypes,
            systemPrompt = systemPrompt
        )
    }

    /** 判断文本是否像一道题目 */
    fun looksLikeQuestion(text: String): Boolean {
        val t = text.trim()
        if (t.length < 4) return false
        if (t.contains("?") || t.contains("？")) return true
        if (Regex("""[A-Da-d][.、．)\s]""").containsMatchIn(t)) return true
        val keywords = listOf(
            "下列", "以下", "属于", "不属于", "正确", "错误", "哪个", "哪些",
            "什么", "如何", "为什么", "原因是", "主要", "关于", "说法", "选项", "答案",
            "which", "what", "how", "why", "correct", "incorrect", "true", "false"
        )
        return keywords.any { t.lowercase().contains(it) }
    }
}
