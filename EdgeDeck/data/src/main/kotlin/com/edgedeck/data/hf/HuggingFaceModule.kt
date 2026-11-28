package com.edgedeck.data.hf

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.edgedeck.data.library.androidModelFileStore
import com.edgedeck.domain.HfDownloads
import com.edgedeck.domain.HuggingFaceCatalog
import com.edgedeck.domain.ModelLibraryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

private val USER_AGENT = named("hfUserAgent")

/**
 * Hugging Face browser bindings (single): [HttpTransport], [HuggingFaceCatalog],
 * [HfDownloadRecords], [HfFileDownloader], [HfDownloads]. Requires `androidContext()` and
 * `dataModule` (for [ModelLibraryRepository]).
 */
val huggingFaceModule = module {
    single(USER_AGENT) { edgeDeckUserAgent(androidContext()) }
    single<HttpTransport> { UrlConnectionTransport() }
    single<HuggingFaceCatalog> { HuggingFaceClient(get(), get(USER_AGENT)) }
    single { HfDownloadRecords(createHfDownloadsDataStore(androidContext()), androidModelFileStore(androidContext())) }
    single {
        HfFileDownloader(
            transport = get(),
            userAgent = get(USER_AGENT),
            files = androidModelFileStore(androidContext()),
            records = get(),
            library = get<ModelLibraryRepository>(),
        )
    }
    single<HfDownloads> { HfDownloadManager(get(), CoroutineScope(SupervisorJob() + Dispatchers.IO)) }
}

/** `EdgeDeck/<versionName>`: no device, account or personal information. */
internal fun edgeDeckUserAgent(context: Context): String {
    val version = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.versionName
    }.getOrNull()
    return "EdgeDeck/${version?.takeIf { it.isNotBlank() } ?: "unknown"}"
}
