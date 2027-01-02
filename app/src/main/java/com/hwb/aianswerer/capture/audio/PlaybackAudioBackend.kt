package com.hwb.aianswerer.capture.audio

import android.Manifest
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import androidx.annotation.RequiresPermission
import com.hwb.aianswerer.models.AudioSourceType

/** Captures eligible media/game playback through an already-authorized MediaProjection. */
internal class PlaybackAudioBackend(
    private val mediaProjection: MediaProjection
) : AudioRecordCaptureBackend() {

    override val sourceType: AudioSourceType = AudioSourceType.PLAYBACK_CAPTURE

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override fun createAudioRecord(format: RecordFormat, bufferBytes: Int): AudioRecord {
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(format.sampleRate)
            .setChannelMask(format.channelMask)
            .build()
        return AudioRecord.Builder()
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(bufferBytes)
            .setAudioPlaybackCaptureConfig(captureConfig)
            .build()
    }
}
