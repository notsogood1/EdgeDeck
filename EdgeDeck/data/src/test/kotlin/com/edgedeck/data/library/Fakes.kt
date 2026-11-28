package com.edgedeck.data.library

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ModelInspection
import com.edgedeck.domain.ModelInspector
import java.io.ByteArrayInputStream
import java.io.InputStream

/** Serves [bytes] under [name]; [onRead] runs before every chunk read. */
class FakeDocumentSource(
    private val name: String?,
    private val reportedSize: Long?,
    private val bytes: ByteArray,
    private val onRead: () -> Unit = {},
) : DocumentSource {
    var openCount = 0
        private set

    override fun query(uri: String) = DocumentMeta(name, reportedSize)

    override fun open(uri: String): InputStream {
        openCount++
        return object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                onRead()
                return super.read(b, off, len)
            }
        }
    }
}

/** Returns [result] for every file and records the paths it was asked about. */
class FakeInspector(var result: Result<ModelInspection>) : ModelInspector {
    val inspectedPaths = mutableListOf<String>()

    override suspend fun inspect(filePath: String): Result<ModelInspection> {
        inspectedPaths += filePath
        return result
    }
}

/** Test inspection value (not shown anywhere in the app). */
val TestInspection = ModelInspection(
    modelType = "LLM",
    supportedBackends = listOf(BackendKind.CPU, BackendKind.GPU),
    npuBrand = null,
    npuSocName = null,
    maxContextTokens = 4096,
    minRuntimeVersion = null,
    textInput = true,
    visionInput = false,
    audioInput = false,
    supportsThinking = null,
    defaultTemperature = null,
    defaultTopK = null,
    defaultTopP = null,
)
