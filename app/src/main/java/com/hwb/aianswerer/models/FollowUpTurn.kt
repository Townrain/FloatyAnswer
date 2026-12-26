package com.hwb.aianswerer.models

/**
 * 悬浮窗内多轮追问的一轮对话记录（用户追问 + AI 回复）。
 */
data class FollowUpTurn(
    val question: String,
    val answer: String
)
