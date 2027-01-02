package com.hwb.aianswerer.capture.audio

import kotlinx.coroutines.flow.Flow
import com.hwb.aianswerer.models.AudioFrame
import com.hwb.aianswerer.models.AudioSourceType

/** AudioRecord source that yields normalized 16 kHz mono signed PCM frames. */
interface AudioCaptureBackend {
    val sourceType: AudioSourceType
    val isReady: Boolean

    /** Opens a cold stream. Cancellation stops and releases its AudioRecord. */
    fun openStream(frameSamples: Int = 512): Flow<AudioFrame>

    /** Requests release without waiting for an AudioRecord read on the caller thread. */
    fun releaseAll()
}
