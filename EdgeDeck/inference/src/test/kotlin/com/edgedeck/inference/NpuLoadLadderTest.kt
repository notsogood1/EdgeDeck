package com.edgedeck.inference

import com.edgedeck.domain.BackendKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NpuLoadLadderTest {
    private val npuAll = EncoderPlan(BackendKind.NPU, BackendKind.NPU, 4)

    @Test fun configuredThenDefaultsThenTextOnly() {
        val a = NpuLoadLadder.attempts(npuAll)
        assertEquals(3, a.size)
        assertEquals(npuAll, a[0])
        assertEquals(EncoderPlan(BackendKind.GPU, BackendKind.CPU, 4), a[1])
        assertEquals(EncoderPlan.NONE, a[2])
    }

    @Test fun duplicatesDropped() {
        // Already on the defaults: only the text-only retry remains.
        assertEquals(
            listOf(EncoderPlan(BackendKind.GPU, BackendKind.CPU, 4), EncoderPlan.NONE),
            NpuLoadLadder.attempts(EncoderPlan(BackendKind.GPU, BackendKind.CPU, 4)),
        )
        // Vision-only model: audio stays off in every attempt.
        assertEquals(
            listOf(EncoderPlan(BackendKind.NPU, null, 2), EncoderPlan(BackendKind.GPU, null, 2), EncoderPlan.NONE),
            NpuLoadLadder.attempts(EncoderPlan(BackendKind.NPU, null, 2)),
        )
        // Text-only model: a single attempt.
        assertEquals(listOf(EncoderPlan.NONE), NpuLoadLadder.attempts(EncoderPlan.NONE))
    }

    @Test fun messagesNameEveryConfiguration() {
        val failures = listOf(npuAll to "E1", EncoderPlan(BackendKind.GPU, BackendKind.CPU, 4) to "E2")
        val note = NpuLoadLadder.recoveredNote(failures, EncoderPlan.NONE)
        assertTrue(note, note.startsWith("The text decoder loaded on the NPU with text only"))
        assertTrue(note.contains("vision encoder NPU, audio encoder NPU → E1"))
        assertTrue(note.contains("vision encoder GPU, audio encoder CPU → E2"))
        assertTrue(note.contains("Image and audio input are off"))
        val failed = NpuLoadLadder.failedMessage(failures + (EncoderPlan.NONE to "E3"))
        assertTrue(failed.startsWith("NPU initialization failed in all 3 configurations"))
        assertTrue(failed.contains("3) text only (no vision/audio encoder): E3"))
        assertEquals("only", NpuLoadLadder.failedMessage(listOf(EncoderPlan.NONE to "only")))
    }
}
