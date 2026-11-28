package com.edgedeck.data.store

import androidx.datastore.core.CorruptionException
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelInspection
import com.edgedeck.domain.PerformanceRecord
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class JsonStoreSerializerTest {

    private suspend fun <T> roundTrip(serializer: KSerializer<T>, default: T, value: T): T {
        val subject = JsonStoreSerializer(serializer, default)
        val out = ByteArrayOutputStream()
        subject.writeTo(value, out)
        return subject.readFrom(ByteArrayInputStream(out.toByteArray()))
    }

    @Test
    fun libraryRoundTrips() = runTest {
        val state = LibraryState(
            listOf(
                ModelEntry(
                    id = "id", displayName = "Model", sourceName = "model.litertlm",
                    filePath = "/data/model.litertlm", sizeBytes = 123, sha256 = "ab", importedAtEpochMs = 9,
                    inspection = ModelInspection(
                        modelType = "LLM", supportedBackends = listOf(BackendKind.NPU), npuBrand = "GOOGLE_TENSOR",
                        npuSocName = "Tensor_G5", maxContextTokens = 2048, minRuntimeVersion = "0.18.0",
                        textInput = true, visionInput = true, audioInput = false, supportsThinking = true,
                        defaultTemperature = 1.0f, defaultTopK = 64, defaultTopP = 0.95f,
                    ),
                ),
                ModelEntry("id2", "Other", "o.litertlm", "/o", 1, "cd", 10, inspectionError = "failed"),
            ),
        )
        assertEquals(state, roundTrip(LibraryState.serializer(), LibraryState(), state))
    }

    @Test
    fun conversationsRoundTrip() = runTest {
        val stats = GenerationStats(BackendKind.GPU, wallTtftMs = 120, runtimeDecodeTokPerSec = 21.5, streamedChunks = 7)
        val state = ConversationsState(
            listOf(
                Conversation(
                    id = "c", title = "New chat", modelId = null, createdAtEpochMs = 1, updatedAtEpochMs = 2,
                    messages = listOf(
                        ChatMessage("m1", ChatRole.USER, "hello", 1),
                        ChatMessage("m2", ChatRole.MODEL, "hi", 2, stats = stats, stopped = true),
                    ),
                    params = GenerationParams(temperature = 0.2, maxOutputTokens = 256),
                    systemPrompt = "be brief",
                ),
            ),
        )
        assertEquals(state, roundTrip(ConversationsState.serializer(), ConversationsState(), state))
    }

    @Test
    fun settingsSessionAndPerformanceRoundTrip() = runTest {
        val settings = AppSettings(preferredBackend = BackendKind.NPU, cpuThreads = 4, maxNumTokens = 4096)
        assertEquals(settings, roundTrip(AppSettings.serializer(), AppSettings(), settings))

        val session = SessionState("model")
        assertEquals(session, roundTrip(SessionState.serializer(), SessionState(), session))

        val log = PerformanceLogState(
            listOf(PerformanceRecord("r", 5, "m", "Model", BackendKind.CPU, PerformanceRecord.Kind.LOAD, loadWallMs = 900)),
        )
        assertEquals(log, roundTrip(PerformanceLogState.serializer(), PerformanceLogState(), log))
    }

    @Test
    fun unknownKeysAreIgnored() = runTest {
        val json = """{"activeModelId":"m","addedInFutureVersion":true}"""
        val read = JsonStoreSerializer(SessionState.serializer(), SessionState())
            .readFrom(ByteArrayInputStream(json.encodeToByteArray()))
        assertEquals(SessionState("m"), read)
    }

    @Test(expected = CorruptionException::class)
    fun garbageIsReportedAsCorruption() = runTest {
        JsonStoreSerializer(LibraryState.serializer(), LibraryState())
            .readFrom(ByteArrayInputStream("{not json".encodeToByteArray()))
    }
}
