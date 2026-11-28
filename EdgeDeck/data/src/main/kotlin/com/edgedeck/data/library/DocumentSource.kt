package com.edgedeck.data.library

import java.io.InputStream

/** Metadata a document provider reports for a picked file. Either field may be unknown. */
data class DocumentMeta(val displayName: String?, val sizeBytes: Long?)

/**
 * Read access to a user-picked document, identified by its uri string.
 * Abstracts the Storage Access Framework so the import pipeline runs on a plain JVM.
 */
interface DocumentSource {
    /** Returns the provider's metadata; throws if the document cannot be queried. */
    fun query(uri: String): DocumentMeta

    /** Opens the document's bytes; throws if it cannot be opened. The caller closes the stream. */
    fun open(uri: String): InputStream
}
