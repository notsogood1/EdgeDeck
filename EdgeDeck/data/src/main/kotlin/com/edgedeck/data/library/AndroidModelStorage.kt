package com.edgedeck.data.library

import android.content.Context
import android.os.StatFs
import java.io.File

/** Creates the app's [ModelFileStore]: `filesDir/models`, free space measured with [StatFs]. */
fun androidModelFileStore(context: Context): ModelFileStore {
    val filesDir = context.applicationContext.filesDir
    return DirectoryModelFileStore(File(filesDir, "models")) { StatFs(filesDir.path).availableBytes }
}
