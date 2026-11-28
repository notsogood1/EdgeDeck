package com.edgedeck.app.feature.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyVadTest {

    /** Feeds [samples] in odd-sized chunks to exercise re-framing. */
    private fun EnergyVad.feed(samples: ShortArray, chunk: Int = 333): List<VadEvent> {
        val out = mutableListOf<VadEvent>()
        var i = 0
        while (i < samples.size) {
            val end = minOf(samples.size, i + chunk)
            out += process(samples.copyOfRange(i, end))
            i = end
        }
        return out
    }

    @Test fun speechThenSilenceGivesOneUtteranceWithPrerollAndTrailingAudio() {
        val vad = EnergyVad()
        val events = vad.feed(pcm(noise(500), tone(600), noise(1000, seed = 3L)))
        assertEquals(2, events.size)
        assertEquals(VadEvent.SpeechStarted, events[0])
        val ended = events[1] as VadEvent.SpeechEnded
        assertEquals(VadEvent.EndReason.SILENCE, ended.reason)
        // 300 ms preroll + 600 ms speech + 200 ms of the closing silence.
        assertEquals(1100L, ended.durationMs)
        assertEquals(1100 * SR / 1000, ended.pcm.size)
        assertFalse(vad.inSpeech)
    }

    @Test fun shortBlipBelowStartTimeIsIgnored() {
        val vad = EnergyVad()
        val events = vad.feed(pcm(noise(400), tone(100), noise(1200)))
        assertTrue(events.isEmpty())
    }

    @Test fun speechStartsOnlyAfterAbout150ms() {
        val vad = EnergyVad()
        assertTrue(vad.feed(pcm(noise(400), tone(140))).isEmpty())
        assertEquals(listOf<VadEvent>(VadEvent.SpeechStarted), vad.feed(tone(40)))
        assertTrue(vad.inSpeech)
    }

    @Test fun pausesShorterThan800msDoNotEndTheUtterance() {
        val vad = EnergyVad()
        val events = vad.feed(pcm(noise(400), tone(300), noise(600), tone(300), noise(1000)))
        assertEquals(2, events.size)
        val ended = events[1] as VadEvent.SpeechEnded
        // 300 preroll + 300 + 600 pause + 300 + 200 trailing.
        assertEquals(1700L, ended.durationMs)
    }

    @Test fun utteranceIsCutAtMaxLength() {
        val vad = EnergyVad()
        val events = vad.feed(pcm(noise(400), tone(16_000)), chunk = 4096)
        assertEquals(VadEvent.SpeechStarted, events[0])
        val ended = events[1] as VadEvent.SpeechEnded
        assertEquals(VadEvent.EndReason.MAX_LENGTH, ended.reason)
        assertEquals(15_000L, ended.durationMs)
    }

    @Test fun thresholdFollowsTheNoiseFloor() {
        val vad = EnergyVad()
        // Loud room (RMS ~1000): threshold rises to ~3x the floor.
        assertTrue(vad.feed(noise(1000, amplitude = 1000)).isEmpty())
        assertTrue(vad.threshold > 2500.0)
        // A tone at RMS ~1414 is "speech" in a quiet room but not here.
        assertTrue(vad.feed(tone(500, amplitude = 2000)).isEmpty())
        // A much louder voice still starts an utterance.
        assertEquals(VadEvent.SpeechStarted, vad.feed(tone(300, amplitude = 9000)).first())
    }

    @Test fun quietRoomUsesTheMinimumThreshold() {
        val vad = EnergyVad()
        vad.feed(noise(500))
        assertEquals(VadConfig().minThreshold, vad.threshold, 0.001)
        assertEquals(VadEvent.SpeechStarted, vad.feed(tone(200, amplitude = 2000)).first())
    }

    @Test fun thresholdBoostSuppressesQuieterSound() {
        val vad = EnergyVad()
        vad.feed(noise(400))
        vad.thresholdBoost = 20.0
        assertTrue(vad.feed(tone(500)).isEmpty())
        vad.thresholdBoost = 1.0
        assertEquals(VadEvent.SpeechStarted, vad.feed(tone(200)).first())
    }

    @Test fun resetDropsTheUtteranceInProgress() {
        val vad = EnergyVad()
        assertEquals(VadEvent.SpeechStarted, vad.feed(pcm(noise(400), tone(300))).first())
        vad.reset()
        assertFalse(vad.inSpeech)
        assertTrue(vad.feed(noise(1500)).isEmpty())
    }

    @Test fun rmsOfASineIsAmplitudeOverRoot2() {
        assertEquals(6000 / Math.sqrt(2.0), rms(tone(100)), 30.0)
        assertEquals(0.0, rms(ShortArray(0)), 0.0)
    }
}
