package com.edgedeck.inference

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.GenerationParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationLogicTest {
    private var n = 0
    private fun msg(role: ChatRole, text: String, error: String? = null, stopped: Boolean = false) =
        ChatMessage(id = "id${n++}", role = role, text = text, createdAtEpochMs = 0L, error = error, stopped = stopped)

    private fun conv(vararg messages: ChatMessage) =
        Conversation(id = "c1", title = "t", modelId = "m1", createdAtEpochMs = 0, updatedAtEpochMs = 0, messages = messages.toList())

    // ---- history mapping

    @Test fun mapsHistoryExcludingLastUserErrorsEmptyAndSystem() {
        val c = conv(
            msg(ChatRole.SYSTEM, "sys"),
            msg(ChatRole.USER, "hi"),
            msg(ChatRole.MODEL, "hello"),
            msg(ChatRole.USER, "q2"),
            msg(ChatRole.MODEL, "", error = "boom"),
            msg(ChatRole.MODEL, "   "),
            msg(ChatRole.USER, "q3"),
            msg(ChatRole.MODEL, "partial", stopped = true),
            msg(ChatRole.USER, "new question"),
        )
        val r = ChatHistoryMapper.map(c) as GenerationRequest.Valid
        assertEquals("new question", r.userText)
        assertEquals(
            listOf(
                HistoryTurn(TurnRole.USER, "hi"),
                HistoryTurn(TurnRole.MODEL, "hello"),
                HistoryTurn(TurnRole.USER, "q2"),
                HistoryTurn(TurnRole.USER, "q3"),
                HistoryTurn(TurnRole.MODEL, "partial"),
            ),
            r.priorTurns,
        )
    }

    @Test fun errorWithTextIsExcluded() {
        assertNull(ChatHistoryMapper.toTurn(msg(ChatRole.MODEL, "some text", error = "failed")))
    }

    @Test fun invalidRequests() {
        assertTrue(ChatHistoryMapper.map(conv()) is GenerationRequest.Invalid)
        assertTrue(ChatHistoryMapper.map(conv(msg(ChatRole.USER, "a"), msg(ChatRole.MODEL, "b"))) is GenerationRequest.Invalid)
        assertTrue(ChatHistoryMapper.map(conv(msg(ChatRole.USER, "  "))) is GenerationRequest.Invalid)
    }

    @Test fun firstMessageHasEmptyHistory() {
        val r = ChatHistoryMapper.map(conv(msg(ChatRole.USER, "hello"))) as GenerationRequest.Valid
        assertTrue(r.priorTurns.isEmpty())
    }

    // ---- conversation reuse

    private val key = ConversationKey("c1", GenerationParams(), "", 1)
    private val history = listOf(HistoryTurn(TurnRole.USER, "hi"), HistoryTurn(TurnRole.MODEL, "hello"))

    @Test fun reuseOnlyWhenKeyAndHistoryMatch() {
        assertTrue(ConversationPlanner.canReuse(key, history, key, history))
        assertTrue(ConversationPlanner.canReuse(key, history, key, listOf(HistoryTurn(TurnRole.USER, "hi "), HistoryTurn(TurnRole.MODEL, "hello\n"))))
        assertFalse(ConversationPlanner.canReuse(null, history, key, history))
        assertFalse(ConversationPlanner.canReuse(key, null, key, history))
        assertFalse(ConversationPlanner.canReuse(key, history, key.copy(conversationId = "c2"), history))
        assertFalse(ConversationPlanner.canReuse(key, history, key.copy(params = GenerationParams(temperature = 0.1)), history))
        assertFalse(ConversationPlanner.canReuse(key, history, key.copy(systemPrompt = "be brief"), history))
        assertFalse(ConversationPlanner.canReuse(key, history, key.copy(engineEpoch = 2), history))
        assertFalse(ConversationPlanner.canReuse(key, history, key, history.take(1)))
        assertFalse(ConversationPlanner.canReuse(key, history, key, listOf(history[0], HistoryTurn(TurnRole.MODEL, "edited"))))
    }

    // ---- chunk accumulation

    @Test fun deltaChunksAppend() {
        val acc = ChunkAccumulator(ChunkAccumulator.Mode.DELTA)
        assertEquals("Hel", acc.accept("Hel"))
        assertEquals("", acc.accept(""))
        assertEquals("lo", acc.accept("lo"))
        assertEquals("Hello", acc.text)
        assertEquals(3, acc.chunks)
    }

    @Test fun cumulativeChunksEmitSuffix() {
        val acc = ChunkAccumulator(ChunkAccumulator.Mode.CUMULATIVE)
        assertEquals("Hel", acc.accept("Hel"))
        assertEquals("lo", acc.accept("Hello"))
        assertEquals("", acc.accept("Hello"))
        assertEquals("", acc.accept("Help"))
        assertEquals("Help", acc.text)
    }

    // ---- stats

    @Test fun statsKeepUnmeasuredAsNull() {
        val s = StatsMapper.build(BackendKind.CPU, 120, 900, 7, null)
        assertEquals(120L, s.wallTtftMs)
        assertNull(s.runtimeTtftSec)
        assertNull(s.runtimeDecodeTokens)
        assertEquals(7, s.streamedChunks)

        val zeros = StatsMapper.build(BackendKind.GPU, null, 10, 0, RuntimeBenchmark(0.0, 0.0, 0, 0, Double.NaN, 0.0))
        assertNull(zeros.runtimeTtftSec)
        assertNull(zeros.runtimePrefillTokens)
        assertNull(zeros.runtimeDecodeTokens)
        assertNull(zeros.runtimePrefillTokPerSec)
        assertNull(zeros.runtimeDecodeTokPerSec)

        val real = StatsMapper.build(BackendKind.NPU, 50, 800, 30, RuntimeBenchmark(1.5, 0.08, 12, 30, 400.0, 35.5))
        assertEquals(0.08, real.runtimeTtftSec!!, 1e-9)
        assertEquals(12, real.runtimePrefillTokens)
        assertEquals(30, real.runtimeDecodeTokens)
        assertEquals(35.5, real.runtimeDecodeTokPerSec!!, 1e-9)
        assertEquals(BackendKind.NPU, real.backend)
    }

    @Test fun logSeverityNames() {
        assertEquals("ERROR", LogSeverityNames.normalize(" error "))
        assertEquals("VERBOSE", LogSeverityNames.normalize("VERBOSE"))
        assertNull(LogSeverityNames.normalize("LOUD"))
    }

    // ---- 0.20.0 mark durations and TPU hooks

    @Test fun markDurationsAndTpuMetricsInStats() {
        val withMarks = StatsMapper.build(
            BackendKind.NPU, 10, 100, 3,
            RuntimeBenchmark(1.0, 0.1, 5, 6, 50.0, 20.0, mapOf("prefill" to 0.2, "bad" to Double.NaN)),
            TpuHookMetrics(105.0, 20.681),
        )
        assertEquals(mapOf("prefill" to 0.2), withMarks.runtimeMarkDurationsSec)
        assertEquals(105.0, withMarks.tpuTileTimeUs!!, 1e-9)
        assertEquals(20.681, withMarks.tpuEnergyUj!!, 1e-9)

        val noMarks = StatsMapper.build(BackendKind.CPU, 10, 100, 3, RuntimeBenchmark(1.0, 0.1, 5, 6, 50.0, 20.0, emptyMap()))
        assertNull(noMarks.runtimeMarkDurationsSec)
        assertNull(noMarks.tpuTileTimeUs)
        assertNull(noMarks.tpuEnergyUj)
    }

    @Test fun parsesDocSampleFormats() {
        assertEquals(105.0, TpuHooks.parseTileTimeUs("Average TPU tile time (us): 105")!!, 1e-9)
        assertEquals(20.681, TpuHooks.parseEnergyUj("Average TPU Energy consumed per inference(uJ): 20.681")!!, 1e-9)
    }

    @Test fun parserIsTolerant() {
        val dump = """
            header line
            average tpu tile time ( us ) = 99.5
            Average TPU tile time (us):   110
            AVERAGE TPU ENERGY CONSUMED PER INFERENCE (UJ) 1.5e1
        """.trimIndent()
        assertEquals(110.0, TpuHooks.parseTileTimeUs(dump)!!, 1e-9) // last value wins
        assertEquals(15.0, TpuHooks.parseEnergyUj(dump)!!, 1e-9)
    }

    @Test fun parserReturnsNullWhenMissingOrInvalid() {
        assertNull(TpuHooks.parseTileTimeUs(null))
        assertNull(TpuHooks.parseTileTimeUs(""))
        assertNull(TpuHooks.parseTileTimeUs("Average TPU tile time (us): n/a"))
        assertNull(TpuHooks.parseTileTimeUs("Average TPU tile time (us): 0"))
        assertNull(TpuHooks.parseEnergyUj("Average TPU tile time (us): 105"))
        assertTrue(TpuHooks.parse(null, null).isEmpty)
        val m = TpuHooks.parse("Average TPU Energy consumed per inference(uJ): 20.681", "Average TPU tile time (us): 105")
        assertEquals(TpuHookMetrics(105.0, 20.681), m)
    }

    @Test fun hookConfigTextproto() {
        val cfg = TpuHooks.config("/data/user/0/app/files/tensor_hooks/power.txt", "/data/x/tile_time.txt")
        assertEquals(
            "dump_power_metrics: true\n" +
                "power_dump_path: \"/data/user/0/app/files/tensor_hooks/power.txt\"\n" +
                "dump_tpu_tile_time_metrics: true\n" +
                "tpu_tile_time_metrics_dump_path: \"/data/x/tile_time.txt\"\n",
            cfg,
        )
        assertTrue(TpuHooks.config("/a\"b", "/c").contains("\"/a\\\"b\""))
    }
}
