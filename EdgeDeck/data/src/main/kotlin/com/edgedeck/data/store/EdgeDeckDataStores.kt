package com.edgedeck.data.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.edgedeck.domain.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.KSerializer
import java.io.File

/**
 * Owns the app's typed, file-based DataStores in `filesDir/datastore/`.
 *
 * Exactly one instance must exist per process (DataStore forbids two instances on one file);
 * the Koin module binds it as a single.
 */
class EdgeDeckDataStores(context: Context) {

    private val directory = File(context.applicationContext.filesDir, DIRECTORY)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    val library: DataStore<LibraryState> by lazy {
        create("library.json", LibraryState.serializer(), LibraryState())
    }
    val conversations: DataStore<ConversationsState> by lazy {
        create("conversations.json", ConversationsState.serializer(), ConversationsState())
    }
    val settings: DataStore<AppSettings> by lazy {
        create("settings.json", AppSettings.serializer(), AppSettings())
    }
    val session: DataStore<SessionState> by lazy {
        create("session.json", SessionState.serializer(), SessionState())
    }
    val performanceLog: DataStore<PerformanceLogState> by lazy {
        create("performance_log.json", PerformanceLogState.serializer(), PerformanceLogState())
    }

    private fun <T> create(fileName: String, serializer: KSerializer<T>, default: T): DataStore<T> =
        DataStoreFactory.create(
            serializer = JsonStoreSerializer(serializer, default),
            corruptionHandler = ReplaceFileCorruptionHandler { default },
            scope = scope,
            produceFile = {
                directory.mkdirs()
                File(directory, fileName)
            },
        )

    private companion object {
        const val DIRECTORY = "datastore"
    }
}
