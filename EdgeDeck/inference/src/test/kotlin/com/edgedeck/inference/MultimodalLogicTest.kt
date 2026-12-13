package com.edgedeck.inference

import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.ChatToolCall
import com.edgedeck.domain.ChatToolResult
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.ModalitySupport
import com.edgedeck.domain.ModelInspection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultimodalLogicTest {
    private var n = 0
    private val all = EngineMediaSupport(vision = true, audio = true, maxNumImages = 4)
    private val visionOnly = EngineMediaSupport(vision = true, audio = false, maxNumImages = 2)

    private fun img(path: String, id: String = "a${n++}") =
        Attachment(id, AttachmentKind.IMAGE, path, "image/jpeg", 10)
    private fun wav(path: String, id: String = "a${n++}") =
        Attachment(id, AttachmentKind.AUDIO, path, "audio/wav", 10)

    private fun msg(role: ChatRole, text: String, attachments: List<Attachment> = emptyList(), error: String? = null) =
        ChatMessage("m${n++}", role, text, 0L, error = error, attachments = attachments)

    private fun conv(vararg messages: ChatMessage) =
        Conversation("c1", "t", "m1", 0, 0, messages.toList())

    private fun existing(vararg paths: String): (String) -> Boolean = { it in paths.toSet() }

    // ---- new user turn

    @Test fun userTurnCarriesMediaAndPartsAreTextFirst() {
        val a1 = wav("/f/a.wav"); val i1 = img("/f/1.jpg"); val i2 = img("/f/2.png")
        val r = ChatHistoryMapper.map(
            conv(msg(ChatRole.USER, "what is this?", listOf(a1, i1, i2))),
            all, existing("/f/a.wav", "/f/1.jpg", "/f/2.png"),
        ) as GenerationRequest.Valid
        assertEquals("what is this?", r.userText)
        assertEquals(3, r.userMedia.size)
        assertEquals(
            listOf(
                UserPart.Text("what is this?"),
                UserPart.Image("/f/1.jpg"),
                UserPart.Image("/f/2.png"),
                UserPart.Audio("/f/a.wav"),
            ),
            UserContentPlan.parts(r.userText, r.userMedia),
        )
        assertEquals(HistoryTurn(TurnRole.USER, "what is this?", r.userMedia), r.userTurn)
    }

    @Test fun textIsFirstEvenWhenEmpty() {
        val parts = UserContentPlan.parts("", listOf(TurnMedia(AttachmentKind.AUDIO, "/a.wav", "x")))
        assertEquals(listOf(UserPart.Text(""), UserPart.Audio("/a.wav")), parts)
        assertEquals(listOf(UserPart.Text("hi")), UserContentPlan.parts("hi", emptyList()))
    }

    @Test fun attachmentOnlyMessageIsValid() {
        val r = ChatHistoryMapper.map(conv(msg(ChatRole.USER, "", listOf(img("/p.jpg")))), all, existing("/p.jpg"))
        assertTrue(r is GenerationRequest.Valid)
        assertTrue(ChatHistoryMapper.map(conv(msg(ChatRole.USER, " ")), all) is GenerationRequest.Invalid)
    }

    @Test fun missingModalityIsAnErrorNotDropped() {
        val image = ChatHistoryMapper.map(conv(msg(ChatRole.USER, "x", listOf(img("/p.jpg")))), EngineMediaSupport.TEXT_ONLY, existing("/p.jpg"))
        assertTrue((image as GenerationRequest.Invalid).reason.contains("vision"))
        val audio = ChatHistoryMapper.map(conv(msg(ChatRole.USER, "x", listOf(wav("/a.wav")))), visionOnly, existing("/a.wav"))
        assertTrue((audio as GenerationRequest.Invalid).reason.contains("audio"))
        // Default support is text-only.
        assertTrue(ChatHistoryMapper.map(conv(msg(ChatRole.USER, "x", listOf(img("/p.jpg"))))) is GenerationRequest.Invalid)
    }

    @Test fun tooManyImagesAndMissingFileAreErrors() {
        val three = listOf(img("/1.jpg"), img("/2.jpg"), img("/3.jpg"))
        val r = ChatHistoryMapper.map(conv(msg(ChatRole.USER, "x", three)), visionOnly, existing("/1.jpg", "/2.jpg", "/3.jpg"))
        assertTrue((r as GenerationRequest.Invalid).reason.contains("at most 2"))
        val gone = ChatHistoryMapper.map(conv(msg(ChatRole.USER, "x", listOf(img("/gone.jpg")))), all, existing())
        assertTrue((gone as GenerationRequest.Invalid).reason.contains("/gone.jpg"))
    }

    // ---- history rebuild

    @Test fun historyKeepsAttachmentsAndMarksMissingFiles() {
        val kept = img("/f/kept.jpg", "k")
        val c = conv(
            msg(ChatRole.USER, "look", listOf(kept, img("/f/deleted.jpg"))),
            msg(ChatRole.MODEL, "a cat"),
            msg(ChatRole.USER, "", listOf(wav("/f/gone.wav"))),
            msg(ChatRole.MODEL, "no audio"),
            msg(ChatRole.USER, "next"),
        )
        val r = ChatHistoryMapper.map(c, all, existing("/f/kept.jpg")) as GenerationRequest.Valid
        assertEquals(
            listOf(
                HistoryTurn(TurnRole.USER, "look\n${ChatHistoryMapper.IMAGE_MISSING}", listOf(TurnMedia(AttachmentKind.IMAGE, "/f/kept.jpg", "k"))),
                HistoryTurn(TurnRole.MODEL, "a cat"),
                HistoryTurn(TurnRole.USER, ChatHistoryMapper.AUDIO_MISSING),
                HistoryTurn(TurnRole.MODEL, "no audio"),
            ),
            r.priorTurns,
        )
    }

    @Test fun historyMediaWithoutEncoderBecomesMarker() {
        val c = conv(msg(ChatRole.USER, "hear", listOf(wav("/a.wav"))), msg(ChatRole.MODEL, "ok"), msg(ChatRole.USER, "then"))
        val r = ChatHistoryMapper.map(c, visionOnly, existing("/a.wav")) as GenerationRequest.Valid
        assertEquals(HistoryTurn(TurnRole.USER, "hear\n${ChatHistoryMapper.AUDIO_NOT_SUPPORTED}"), r.priorTurns[0])
    }

    @Test fun mapsAssistantToolCallsAndToolResultsToNativeHistoryAndContinuation() {
        val call = ChatToolCall("call-1", "lookup", "{\"q\":\"x\"}")
        val user = msg(ChatRole.USER, "Look this up")
        val assistant = ChatMessage("assistant-call", ChatRole.MODEL, "", 0L, toolCalls = listOf(call))
        val result = ChatMessage("tool-result", ChatRole.TOOL, "{\"value\":1}", 0L, toolResult = ChatToolResult("call-1", "lookup"))
        val nextUser = msg(ChatRole.USER, "Summarize")

        val history = ChatHistoryMapper.map(conv(user, assistant, result, nextUser), all) as GenerationRequest.Valid
        assertEquals(
            listOf(
                HistoryTurn(TurnRole.USER, "Look this up"),
                HistoryTurn(TurnRole.MODEL, "", toolCalls = listOf(call)),
                HistoryTurn(TurnRole.TOOL, "{\"value\":1}", toolResult = ChatToolResult("call-1", "lookup")),
            ),
            history.priorTurns,
        )

        val continuation = ChatHistoryMapper.map(conv(user, assistant, result), all) as GenerationRequest.Valid
        assertEquals(TurnRole.TOOL, continuation.userTurn.role)
        assertEquals(ChatToolResult("call-1", "lookup"), continuation.userTurn.toolResult)
        assertEquals("{\"value\":1}", continuation.userTurn.text)
    }

    @Test fun erroredUserTurnWithAttachmentsIsExcluded() {
        assertNull(ChatHistoryMapper.toTurn(msg(ChatRole.USER, "x", listOf(img("/p.jpg")), error = "e"), all) { true })
    }

    // ---- conversation reuse

    @Test fun attachmentsArePartOfTurnIdentity() {
        val key = ConversationKey("c1", GenerationParams(), "", 1)
        val media = listOf(TurnMedia(AttachmentKind.IMAGE, "/1.jpg", "a"))
        val withMedia = listOf(HistoryTurn(TurnRole.USER, "q", media), HistoryTurn(TurnRole.MODEL, "r"))
        assertTrue(ConversationPlanner.canReuse(key, withMedia, key, withMedia))
        assertFalse(ConversationPlanner.canReuse(key, withMedia, key, listOf(HistoryTurn(TurnRole.USER, "q"), withMedia[1])))
        val otherFile = listOf(HistoryTurn(TurnRole.USER, "q", listOf(media[0].copy(path = "/2.jpg"))), withMedia[1])
        assertFalse(ConversationPlanner.canReuse(key, withMedia, key, otherFile))
    }

    @Test fun storedUserTurnMatchesRemappedHistory() {
        // What the engine records after a turn must equal what the mapper rebuilds next time, so the
        // native conversation is reused.
        val sent = msg(ChatRole.USER, "describe", listOf(img("/p.jpg", "i")))
        val first = ChatHistoryMapper.map(conv(sent), all, existing("/p.jpg")) as GenerationRequest.Valid
        val second = ChatHistoryMapper.map(conv(sent, msg(ChatRole.MODEL, "a dog"), msg(ChatRole.USER, "more")), all, existing("/p.jpg"))
            as GenerationRequest.Valid
        val key = ConversationKey("c1", GenerationParams(), "", 1)
        val native = first.priorTurns + first.userTurn + HistoryTurn(TurnRole.MODEL, "a dog")
        assertTrue(ConversationPlanner.canReuse(key, native, key, second.priorTurns))
    }

    // ---- encoder plan / backend mapping

    private fun inspection(vision: Boolean, audio: Boolean, modalities: ModalitySupport? = null) = ModelInspection(
        modelType = "LLM", supportedBackends = listOf(BackendKind.CPU), npuBrand = null, npuSocName = null,
        maxContextTokens = null, minRuntimeVersion = null, textInput = true, visionInput = vision, audioInput = audio,
        supportsThinking = null, defaultTemperature = null, defaultTopK = null, defaultTopP = null, modalities = modalities,
    )

    @Test fun encoderPlanFollowsModalitiesAndSettings() {
        val settings = AppSettings(visionBackend = BackendKind.NPU, audioBackend = BackendKind.CPU, maxNumImages = 3)
        assertEquals(EncoderPlan(BackendKind.NPU, BackendKind.CPU, 3), EncoderPlanner.plan(inspection(true, true), settings))
        assertEquals(EncoderPlan(BackendKind.NPU, null, 3), EncoderPlanner.plan(inspection(true, false), settings))
        assertEquals(EncoderPlan(null, BackendKind.CPU, null), EncoderPlanner.plan(inspection(false, true), settings))
        assertEquals(EncoderPlan.NONE, EncoderPlanner.plan(inspection(false, false), settings))
        assertEquals(EncoderPlan.NONE, EncoderPlanner.plan(null, settings))
        // Defaults from the LiteRT-LM docs: vision GPU, audio CPU.
        assertEquals(EncoderPlan(BackendKind.GPU, BackendKind.CPU, 4), EncoderPlanner.plan(inspection(true, true), AppSettings()))
        // ModalitySupport (with bundle-section fallback) wins over the raw flags.
        val m = ModalitySupport(vision = true, audio = false, visionEvidence = "sections", audioEvidence = "none")
        assertEquals(EncoderPlan(BackendKind.GPU, null, 4), EncoderPlanner.plan(inspection(false, true, m), AppSettings()))
        assertEquals(1, EncoderPlanner.plan(inspection(true, false), AppSettings(maxNumImages = 0)).maxNumImages)
    }

    @Test fun npuEncoderOnlyWhenSectionIsNpuCompiled() {
        val npu = AppSettings(visionBackend = BackendKind.NPU, audioBackend = BackendKind.NPU)
        // A bundle where only the text decoder carries DISPATCH_OP.
        val g5 = inspection(true, true).copy(npuCompiledSections = listOf("tf_lite_prefill_decode"))
        val plan = EncoderPlanner.plan(g5, npu)
        assertEquals(BackendKind.GPU, plan.visionBackend)
        assertEquals(BackendKind.CPU, plan.audioBackend)
        assertTrue(plan.note!!.contains("vision encoder in this model file is not compiled for the NPU"))
        assertTrue(plan.note!!.contains("audio encoder"))
        // NPU-compiled encoders keep the NPU.
        val compiled = inspection(true, true).copy(
            npuCompiledSections = listOf("tf_lite_prefill_decode", "tf_lite_vision_encoder", "tf_lite_audio_encoder_hw"),
        )
        assertEquals(EncoderPlan(BackendKind.NPU, BackendKind.NPU, 4), EncoderPlanner.plan(compiled, npu))
        // Not yet inspected: the user's choice is kept.
        assertEquals(EncoderPlan(BackendKind.NPU, BackendKind.NPU, 4), EncoderPlanner.plan(inspection(true, true), npu))
        // Non-NPU choices are never changed.
        assertEquals(EncoderPlan(BackendKind.CPU, BackendKind.CPU, 4),
            EncoderPlanner.plan(g5, AppSettings(visionBackend = BackendKind.CPU, audioBackend = BackendKind.CPU)))
    }

    /** Issue #14: LFM3-Omni-2B on GPU failed every conversation with the audio encoder on the GPU. */
    @Test fun audioEncoderNeverOnGpu() {
        val plan = EncoderPlanner.plan(inspection(true, true), AppSettings(visionBackend = BackendKind.GPU, audioBackend = BackendKind.GPU))
        assertEquals(BackendKind.GPU, plan.visionBackend)
        assertEquals(BackendKind.CPU, plan.audioBackend)
        assertTrue(plan.note!!.contains("audio encoder runs on CPU"))
        // CPU and an NPU-compiled audio section on NPU are kept as chosen.
        assertNull(EncoderPlanner.plan(inspection(true, true), AppSettings(audioBackend = BackendKind.CPU)).note)
        val npuAudio = inspection(true, true).copy(npuCompiledSections = listOf("tf_lite_audio_encoder_hw"))
        assertEquals(BackendKind.NPU, EncoderPlanner.plan(npuAudio, AppSettings(audioBackend = BackendKind.NPU)).audioBackend)
    }

    @Test fun conversationFailureNamesEncoderBackends() {
        val msg = EncoderPlanner.conversationFailureMessage(BackendKind.GPU, EncoderPlan(BackendKind.GPU, BackendKind.CPU, 4), "INTERNAL: x")
        assertEquals("Could not create conversation: INTERNAL: x (engine: main backend GPU, vision encoder GPU, audio encoder CPU)", msg)
        assertEquals("Could not create conversation: y (engine: main backend CPU)",
            EncoderPlanner.conversationFailureMessage(BackendKind.CPU, EncoderPlan.NONE, "y"))
    }

    @Test fun encoderPlanSupport() {
        assertEquals(EngineMediaSupport(true, false, 3), EncoderPlan(BackendKind.GPU, null, 3).support)
        assertEquals(EngineMediaSupport.TEXT_ONLY, EncoderPlan.NONE.support)
    }

    @Test fun failureMessageNamesEncoderBackends() {
        assertEquals("boom", EncoderPlanner.failureMessage(BackendKind.NPU, EncoderPlan.NONE, "boom"))
        val plan = EncoderPlan(BackendKind.GPU, BackendKind.CPU, 4)
        val vision = EncoderPlanner.failureMessage(BackendKind.NPU, plan, "Failed to create vision executor")
        assertTrue(vision, vision.startsWith("Initialization failed with the vision encoder backend GPU: Failed to create vision executor"))
        assertTrue(vision.contains("main backend NPU, vision encoder backend GPU, audio encoder backend CPU"))
        val other = EncoderPlanner.failureMessage(BackendKind.NPU, plan, "out of memory")
        assertEquals("out of memory (requested: main backend NPU, vision encoder backend GPU, audio encoder backend CPU)", other)
        val audio = EncoderPlanner.failureMessage(BackendKind.CPU, EncoderPlan(null, BackendKind.NPU, null), "audio encoder init failed")
        assertTrue(audio.startsWith("Initialization failed with the audio encoder backend NPU"))
    }
}
