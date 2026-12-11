package com.edgedeck.app.server

import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.GenerationParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

class OpenAiApiProtocolTest {
    @Test fun parsesOpenAiMessagesAndSamplingOptions() {
        val request = OpenAiApiProtocol.parseChatRequest(
            """{"model":"Gemma local","messages":[{"role":"system","content":"Be concise"},{"role":"user","content":"Hi"}],"temperature":0.4,"top_p":0.8,"max_tokens":96,"stream":true}""",
            GenerationParams(),
        )
        assertEquals("Gemma local", request.model)
        assertEquals(listOf(ChatRole.USER to "Hi"), request.messages)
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

    @Test fun defaultsOutputLimitAndRejectsUnsafeOrUnsupportedOptions() {
        val defaults = GenerationParams(maxOutputTokens = 9_000)
        val parsed = OpenAiApiProtocol.parseChatRequest(
            """{"model":"local","messages":[{"role":"user","content":"Hi"}]}""",
            defaults,
        )
        assertEquals(OpenAiApiProtocol.MAX_OUTPUT_TOKENS, parsed.params.maxOutputTokens)
        assertFalse(parsed.stream)

        assertFailure("""{"model":"local","messages":[{"role":"user","content":"Hi"}],"temperature":3}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":[{"type":"text","text":"Hi"}]}]}""")
        assertFailure("""{"model":"local","messages":[{"role":"user","content":"Hi"}],"tools":[{}]}""")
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
        assertEquals(user, request.messages.single().second)
    }

    @Test fun buildsModelsAndCompletionResponsesAsJson() {
        val models = Json.parseToJsonElement(
            OpenAiApiProtocol.modelsResponse(
                com.edgedeck.domain.ModelEntry("id", "Model A", "model.litertlm", "/model", 1, "hash", 0),
                10,
            ),
        ).jsonObject
        assertEquals("list", models.getValue("object").jsonPrimitive.content)
        assertEquals("Model A", models.getValue("data").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)

        val chunk = Json.parseToJsonElement(OpenAiApiProtocol.streamChunk("x", 10, "Model A", text = "Hi")).jsonObject
        assertEquals("chat.completion.chunk", chunk.getValue("object").jsonPrimitive.content)
        assertEquals("Hi", chunk.getValue("choices").jsonArray.single().jsonObject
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
}
