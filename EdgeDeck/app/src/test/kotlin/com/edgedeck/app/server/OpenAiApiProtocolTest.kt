package com.edgedeck.app.server

import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.ChatToolCall
import com.edgedeck.domain.ChatToolChoice
import com.edgedeck.domain.ToolChoiceMode
import com.edgedeck.domain.ToolDefinition
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.WavFormat
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class OpenAiApiProtocolTest {
    @Test fun parsesOpenAiMessagesAndSamplingOptions() {
        val request = OpenAiApiProtocol.parseChatRequest(
            """{"model":"Gemma local","messages":[{"role":"system","content":"Be concise"},{"role":"user","content":"Hi"}],"temperature":0.4,"top_p":0.8,"max_tokens":96,"stream":true}""",
            GenerationParams(),
        )
        assertEquals("Gemma local", request.model)
        assertEquals(listOf(ChatRole.USER to "Hi"), request.messages.map { it.role to it.text })
        assertEquals("Be concise", request.requestedSystemPrompt)
        assertEquals(0.4, request.params.temperature, 0.0)
        assertEquals(0.8, request.params.topP, 0.0)
        assertEquals(96, request.params.maxOutputTokens)
        assertTrue(request.stream)
    }

    @Test fun mapsAssistantHistoryAndUsesDefaultSystemPrompt() {
        val request = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","messages":[{"role":"assistant","content":"Earlier answer"},{"role":"user","content":"Follow up"}]}""",
            GenerationParams(),
        )
        val conversation = request.toConversation(
            loadedModelId = "model-id",
            defaultSystemPrompt = "App default",
            nowEpochMs = 123L,
            newId = { "id" },
        )
        assertEquals("model-id", conversation.modelId)
        assertEquals("App default", conversation.systemPrompt)
        assertEquals(listOf(ChatRole.MODEL, ChatRole.USER), conversation.messages.map { it.role })
        assertEquals(123L, conversation.createdAtEpochMs)
    }

    @Test fun parsesOpenAiTextContentArraysAndRejectsUnknownContent() {
        val request = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","messages":[{"role":"user","content":[{"type":"text","text":"Hi"},{"type":"text","text":" there"}]}]}""",
            GenerationParams(),
        )
        assertEquals("Hi there", request.messages.single().text)
        assertFailure("""{"model":"local","messages":[{"role":"user","content":[{"type":"image","data":"abc"}]}]}""")
    }

    @Test fun parsesInlineImageAndWavAudioContent() {
        val image = Base64.getEncoder().encodeToString(png1x1())
        val audio = Base64.getEncoder().encodeToString(wavPcm16())
        val request = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","messages":[{"role":"user","content":[{"type":"text","text":"Describe this"},{"type":"image_url","image_url":{"url":"data:image/png;base64,$image","detail":"auto"}},{"type":"input_audio","input_audio":{"data":"$audio","format":"wav"}}]}]}""",
            GenerationParams(),
        )
        assertEquals("Describe this", request.messages.single().text)
        assertEquals(listOf(AttachmentKind.IMAGE, AttachmentKind.AUDIO), request.messages.single().media.map { it.kind })
        assertEquals(png1x1().toList(), request.messages.single().media[0].bytes.toList())
        assertEquals(wavPcm16().toList(), request.messages.single().media[1].bytes.toList())
        assertEquals(1, request.imageCount)
        assertEquals(1, request.audioCount)
    }

    @Test fun mapsImageDetailToOneRequestBudgetWithoutSilentlyMixingPerImageLevels() {
        val image = Base64.getEncoder().encodeToString(png1x1())
        val low = """{"type":"image_url","image_url":{"url":"data:image/png;base64,$image","detail":"low"}}"""
        val high = """{"type":"image_url","image_url":{"url":"data:image/png;base64,$image","detail":"high"}}"""
        val auto = """{"type":"image_url","image_url":{"url":"data:image/png;base64,$image","detail":"auto"}}"""
        val single = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","messages":[{"role":"user","content":[$low]}]}""",
            GenerationParams(),
        )
        assertEquals(70, single.visualTokenBudget)
        assertFailure("""{"model":"local","messages":[{"role":"user","content":[$low,$high]}]}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":[$high,$auto]}]}""")
        val explicitOverride = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","visual_token_budget":280,"messages":[{"role":"user","content":[$low,$high]}]}""",
            GenerationParams(),
        )
        assertEquals(280, explicitOverride.visualTokenBudget)
        assertFailure("""{"model":"local","messages":[{"role":"user","content":[{"type":"image_url","image_url":{"url":"data:image/png;base64,$image","detail":12}}]}]}""")
    }

    @Test fun rejectsRemoteImagesUnsupportedAudioAndInvalidImageBytes() {
        val truncatedWav = Base64.getEncoder().encodeToString(WavFormat.pcm16Header(dataBytes = 2))
        assertFailure("""{"model":"local","messages":[{"role":"user","content":[{"type":"image_url","image_url":{"url":"https://example.com/image.png"}}]}]}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":[{"type":"input_audio","input_audio":{"data":"AQID","format":"mp3"}}]}]}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":[{"type":"input_audio","input_audio":{"data":"$truncatedWav","format":"wav"}}]}]}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":[{"type":"image_url","image_url":{"url":"data:image/png;base64,AQID"}}]}]}""")
    }

    @Test fun parsesToolDefinitionsChoiceAndToolResultRoundTrip() {
        val request = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","tools":[{"type":"function","function":{"name":"lookup","description":"Look up a value","parameters":{"type":"object","properties":{"q":{"type":"string"}},"required":["q"]}}}],"tool_choice":{"type":"function","function":{"name":"lookup"}},"messages":[{"role":"user","content":"Find it"},{"role":"assistant","content":null,"tool_calls":[{"id":"call-1","type":"function","function":{"name":"lookup","arguments":"{}"}}]},{"role":"tool","tool_call_id":"call-1","name":"lookup","content":"done"},{"role":"user","content":"Summarize"}]}""",
        )
        assertEquals("lookup", request.tools.single().name)
        assertEquals("lookup", request.toolChoice?.functionName)
        assertEquals(ChatRole.MODEL, request.messages[1].role)
        assertEquals("call-1", request.messages[1].toolCalls.single().id)
        assertEquals(ChatRole.TOOL, request.messages[2].role)
        assertEquals("call-1", request.messages[2].toolResult?.toolCallId)
        assertEquals(ChatRole.USER, request.messages.last().role)

        val conversation = request.toConversation("model", "", newId = { "x" })
        assertEquals(1, conversation.tools.size)
        assertEquals("lookup", conversation.messages[1].toolCalls.single().name)
        assertEquals("lookup", conversation.messages[2].toolResult?.name)
    }

    @Test fun acceptsToolResultAsFinalMessageAndRejectsBrokenCorrelation() {
        val base = """{"type":"function","function":{"name":"click","parameters":{"type":"object"}}}"""
        val request = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","tools":[$base],"messages":[{"role":"user","content":"Click"},{"role":"assistant","tool_calls":[{"id":"c1","type":"function","function":{"name":"click","arguments":"{}"}}]},{"role":"tool","tool_call_id":"c1","content":"done"}]}""",
            GenerationParams(),
        )
        assertEquals(ChatRole.TOOL, request.messages.last().role)
        assertFailure("""{"model":"local","messages":[{"role":"tool","tool_call_id":"missing","content":"done"}]}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":"Click"},{"role":"assistant","tool_calls":[{"id":"c1","type":"function","function":{"name":"click","arguments":"{}"}}]},{"role":"user","content":"Next"}]}""")
    }

    @Test fun validatesGeneratedToolCallsAgainstSchemasAndToolChoice() {
        val tools = listOf(ToolDefinition(name = "lookup", parametersJson = """{"type":"object"}"""))
        val call = ChatToolCall("call-1", "lookup", "{}")
        assertNull(OpenAiApiProtocol.toolCallOutputProblem(tools, ChatToolChoice(ToolChoiceMode.AUTO), listOf(call)))
        assertNull(OpenAiApiProtocol.toolCallOutputProblem(tools, ChatToolChoice(ToolChoiceMode.REQUIRED), listOf(call)))
        assertNull(OpenAiApiProtocol.toolCallOutputProblem(tools, ChatToolChoice(ToolChoiceMode.FUNCTION, "lookup"), listOf(call)))
        assertTrue(OpenAiApiProtocol.toolCallOutputProblem(tools, ChatToolChoice(ToolChoiceMode.REQUIRED), emptyList())!!.contains("no tool call"))
        assertTrue(OpenAiApiProtocol.toolCallOutputProblem(tools, ChatToolChoice(ToolChoiceMode.NONE), listOf(call))!!.contains("tool_choice 'none'"))
        assertTrue(OpenAiApiProtocol.toolCallOutputProblem(tools, ChatToolChoice(ToolChoiceMode.FUNCTION, "other"), listOf(call))!!.contains("forced function"))
        assertTrue(OpenAiApiProtocol.toolCallOutputProblem(tools, null, listOf(call.copy(name = "undeclared")))!!.contains("undeclared function"))
        val tooMany = (0..OpenAiApiProtocol.MAX_TOOL_CALLS_PER_MESSAGE).map { call.copy(id = "call-$it") }
        assertTrue(OpenAiApiProtocol.toolCallOutputProblem(tools, null, tooMany)!!.contains("more than"))
    }

    @Test fun parsesToolChoiceModesStructuredOutputThinkingAndVisionBudget() {
        val parsed = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","tools":[{"type":"function","function":{"name":"search","parameters":{"type":"object"}}}],"tool_choice":"required","response_format":{"type":"json_schema","json_schema":{"name":"answer","strict":true,"schema":{"type":"object","properties":{"ok":{"type":"boolean"}},"required":["ok"]}}},"thinking_config":{"enable_thinking":true,"thinking_token_budget":256},"visual_token_budget":280,"messages":[{"role":"user","content":"Go"}]}""",
            GenerationParams(),
        )
        assertEquals("REQUIRED", parsed.toolChoice?.mode?.name)
        assertEquals("json_schema:answer", parsed.responseFormat?.type)
        assertEquals(256, parsed.thinking?.tokenBudget)
        assertEquals(280, parsed.visualTokenBudget)
        assertEquals("json_object", OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","messages":[{"role":"user","content":"json"}],"response_format":{"type":"json_object"}}""",
            GenerationParams(),
        ).responseFormat?.type)
        assertFailure("""{"model":"local","tools":[{"type":"function","function":{"name":"x","parameters":{"type":"object"}}}],"tool_choice":{"type":"function","function":{"name":"missing"}},"messages":[{"role":"user","content":"x"}]}""")
    }

    @Test fun defaultsOutputLimitAndRejectsUnsafeOrUnsupportedOptions() {
        val defaults = GenerationParams(maxOutputTokens = 9_000)
        val parsed = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","messages":[{"role":"user","content":"Hi"}]}""",
            defaults,
        )
        assertEquals(OpenAiApiProtocol.MAX_OUTPUT_TOKENS, parsed.params.maxOutputTokens)
        assertFalse(parsed.stream)

        assertFailure("""{"model":"local","messages":[{"role":"user","content":"Hi"}],"temperature":3}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":"Hi"}],"tools":[{}]}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":"Hi"}],"tools":[{"type":"function","function":{"name":"x","strict":true,"parameters":{"type":"object"}}}]}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":"Hi"}],"parallel_tool_calls":false}""")
        assertFailure("""{"model":"local","messages":[{"role":"assistant","content":"No final user"}]}""")
    }

    @Test fun acceptsPromptAtCombinedCharacterLimitWithoutDoubleCountingSystemText() {
        val system = "s".repeat(130_000)
        val user = "u".repeat(OpenAiApiProtocol.MAX_PROMPT_CHARS - system.length)
        val request = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","messages":[{"role":"system","content":"$system"},{"role":"user","content":"$user"}]}""",
            GenerationParams(),
        )
        assertEquals(system, request.requestedSystemPrompt)
        assertEquals(user, request.messages.single().text)
    }

    @Test fun buildsModelsCompletionAndStreamingToolResponses() {
        val models = Json.parseToJsonElement(
            OpenAiApiProtocol.modelsResponse(
                com.edgedeck.domain.ModelEntry("id", "Model A", "model.litertlm", "/model", 1, "hash", 0),
                10,
            ),
        ).jsonObject
        assertEquals("list", models.getValue("object").jsonPrimitive.content)
        val listedModel = models.getValue("data").jsonArray.single().jsonObject
        assertEquals("Model A", listedModel.getValue("id").jsonPrimitive.content)
        val capabilities = listedModel.getValue("capabilities").jsonObject
        assertFalse(capabilities.getValue("api_supports_tool_calls").jsonPrimitive.content.toBoolean())
        assertFalse(capabilities.getValue("api_supports_visual_token_budget").jsonPrimitive.content.toBoolean())
        assertTrue(capabilities.getValue("api_supports_json_schema").jsonPrimitive.content.toBoolean())

        val calls = listOf(ChatToolCall("call-1", "lookup", """{"q":"x"}"""))
        val completion = Json.parseToJsonElement(
            OpenAiApiProtocol.completionResponse("x", 10, "Model A", "", null, calls),
        ).jsonObject
        val choice = completion.getValue("choices").jsonArray.single().jsonObject
        assertEquals("tool_calls", choice.getValue("finish_reason").jsonPrimitive.content)
        val call = choice.getValue("message").jsonObject.getValue("tool_calls").jsonArray.single().jsonObject
        assertEquals("call-1", call.getValue("id").jsonPrimitive.content)
        assertEquals("""{"q":"x"}""", call.getValue("function").jsonObject.getValue("arguments").jsonPrimitive.content)
        val chunk = Json.parseToJsonElement(
            OpenAiApiProtocol.streamChunk("x", 10, "Model A", toolCalls = calls, finishReason = "tool_calls"),
        ).jsonObject
        assertEquals("tool_calls", chunk.getValue("choices").jsonArray.single().jsonObject.getValue("finish_reason").jsonPrimitive.content)
        assertEquals("lookup", chunk.getValue("choices").jsonArray.single().jsonObject
            .getValue("delta").jsonObject.getValue("tool_calls").jsonArray.single().jsonObject
            .getValue("function").jsonObject.getValue("name").jsonPrimitive.content)

        val textChunk = Json.parseToJsonElement(OpenAiApiProtocol.streamChunk("x", 10, "Model A", text = "Hi")).jsonObject
        assertEquals("chat.completion.chunk", textChunk.getValue("object").jsonPrimitive.content)
        assertEquals("Hi", textChunk.getValue("choices").jsonArray.single().jsonObject
            .getValue("delta").jsonObject.getValue("content").jsonPrimitive.content)
    }

    private fun assertFailure(body: String) {
        try {
            OpenAiApiProtocol.parseChatRequest(body, GenerationParams())
            throw AssertionError("Expected request to be rejected")
        } catch (expected: OpenAiApiFailure) {
            assertTrue(expected.status in 400..499)
        }
    }

    private fun png1x1(): ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x00,
    )

    private fun wavPcm16(): ByteArray {
        val header = WavFormat.pcm16Header(dataBytes = 2)
        return header + byteArrayOf(0, 0)
    }
}
