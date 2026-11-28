package com.edgedeck.app.feature.chat

import com.edgedeck.app.feature.testEntry
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.Metric
import com.edgedeck.domain.PerformanceRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatLogicTest {

    private fun conv(modelId: String?) = Conversation("c", "t", modelId, 0, 0)
    private fun ready(id: String) = EngineState.Ready(id, BackendKind.GPU, 5, Metric.Unavailable("x"))

    @Test fun `title keeps short messages and collapses whitespace`() {
        assertEquals("Hello world", deriveTitle("  Hello \n  world  "))
    }

    @Test fun `title truncates long messages at a word boundary`() {
        val title = deriveTitle("Explain how the Tensor G5 NPU executes transformer attention layers in detail")
        assertTrue(title.endsWith("…"))
        assertTrue(title.length <= TITLE_MAX_CHARS + 1)
        assertEquals("Explain how the Tensor G5 NPU executes…", title)
    }

    @Test fun `title hard-cuts a single long word`() {
        val title = deriveTitle("x".repeat(100))
        assertEquals("x".repeat(40) + "…", title)
    }

    @Test fun `accumulator concatenates tokens and keeps completion stats`() {
        val stats = GenerationStats(BackendKind.CPU, wallTtftMs = 120)
        val acc = listOf(
            GenerationEvent.Token("Hel"), GenerationEvent.Token("lo"), GenerationEvent.Completed(stats),
            GenerationEvent.Token("ignored after completion"),
        ).fold(GenerationAccumulator()) { a, e -> a.apply(e) }
        assertEquals("Hello", acc.text)
        assertEquals(2, acc.chunks)
        assertEquals(stats, acc.stats)
        assertFalse(acc.stopped)
        assertNull(acc.error)
    }

    @Test fun `stopped event marks stopped with stats`() {
        val stats = GenerationStats(BackendKind.NPU)
        val acc = GenerationAccumulator().apply(GenerationEvent.Token("a")).apply(GenerationEvent.Stopped(stats))
        assertTrue(acc.stopped)
        assertEquals(stats, acc.stats)
        val msg = acc.toMessage("m", 1)
        assertTrue(msg.stopped)
        assertEquals("a", msg.text)
    }

    @Test fun `error event keeps partial text and message, blank message is described`() {
        val acc = GenerationAccumulator().apply(GenerationEvent.Token("par")).apply(GenerationEvent.Error("boom"))
        assertEquals("par", acc.text)
        assertEquals("boom", acc.error)
        val blank = GenerationAccumulator().apply(GenerationEvent.Error(" "))
        assertTrue(blank.error!!.isNotBlank())
    }

    @Test fun `interrupted is a no-op after terminal event`() {
        val acc = GenerationAccumulator().apply(GenerationEvent.Completed(GenerationStats(BackendKind.CPU)))
        assertEquals(acc, acc.interrupted(stoppedByUser = true, reason = null))
        val cut = GenerationAccumulator().interrupted(stoppedByUser = false, reason = null)
        assertTrue(cut.error!!.isNotBlank())
        assertTrue(GenerationAccumulator().interrupted(stoppedByUser = true, reason = null).stopped)
    }

    @Test fun `stats line shows dash for absent values and never zero`() {
        val line = statsLine(GenerationStats(BackendKind.GPU))
        assertEquals("TTFT (wall) — · decode (runtime) — · — tokens · GPU", line)
        assertFalse(line.contains("0"))
        val full = statsLine(GenerationStats(BackendKind.NPU, wallTtftMs = 210, runtimeDecodeTokens = 64, runtimeDecodeTokPerSec = 21.456))
        assertEquals("TTFT (wall) 210 ms · decode (runtime) 21.5 tok/s · 64 tokens · NPU", full)
        val withTile = statsLine(GenerationStats(BackendKind.NPU, tpuTileTimeUs = 812.44))
        assertTrue(withTile.endsWith(" · TPU tile 812.4 µs"))
    }

    @Test fun `generation record only when there is something real`() {
        assertNull(generationRecord("r", 1, "m", "M", BackendKind.CPU, GenerationAccumulator(stopped = true, finished = true)))
        val stats = GenerationStats(BackendKind.GPU)
        val rec = generationRecord("r", 1, "m", "M", BackendKind.CPU, GenerationAccumulator(stats = stats, finished = true))!!
        assertEquals(PerformanceRecord.Kind.GENERATION, rec.kind)
        assertEquals(BackendKind.GPU, rec.backend)
        assertEquals(stats, rec.generation)
        val err = generationRecord("r", 1, "m", "M", BackendKind.CPU, GenerationAccumulator(error = "e", finished = true))!!
        assertEquals("e", err.error)
        assertNull(err.generation)
        assertEquals(BackendKind.CPU, err.backend)
    }

    @Test fun `send block reasons`() {
        assertEquals(SendBlock.NoConversation, sendBlock(null, ready("m"), false, "hi"))
        assertEquals(SendBlock.Generating, sendBlock(conv("m"), ready("m"), true, "hi"))
        assertEquals(SendBlock.EngineNotReady, sendBlock(conv("m"), EngineState.Idle, false, "hi"))
        assertEquals(SendBlock.ModelMismatch, sendBlock(conv("other"), ready("m"), false, "hi"))
        assertEquals(SendBlock.EmptyInput, sendBlock(conv("m"), ready("m"), false, "  "))
        assertNull(sendBlock(conv("m"), ready("m"), false, "hi"))
        assertNull(sendBlock(conv(null), ready("m"), false, "hi"))
        // Attachments: empty text allowed, busy / unsupported block.
        assertNull(sendBlock(conv("m"), ready("m"), false, "", hasAttachments = true))
        assertEquals(SendBlock.AttachmentsBusy, sendBlock(conv("m"), ready("m"), false, "hi", attachmentsBusy = true))
        assertEquals(
            SendBlock.UnsupportedAttachment,
            sendBlock(conv("m"), ready("m"), false, "hi", hasAttachments = true, unsupportedAttachments = true),
        )
    }

    @Test fun `banner cases`() {
        val lib = listOf(testEntry("m"), testEntry("n"))
        assertEquals(ChatBanner.None, chatBanner(conv("m"), ready("m"), lib))
        assertEquals(ChatBanner.NoModel, chatBanner(conv(null), EngineState.Idle, lib))
        assertEquals(ChatBanner.WillUseLoaded("m"), chatBanner(conv(null), ready("m"), lib))
        assertEquals(ChatBanner.ModelMissing("gone", "m"), chatBanner(conv("gone"), ready("m"), lib))
        val failed = EngineState.Failed("m", BackendKind.NPU, "init failed")
        assertEquals(ChatBanner.NotReady("m", failed), chatBanner(conv("m"), failed, lib))
        assertEquals(ChatBanner.Mismatch("n", ready("m")), chatBanner(conv("n"), ready("m"), lib))
    }

    @Test fun `max output tokens parsing`() {
        assertEquals(OptionalValue(null), parseMaxOutputTokens(" "))
        assertEquals(OptionalValue(256), parseMaxOutputTokens("256"))
        assertNull(parseMaxOutputTokens("0"))
        assertNull(parseMaxOutputTokens("abc"))
        assertNull(parseTopK("0"))
        assertEquals(40, parseTopK("40"))
    }
}
