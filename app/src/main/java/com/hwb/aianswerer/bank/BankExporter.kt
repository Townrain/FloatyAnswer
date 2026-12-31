package com.hwb.aianswerer.bank

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * Shiroha 兼容 JSON 导出器（纯手动 JsonObject/JsonArray 构建，零匿名 TypeToken，R8 安全）。
 */
object BankExporter {

    private val prettyGson = GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create()

    fun exportBankToShirohaJson(
        bank: BankMeta,
        questions: List<BankQuestion>,
        prettyPrint: Boolean = true
    ): String {
        val root = JsonObject().apply {
            addProperty("name", bank.name)
            if (bank.description.isNotBlank()) {
                addProperty("description", bank.description)
            }
            add("questions", buildQuestionsArray(questions))
        }
        return if (prettyPrint) prettyGson.toJson(root) else root.toString()
    }

    private fun buildQuestionsArray(questions: List<BankQuestion>): JsonArray {
        val arr = JsonArray()
        for (q in questions) {
            val obj = JsonObject().apply {
                addProperty("type", q.questionType.wireValue.lowercase())
                addProperty("question", q.stem)
                val optsArr = JsonArray()
                q.options.forEach { opt ->
                    optsArr.add(JsonObject().apply {
                        addProperty("key", opt.key)
                        addProperty("text", opt.text)
                    })
                }
                add("options", optsArr)

                val ansArr = JsonArray()
                q.answer.forEach { ansArr.add(it) }
                add("answer", ansArr)

                val blanksArr = JsonArray()
                q.blankAnswers.forEach { group ->
                    val groupArr = JsonArray()
                    group.forEach { groupArr.add(it) }
                    blanksArr.add(groupArr)
                }
                add("blankAnswers", blanksArr)

                addProperty("analysis", q.analysis)
                addProperty("category", q.category)
            }
            arr.add(obj)
        }
        return arr
    }
}
