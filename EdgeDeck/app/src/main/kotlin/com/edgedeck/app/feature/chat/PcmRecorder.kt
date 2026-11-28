package com.edgedeck.app.feature.chat

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.edgedeck.data.attachments.AUDIO_SAMPLE_RATE_HZ
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Records PCM16 mono 16 kHz audio. */
interface PcmRecorder {
    /**
     * Blocks (call off the main thread) until [maxSamples] are captured or [shouldStop] returns true, reporting
     * the captured sample count and the latest chunk's level (0..1). Cancelling the coroutine discards the audio.
     */
    suspend fun record(maxSamples: Int, shouldStop: () -> Boolean, onProgress: (samples: Int, level: Float) -> Unit): ShortArray
}

/** [PcmRecorder] on [AudioRecord] (MIC source). The caller must hold RECORD_AUDIO. */
class AudioRecordPcmRecorder : PcmRecorder {

    @SuppressLint("MissingPermission") // Requested at runtime by the chat screen before recording starts.
    override suspend fun record(
        maxSamples: Int,
        shouldStop: () -> Boolean,
        onProgress: (samples: Int, level: Float) -> Unit,
    ): ShortArray {
        val minBuffer = AudioRecord.getMinBufferSize(AUDIO_SAMPLE_RATE_HZ, CHANNEL, ENCODING)
        if (minBuffer <= 0) {
            throw IllegalStateException("This device cannot record 16 kHz mono PCM16 (AudioRecord.getMinBufferSize returned $minBuffer).")
        }
        val record = AudioRecord(MediaRecorder.AudioSource.MIC, AUDIO_SAMPLE_RATE_HZ, CHANNEL, ENCODING, maxOf(minBuffer, CHUNK_SAMPLES * 2 * 4))
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("The microphone could not be opened (AudioRecord not initialized).")
        }
        val out = ShortArray(maxSamples)
        var count = 0
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("The microphone did not start recording (it may be in use by another app).")
            }
            val chunk = ShortArray(CHUNK_SAMPLES)
            while (count < maxSamples && !shouldStop()) {
                currentCoroutineContext().ensureActive()
                val read = record.read(chunk, 0, minOf(CHUNK_SAMPLES, maxSamples - count))
                if (read < 0) throw IllegalStateException("AudioRecord.read failed (error $read).")
                System.arraycopy(chunk, 0, out, count, read)
                count += read
                onProgress(count, pcmLevel(chunk, read))
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
        return out.copyOf(count)
    }

    private companion object {
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        /** 100 ms at 16 kHz. */
        const val CHUNK_SAMPLES = AUDIO_SAMPLE_RATE_HZ / 10
    }
}
