package com.edgedeck.app.feature.live

import kotlin.math.max
import kotlin.math.sqrt

/*
 * Simple energy voice activity detector for 16 kHz mono PCM16. Pure Kotlin, no Android, so the
 * state machine is unit-tested with synthetic PCM. It is deliberately simple: RMS per 20 ms frame
 * against a threshold that follows an adaptive noise floor. It is not a speech classifier; loud
 * non-speech sound also counts as "speech".
 */

data class VadConfig(
    val sampleRate: Int = 16_000,
    val frameMs: Int = 20,
    /** Continuous loud audio needed before an utterance starts. */
    val startSpeechMs: Int = 150,
    /** Continuous quiet audio that ends an utterance. */
    val endSilenceMs: Int = 800,
    /** Hard cap; the utterance is cut and sent at this length. */
    val maxUtteranceMs: Int = 15_000,
    /** Audio kept from before the detected start, so the first syllable is not clipped. */
    val prerollMs: Int = 300,
    /** Quiet audio kept after the last loud frame. */
    val trailingMs: Int = 200,
    /** Frames used to measure the initial noise floor; no detection meanwhile. */
    val calibrationMs: Int = 200,
    /** Threshold never goes below this RMS (PCM16 units). */
    val minThreshold: Double = 400.0,
    /** Threshold = noise floor × this ratio. */
    val noiseRatio: Double = 3.0,
    /** Noise-floor smoothing when the level falls below the floor (fast) or rises above it (slow). */
    val floorFallRate: Double = 0.2,
    val floorRiseRate: Double = 0.02,
) {
    val frameSamples: Int get() = sampleRate * frameMs / 1000
    val startFrames: Int get() = ceilDiv(startSpeechMs, frameMs)
    val endFrames: Int get() = ceilDiv(endSilenceMs, frameMs)
    val maxFrames: Int get() = maxUtteranceMs / frameMs
    val prerollFrames: Int get() = prerollMs / frameMs
    val trailingFrames: Int get() = trailingMs / frameMs
    val calibrationFrames: Int get() = max(1, calibrationMs / frameMs)

    private fun ceilDiv(a: Int, b: Int) = (a + b - 1) / b
}

sealed interface VadEvent {
    data object SpeechStarted : VadEvent
    /** [pcm] = preroll + speech + up to [VadConfig.trailingMs] of the closing silence. */
    data class SpeechEnded(val pcm: ShortArray, val durationMs: Long, val reason: EndReason) : VadEvent {
        override fun equals(other: Any?): Boolean =
            other is SpeechEnded && other.durationMs == durationMs && other.reason == reason && other.pcm.contentEquals(pcm)
        override fun hashCode(): Int = (pcm.contentHashCode() * 31 + durationMs.hashCode()) * 31 + reason.hashCode()
    }

    enum class EndReason { SILENCE, MAX_LENGTH }
}

fun rms(samples: ShortArray, from: Int = 0, to: Int = samples.size): Double {
    if (to <= from) return 0.0
    var sum = 0.0
    for (i in from until to) {
        val s = samples[i].toDouble()
        sum += s * s
    }
    return sqrt(sum / (to - from))
}

class EnergyVad(val config: VadConfig = VadConfig()) {
    private val frameSamples = config.frameSamples
    private val pending = ShortArray(frameSamples)
    private var pendingCount = 0

    /** Last frames while idle (the preroll ring). */
    private val preroll = ArrayDeque<ShortArray>()
    /** Loud frames seen in a row while idle, kept so they join the utterance. */
    private val candidate = ArrayList<ShortArray>()
    private val utterance = PcmBuffer()
    private var utteranceFrames = 0
    private var silentRun = 0
    private var calibrated = 0
    private var calibrationSum = 0.0

    var inSpeech: Boolean = false
        private set

    /** RMS of the most recent frame (PCM16 units). */
    var level: Double = 0.0
        private set

    var noiseFloor: Double = 0.0
        private set

    /** Multiplies the threshold, e.g. while the phone speaker plays the reply (echo resistance). */
    var thresholdBoost: Double = 1.0

    val threshold: Double
        get() = max(config.minThreshold, noiseFloor * config.noiseRatio) * thresholdBoost

    /** Feeds any number of samples; returns the events they caused, in order. */
    fun process(chunk: ShortArray): List<VadEvent> {
        var events: MutableList<VadEvent>? = null
        var i = 0
        while (i < chunk.size) {
            val n = minOf(frameSamples - pendingCount, chunk.size - i)
            chunk.copyInto(pending, pendingCount, i, i + n)
            pendingCount += n
            i += n
            if (pendingCount == frameSamples) {
                pendingCount = 0
                val e = processFrame(pending.copyOf())
                if (e != null) (events ?: mutableListOf<VadEvent>().also { events = it }).addAll(e)
            }
        }
        return events ?: emptyList()
    }

    /** Drops any utterance in progress (keeps the learned noise floor). */
    fun reset() {
        pendingCount = 0
        preroll.clear()
        candidate.clear()
        utterance.clear()
        utteranceFrames = 0
        silentRun = 0
        inSpeech = false
    }

    private fun processFrame(frame: ShortArray): List<VadEvent>? {
        val r = rms(frame)
        level = r
        if (calibrated < config.calibrationFrames) {
            calibrationSum += r
            calibrated++
            noiseFloor = calibrationSum / calibrated
            pushPreroll(frame)
            return null
        }
        val loud = r > threshold
        return if (inSpeech) speechFrame(frame, loud) else idleFrame(frame, r, loud)
    }

    private fun idleFrame(frame: ShortArray, r: Double, loud: Boolean): List<VadEvent>? {
        if (!loud) {
            // While boosted (reply playing) the level is mostly our own speaker: don't learn it as room noise.
            if (thresholdBoost <= 1.0) adaptFloor(r)
            if (candidate.isNotEmpty()) {
                candidate.forEach { pushPreroll(it) }
                candidate.clear()
            }
            pushPreroll(frame)
            return null
        }
        candidate += frame
        if (candidate.size < config.startFrames) return null
        inSpeech = true
        utterance.clear()
        preroll.forEach { utterance.append(it) }
        candidate.forEach { utterance.append(it) }
        utteranceFrames = preroll.size + candidate.size
        preroll.clear()
        candidate.clear()
        silentRun = 0
        return listOf(VadEvent.SpeechStarted)
    }

    private fun speechFrame(frame: ShortArray, loud: Boolean): List<VadEvent>? {
        utterance.append(frame)
        utteranceFrames++
        silentRun = if (loud) 0 else silentRun + 1
        return when {
            silentRun >= config.endFrames -> {
                val dropFrames = (silentRun - config.trailingFrames).coerceAtLeast(0)
                listOf(finish(dropFrames, VadEvent.EndReason.SILENCE))
            }
            utteranceFrames >= config.maxFrames -> listOf(finish(0, VadEvent.EndReason.MAX_LENGTH))
            else -> null
        }
    }

    private fun finish(dropFrames: Int, reason: VadEvent.EndReason): VadEvent.SpeechEnded {
        val keep = utterance.size - dropFrames * frameSamples
        val pcm = utterance.toArray(keep.coerceAtLeast(0))
        val durationMs = pcm.size * 1000L / config.sampleRate
        reset()
        return VadEvent.SpeechEnded(pcm, durationMs, reason)
    }

    private fun adaptFloor(r: Double) {
        val rate = if (r < noiseFloor) config.floorFallRate else config.floorRiseRate
        noiseFloor += (r - noiseFloor) * rate
    }

    private fun pushPreroll(frame: ShortArray) {
        if (config.prerollFrames <= 0) return
        preroll.addLast(frame)
        while (preroll.size > config.prerollFrames) preroll.removeFirst()
    }
}

/** Growable PCM16 buffer without boxing. */
internal class PcmBuffer(initialCapacity: Int = 16_000) {
    private var data = ShortArray(initialCapacity)
    var size = 0
        private set

    fun append(samples: ShortArray) {
        if (size + samples.size > data.size) data = data.copyOf(maxOf(data.size * 2, size + samples.size))
        samples.copyInto(data, size)
        size += samples.size
    }

    fun clear() {
        size = 0
    }

    fun toArray(length: Int = size): ShortArray = data.copyOf(length.coerceAtMost(size))
}
