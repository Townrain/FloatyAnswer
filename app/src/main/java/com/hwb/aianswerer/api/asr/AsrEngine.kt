package com.hwb.aianswerer.api.asr

import com.hwb.aianswerer.models.AsrEngineMode

data class AsrResult(
    val text: String,
    val language: String? = null,
    val latencyMs: Long,
    val engineMode: AsrEngineMode
)

interface AsrEngine {
    val mode: AsrEngineMode
    val isReady: Boolean

    suspend fun transcribe(
        pcm16k: ShortArray,
        languageHint: String? = null
    ): Result<AsrResult>

    fun release()
}
