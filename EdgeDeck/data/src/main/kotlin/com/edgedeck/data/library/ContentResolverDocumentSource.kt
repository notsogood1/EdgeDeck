package com.edgedeck.data.library

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * [DocumentSource] backed by a [ContentResolver], for `content://` uris returned by
 * ACTION_OPEN_DOCUMENT. The grant only needs to last for the copy, so no persistable
 * permission is taken.
 */
class ContentResolverDocumentSource(private val resolver: ContentResolver) : DocumentSource {

    override fun query(uri: String): DocumentMeta {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = resolver.query(Uri.parse(uri), projection, null, null, null)
            ?: throw FileNotFoundException("The document provider returned no metadata")
        return cursor.use { c ->
            if (!c.moveToFirst()) throw FileNotFoundException("The selected document no longer exists")
            val nameIndex = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = c.getColumnIndex(OpenableColumns.SIZE)
            DocumentMeta(
                displayName = if (nameIndex >= 0 && !c.isNull(nameIndex)) c.getString(nameIndex) else null,
                sizeBytes = if (sizeIndex >= 0 && !c.isNull(sizeIndex)) c.getLong(sizeIndex).takeIf { it >= 0 } else null,
            )
        }
    }

    override fun open(uri: String): InputStream =
        resolver.openInputStream(Uri.parse(uri))
            ?: throw FileNotFoundException("The document provider could not open the file")
}
