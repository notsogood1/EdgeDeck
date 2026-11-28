package com.edgedeck.data.store

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

/**
 * DataStore [Serializer] that stores a value of type [T] as UTF-8 JSON.
 *
 * Unreadable content is reported as a [CorruptionException], which lets the store's
 * corruption handler replace the file with [defaultValue].
 */
class JsonStoreSerializer<T>(
    private val serializer: KSerializer<T>,
    override val defaultValue: T,
    private val json: Json = StoreJson,
) : Serializer<T> {

    override suspend fun readFrom(input: InputStream): T {
        val text = input.readBytes().decodeToString()
        return try {
            json.decodeFromString(serializer, text)
        } catch (e: IllegalArgumentException) {
            // kotlinx.serialization.SerializationException is an IllegalArgumentException.
            throw CorruptionException("Unreadable ${serializer.descriptor.serialName} store", e)
        }
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        output.write(json.encodeToString(serializer, t).encodeToByteArray())
    }
}
