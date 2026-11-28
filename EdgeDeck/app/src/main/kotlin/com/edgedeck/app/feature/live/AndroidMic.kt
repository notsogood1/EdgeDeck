package com.edgedeck.app.feature.live

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import androidx.core.content.ContextCompat
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive

/** Whether Android's acoustic echo canceller is attached to the live mic. */
sealed interface EchoCancelStatus {
    data object NotStarted : EchoCancelStatus
    data object Enabled : EchoCancelStatus
    data class Unavailable(val reason: String) : EchoCancelStatus
}

/**
 * 16 kHz mono PCM16 from [AudioRecord] as 20 ms chunks. The recorder exists only while the flow is
 * collected; cancelling the collector stops and releases it (so the mic is never left open).
 * Uses VOICE_COMMUNICATION (platform echo cancellation / noise suppression path) and attaches
 * [AcousticEchoCanceler] when the device offers one, to reduce TTS echo triggering barge-in.
 */
class AndroidMicSource(private val context: Context) {
    private val _echo = MutableStateFlow<EchoCancelStatus>(EchoCancelStatus.NotStarted)
    val echoCancel: StateFlow<EchoCancelStatus> = _echo.asStateFlow()

    @SuppressLint("MissingPermission") // checked right below; the flow fails instead of recording
    fun frames(): Flow<ShortArray> = flow {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("RECORD_AUDIO permission is not granted")
        }
        val sampleRate = LIVE_SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) throw IOException("AudioRecord does not support 16 kHz mono PCM16 here (getMinBufferSize=$minBuf)")
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, sampleRate / 5 * 2), // ≥ 200 ms
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IOException("AudioRecord failed to initialize")
        }
        var aec: AcousticEchoCanceler? = null
        try {
            aec = attachEchoCanceler(record.audioSessionId)
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IOException("The microphone is in use by another app or was refused by the system")
            }
            val buf = ShortArray(sampleRate / 50) // 20 ms
            while (currentCoroutineContext().isActive) {
                val n = record.read(buf, 0, buf.size)
                when {
                    n > 0 -> emit(buf.copyOf(n))
                    n < 0 -> throw IOException("AudioRecord.read failed ($n)")
                }
            }
        } finally {
            runCatching { record.stop() }
            record.release()
            aec?.release()
        }
    }.flowOn(Dispatchers.IO)

    private fun attachEchoCanceler(sessionId: Int): AcousticEchoCanceler? {
        if (!AcousticEchoCanceler.isAvailable()) {
            _echo.value = EchoCancelStatus.Unavailable("AcousticEchoCanceler not available on this device")
            return null
        }
        val aec = runCatching { AcousticEchoCanceler.create(sessionId) }.getOrNull()
        if (aec == null) {
            _echo.value = EchoCancelStatus.Unavailable("AcousticEchoCanceler.create returned null")
            return null
        }
        val enabled = runCatching { aec.setEnabled(true) == android.media.audiofx.AudioEffect.SUCCESS }.getOrDefault(false)
        _echo.value = if (enabled) EchoCancelStatus.Enabled else EchoCancelStatus.Unavailable("AcousticEchoCanceler could not be enabled")
        return aec
    }
}
