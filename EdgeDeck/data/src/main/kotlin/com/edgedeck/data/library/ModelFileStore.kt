package com.edgedeck.data.library

import java.io.File

/** Locations of app-private model files and the free space available for them. */
interface ModelFileStore {
    /** Temporary file an import writes to before it is verified. Parent directory exists. */
    fun partFile(id: String): File

    /** Final location LiteRT-LM loads the model from. Parent directory exists. */
    fun modelFile(id: String): File

    /** Bytes currently available to the app on the volume holding the models. */
    fun availableBytes(): Long

    /** Leftover partial imports (`*.litertlm.part`). */
    fun partialFiles(): List<File> = emptyList()

    /** All finished model files (`*.litertlm`) in the store. */
    fun modelFiles(): List<File> = emptyList()
}

/**
 * [ModelFileStore] that keeps models as `<id>.litertlm` in [directory].
 * [freeSpace] supplies the volume's free bytes (StatFs on Android).
 */
class DirectoryModelFileStore(
    private val directory: File,
    private val freeSpace: () -> Long,
) : ModelFileStore {

    override fun partFile(id: String): File = file("$id$MODEL_EXTENSION$PART_SUFFIX")

    override fun modelFile(id: String): File = file("$id$MODEL_EXTENSION")

    override fun availableBytes(): Long = freeSpace()

    override fun partialFiles(): List<File> =
        directory.listFiles { f -> f.isFile && f.name.endsWith(MODEL_EXTENSION + PART_SUFFIX) }?.toList().orEmpty()

    override fun modelFiles(): List<File> =
        directory.listFiles { f -> f.isFile && f.name.endsWith(MODEL_EXTENSION) }?.toList().orEmpty()

    private fun file(name: String): File {
        directory.mkdirs()
        return File(directory, name)
    }

    companion object {
        /** Extension of LiteRT-LM model containers. */
        const val MODEL_EXTENSION = ".litertlm"
        private const val PART_SUFFIX = ".part"
    }
}
