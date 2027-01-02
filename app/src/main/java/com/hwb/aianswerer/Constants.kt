package com.hwb.aianswerer

import com.hwb.aianswerer.api.search.WebSearchToolExecutor
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.mcp.McpToolPolicy
import com.hwb.aianswerer.models.FunctionSpec
import com.hwb.aianswerer.models.ToolSpec
import com.hwb.aianswerer.utils.AppLog
import android.content.res.Configuration
import android.content.res.Resources
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.Locale

/**
 * 应用级常量：通知配置、Intent Action 定义、系统提示词构建。
 */
object Constants {
    // 通知渠道配置
    const val NOTIFICATION_CHANNEL_ID = "ai_answerer_service_v2"
    const val NOTIFICATION_ID = 1001
    const val STEALTH_PROBE_NOTIFICATION_ID = 1002

    // ── 悬浮窗隐身模式常量 ──
    /** 隐身模式下的窗口透明度（接近可见但截图/录屏时显示空白） */
    const val STEALTH_ALPHA = 0.99f
    /** 完全可见透明度 */
    const val VISIBLE_ALPHA = 1f
    /** 完全隐藏透明度（用于截图时隐藏窗口） */
    const val HIDDEN_ALPHA = 0f

    // 提示词版本（修改提示词后递增，便于追踪效果变化）
    const val PROMPT_VERSION = 2

    // ── 提示词语言解析 ──
    /**
     * 提示词语言的 Resources 对象。
     * AI 提示词语言独立于 UI 语言：中文 UI → 中文提示词，其他 → 英文提示词。
     * 英文是 LLM 的通用指令语言，非中英文用户用英文提示词效果最优。
     */
    fun getPromptResources(): Resources {
        val config = Configuration(MyApplication.getAppContext().resources.configuration)
        val promptLocale = when (AppConfig.getLanguage()) {
            "zh" -> Locale.SIMPLIFIED_CHINESE
            "ja" -> Locale.JAPANESE
            "ko" -> Locale.KOREAN
            "fr" -> Locale.FRENCH
            "de" -> Locale.GERMAN
            "es" -> Locale("es")
            "pt" -> Locale("pt")
            "ru" -> Locale("ru")
            "ar" -> Locale("ar")
            "other" -> Locale.ENGLISH
            "system" -> Locale.getDefault()
            else -> Locale.ENGLISH
        }
        config.setLocale(promptLocale)
        return MyApplication.getAppContext().createConfigurationContext(config).resources
    }

    private fun promptStr(resId: Int): String = getPromptResources().getString(resId)
    private fun promptStr(resId: Int, vararg formatArgs: Any): String = getPromptResources().getString(resId, *formatArgs)

    /**
     * 构建 web_search 工具定义（function calling 模式使用）。
     * 描述文案跟随 AI 提示词语言（getPromptResources）。
     */
    fun buildWebSearchToolSpec(): ToolSpec {
        val parameters = JsonObject().apply {
            addProperty("type", "object")
            add("properties", JsonObject().apply {
                add("query", JsonObject().apply {
                    addProperty("type", "string")
                    addProperty("description", promptStr(R.string.tool_web_search_query_description))
                })
            })
            add("required", JsonArray().apply { add("query") })
            addProperty("additionalProperties", false)
        }
        return ToolSpec(
            function = FunctionSpec(
                name = WebSearchToolExecutor.TOOL_NAME,
                description = promptStr(R.string.tool_web_search_description),
                parameters = parameters
            )
        )
    }

    /**
     * 根据扩展工具调用策略生成附加系统提示词约束：
     * - [McpToolPolicy.AUTO] 返回空串（常规按需自动调用）
     * - [McpToolPolicy.UNCERTAIN] 返回仅在不确定时才调用工具的提示词指令
     */
    fun buildToolPolicyInstruction(policy: McpToolPolicy): String = when (policy) {
        McpToolPolicy.AUTO -> ""
        McpToolPolicy.UNCERTAIN -> promptStr(R.string.system_prompt_tool_policy_uncertain)
    }

    /**
     * 仅启用外部 MCP 工具（未启用联网搜索）时的调用策略指令，避免误提示模型调用未挂载的 web_search。
     */
    fun buildMcpOnlyToolPolicyInstruction(policy: McpToolPolicy): String = when (policy) {
        McpToolPolicy.AUTO -> ""
        McpToolPolicy.UNCERTAIN -> promptStr(R.string.system_prompt_tool_policy_uncertain_mcp)
    }

    /**
     * 根据扩展工具调用策略生成附加到 `web_search` 工具描述末尾的调用约束文案。
     */
    fun buildWebSearchToolPolicyNote(policy: McpToolPolicy): String = when (policy) {
        McpToolPolicy.AUTO -> ""
        McpToolPolicy.UNCERTAIN -> promptStr(R.string.tool_web_search_uncertain_note)
    }
    // Intent Actions
    const val ACTION_REFRESH_SETTINGS = "com.hwb.aianswerer.REFRESH_SETTINGS"


    /**
     * 动态构建系统提示词：
     *   基础 prompt + 可选约束段（题型限制 + 输出语言 + 搜索上下文）。
     */
    fun buildSystemPrompt(questionTypes: Set<String>, searchContext: String = ""): String {
        AppLog.d("Prompt", "Build v$PROMPT_VERSION types=$questionTypes")
        val basePrompt = getBaseSystemPrompt()
        val promptBuilder = StringBuilder(basePrompt)
        val normalizedTypes = normalizeQuestionTypes(questionTypes)

        val hasConstraints = normalizedTypes.isNotEmpty() || searchContext.isNotBlank()
        if (!hasConstraints) {
            // 即使没有约束，也添加输出语言
            val lang = cleanOutputLang()
            if (lang != "中文" && lang != "自动识别" && lang.isNotBlank()) {
                promptBuilder.append("\n\n")
                promptBuilder.append(promptStr(R.string.system_prompt_language_instruction, lang))
            }
            return promptBuilder.toString()
        }

        promptBuilder.append("\n\n")
        promptBuilder.append(promptStr(R.string.system_prompt_limit_header))

        val typeSeparator = promptStr(R.string.system_prompt_type_separator)
        val essayType = promptStr(R.string.ai_question_type_essay)

        // 添加题型限制
        if (normalizedTypes.isNotEmpty()) {
            promptBuilder.append(
                promptStr(
                    R.string.system_prompt_type_template,
                    normalizedTypes.joinToString(typeSeparator),
                    essayType
                )
            )
        }

        // 添加输出语言
        val lang = cleanOutputLang()
        if (lang != "中文" && lang != "自动识别" && lang.isNotBlank()) {
            promptBuilder.append("\n")
            promptBuilder.append(promptStr(R.string.system_prompt_language_instruction, lang))
        }

        // 添加搜索上下文
        if (searchContext.isNotBlank()) {
            promptBuilder.append("\n\n")
            promptBuilder.append(promptStr(R.string.system_prompt_search_header))
            promptBuilder.append('\n')
            promptBuilder.append(searchContext)
        }

        return promptBuilder.toString()
    }

    /**
     * 构建录制模式的系统提示词：
     *   在基础 prompt 之上增加批处理上下文（当前题号 / 总题数），
     *   并指示 LLM 在答案中标注题号，便于结果自动汇总。
     */
    fun buildRecordingSystemPrompt(
        questionIndex: Int,
        totalQuestions: Int,
        questionTypes: Set<String>,
        searchContext: String = ""
    ): String {
        AppLog.d("Prompt", "BuildRecording v$PROMPT_VERSION Q$questionIndex/$totalQuestions")
        val basePrompt = getBaseSystemPrompt()
        val promptBuilder = StringBuilder(basePrompt)

        val normalizedTypes = normalizeQuestionTypes(questionTypes)

        // 批处理模式上下文
        promptBuilder.append("\n\n")
        promptBuilder.append(
            promptStr(
                R.string.system_prompt_recording_header,
                questionIndex,
                totalQuestions
            )
        )

        // 题型限制
        if (normalizedTypes.isNotEmpty()) {
            promptBuilder.append("\n\n")
            promptBuilder.append(promptStr(R.string.system_prompt_limit_header))
            promptBuilder.append('\n')
            val typeSeparator = promptStr(R.string.system_prompt_type_separator)
            val essayType = promptStr(R.string.ai_question_type_essay)
            promptBuilder.append(
                promptStr(
                    R.string.system_prompt_type_template,
                    normalizedTypes.joinToString(typeSeparator),
                    essayType
                )
            )
        }

        // 输出语言
        val lang = cleanOutputLang()
        if (lang != "中文" && lang != "自动识别" && lang.isNotBlank()) {
            promptBuilder.append("\n")
            promptBuilder.append(promptStr(R.string.system_prompt_language_instruction, lang))
        }

        // 搜索上下文
        if (searchContext.isNotBlank()) {
            promptBuilder.append("\n\n")
            promptBuilder.append(promptStr(R.string.system_prompt_search_header))
            promptBuilder.append('\n')
            promptBuilder.append(searchContext)
        }

        return promptBuilder.toString()
    }

    /** Builds an audio-specific prompt while retaining the structured AIAnswer JSON contract. */
    fun buildAudioSystemPrompt(questionMode: Boolean, questionTypes: Set<String>): String {
        if (questionMode) return buildSystemPrompt(questionTypes, "")
        val language = cleanOutputLang()
        val essayType = runCatching { promptStr(R.string.ai_question_type_essay) }.getOrDefault("问答题")
        return buildString {
            appendLine("You will receive a rolling speech transcript from a lecture, interview, or listening exercise.")
            appendLine("Infer the most useful core question or topic from the transcript and answer it directly.")
            appendLine("Keep the answer concise and put useful supporting points in analysis.")
            appendLine("Return valid JSON only, using the AIAnswer fields question, questionType, answer, analysis, and options.")
            appendLine("Set question to the inferred core question or topic. Set questionType to $essayType. Set options to null when there are no choices.")
            if (language.isNotBlank() && language != "自动识别") {
                appendLine("Write the question, answer, and analysis in $language.")
            } else {
                appendLine("Write the question, answer, and analysis in the same language as the speech transcript.")
            }
            val custom = AppConfig.getCustomSystemPrompt().trim()
            if (custom.isNotEmpty()) {
                appendLine("Follow these additional user instructions when relevant:")
                appendLine(custom)
            }
        }.trim()
    }

    private fun cleanOutputLang(): String = AppConfig.getOutputLanguage().replace(" (VLM)", "")
    private fun getBaseSystemPrompt(): String {
        val custom = AppConfig.getCustomSystemPrompt()
        if (custom.isNotBlank()) return custom
        val choiceType = promptStr(R.string.ai_question_type_choice)
        val essayType = promptStr(R.string.ai_question_type_essay)
        val blankType = promptStr(R.string.ai_question_type_blank)
        return promptStr(R.string.system_prompt_base, choiceType, essayType, blankType)
    }

    /**
     * 将主页选择题的细粒度标签（单选题/多选题/不定项选择题）
     * 翻译为 AI 认识的内部类型（选择题/填空题/问答题）。
     */
    private fun normalizeQuestionTypes(types: Set<String>): Set<String> {
        val choiceType = promptStr(R.string.ai_question_type_choice) // 选择题 / Multiple Choice
        return types.map { type ->
            when {
                // 中文标签（兼容旧数据 + 当前 UI）
                type.contains("选") || type == "不定项" -> choiceType
                // 英文标签（locale-aware）
                type == promptStr(R.string.question_type_single) ||
                type == promptStr(R.string.question_type_multiple) ||
                type == promptStr(R.string.question_type_uncertain) -> choiceType
                else -> type
            }
        }.toSet()
    }
}
