package com.hwb.aianswerer.capture.audio

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.annotation.RequiresPermission
import com.hwb.aianswerer.models.AudioSourceType

/** Microphone fallback. The caller must own runtime permission and foreground-service eligibility. */
internal class MicAudioBackend : AudioRecordCaptureBackend() {

    override val sourceType: AudioSourceType = AudioSourceType.MICROPHONE

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override fun createAudioRecord(format: RecordFormat, bufferBytes: Int): AudioRecord =
        AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(format.sampleRate)
                    .setChannelMask(format.channelMask)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .build()
}
