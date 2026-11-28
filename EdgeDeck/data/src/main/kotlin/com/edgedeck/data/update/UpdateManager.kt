package com.edgedeck.data.update

import com.edgedeck.domain.ApkVerification
import com.edgedeck.domain.ExpectedChecksum
import com.edgedeck.domain.InstalledApp
import com.edgedeck.domain.ReleaseAsset
import com.edgedeck.domain.UpdateAvailability
import com.edgedeck.domain.UpdateCandidate
import com.edgedeck.domain.UpdatePreferences
import com.edgedeck.domain.UpdatePreferencesRepository
import com.edgedeck.domain.UpdateRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Build-time configuration supplied by :app (BuildConfig). Bound in `updateUiModule`. */
data class UpdateConfig(
    /** GitHub "owner/name". */
    val repository: String,
    /** Sent as User-Agent, e.g. "EdgeDeck/0.2.0". */
    val userAgent: String,
)

sealed interface CheckStatus {
    data object Idle : CheckStatus
    data object Checking : CheckStatus
    data class UpToDate(val latestTag: String, val checkedAtMillis: Long) : CheckStatus
    data class Available(val candidate: UpdateCandidate, val checkedAtMillis: Long) : CheckStatus
    /**
     * No update could be offered. [isError] false for honest "nothing to offer" outcomes (no public release,
     * only pre-releases); true for network/HTTP/parse failures. [rateLimitResetEpochSeconds] set on rate limit.
     */
    data class Problem(
        val message: String,
        val isError: Boolean,
        val rateLimitResetEpochSeconds: Long? = null,
        val retryAfterSeconds: Long? = null,
    ) : CheckStatus
}

sealed interface DownloadStatus {
    data object Idle : DownloadStatus
    data class Downloading(val assetId: Long, val bytes: Long, val totalBytes: Long?) : DownloadStatus
    data class Cancelled(val assetId: Long, val bytes: Long) : DownloadStatus
    data class Verifying(val assetId: Long) : DownloadStatus
    data class Failed(val assetId: Long, val message: String) : DownloadStatus
    /** [filePath] is non-null only when every check passed (the APK is kept for installing). */
    data class Finished(val assetId: Long, val filePath: String?, val verification: ApkVerification) : DownloadStatus
}

data class UpdateState(
    val installed: InstalledApp? = null,
    val check: CheckStatus = CheckStatus.Idle,
    val download: DownloadStatus = DownloadStatus.Idle,
)

/**
 * App-scoped update state machine: check GitHub, download, verify (checksum, package, signer, version code).
 * Network access happens only from [check] / [download] (user actions) and [checkOnLaunchIfEnabled]
 * (only when the user enabled "Check on launch"). Installing is done by the UI with the verified file.
 */
class UpdateManager(
    private val client: GitHubReleaseClient,
    private val downloader: ApkDownloader,
    private val inspector: ApkInspector,
    private val preferencesRepository: UpdatePreferencesRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    val preferences: Flow<UpdatePreferences> = preferencesRepository.preferences

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private val launchCheckDone = AtomicBoolean(false)

    init {
        scope.launch(Dispatchers.IO) {
            val installed = inspector.installedApp()
            _state.update { it.copy(installed = installed) }
            deleteInstalledOrInvalidApks(installed)
        }
    }

    /** Runs one check per process if the user enabled "Check on launch". Safe to call repeatedly. */
    fun checkOnLaunchIfEnabled() {
        if (!launchCheckDone.compareAndSet(false, true)) return
        scope.launch {
            if (preferencesRepository.preferences.first().checkOnLaunch) check()
        }
    }

    fun check() {
        if (checkJob?.isActive == true || downloadJob?.isActive == true) return
        checkJob = scope.launch {
            _state.update { it.copy(check = CheckStatus.Checking) }
            val prefs = preferencesRepository.preferences.first()
            val installed = _state.value.installed ?: withContext(Dispatchers.IO) { inspector.installedApp() }
            val status = when (val result = client.fetch(prefs.includePrereleases)) {
                is ReleaseFetchResult.Releases ->
                    when (val a = UpdateRules.evaluate(installed.versionName, result.releases, prefs.includePrereleases)) {
                        is UpdateAvailability.UpToDate -> CheckStatus.UpToDate(a.latest.tagName, clock())
                        is UpdateAvailability.Available -> CheckStatus.Available(a.candidate, clock())
                        is UpdateAvailability.Unavailable -> CheckStatus.Problem(a.reason, isError = false)
                    }
                ReleaseFetchResult.NotFound ->
                    CheckStatus.Problem(GitHubResponses.describe(result).orEmpty(), isError = false)
                is ReleaseFetchResult.RateLimited -> CheckStatus.Problem(
                    GitHubResponses.describe(result).orEmpty(),
                    isError = true,
                    rateLimitResetEpochSeconds = result.resetEpochSeconds,
                    retryAfterSeconds = result.retryAfterSeconds,
                )
                else -> CheckStatus.Problem(GitHubResponses.describe(result).orEmpty(), isError = true)
            }
            _state.update { s ->
                val sameAsset = status is CheckStatus.Available && status.candidate.asset?.id == s.download.assetId()
                s.copy(installed = installed, check = status, download = if (sameAsset) s.download else DownloadStatus.Idle)
            }
        }
    }

    fun download() {
        val candidate = (_state.value.check as? CheckStatus.Available)?.candidate ?: return
        val asset = candidate.asset ?: return
        val checksum = candidate.checksum ?: return
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            val fileName = fileNameFor(asset, checksum)
            var bytes = 0L
            try {
                _state.update { it.copy(download = DownloadStatus.Downloading(asset.id, 0, asset.sizeBytes.takeIf { s -> s > 0 })) }
                withContext(Dispatchers.IO) { downloader.deleteOthers(fileName) }
                var file: File? = null
                downloader.download(asset.downloadUrl, fileName, asset.sizeBytes.takeIf { it > 0 }).collect { event ->
                    when (event) {
                        is DownloadEvent.Progress -> {
                            bytes = event.bytes
                            _state.update { it.copy(download = DownloadStatus.Downloading(asset.id, event.bytes, event.totalBytes)) }
                        }
                        is DownloadEvent.Complete -> file = event.file
                    }
                }
                val downloaded = file ?: error("Download ended without a file")
                _state.update { it.copy(download = DownloadStatus.Verifying(asset.id)) }
                val verification = withContext(Dispatchers.IO) { verify(downloaded, checksum) }
                val kept = if (verification.allPassed) downloaded.absolutePath else null
                if (kept == null) withContext(Dispatchers.IO) { downloaded.delete() }
                _state.update { it.copy(download = DownloadStatus.Finished(asset.id, kept, verification)) }
            } catch (e: CancellationException) {
                _state.update { it.copy(download = DownloadStatus.Cancelled(asset.id, bytes)) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(download = DownloadStatus.Failed(asset.id, e.describe())) }
            }
        }
    }

    /** Stops the download; the partial file is kept so the next Download resumes it. */
    fun cancelDownload() {
        downloadJob?.cancel()
    }

    /** Deletes partial and finished downloads. */
    fun discardDownload() {
        downloadJob?.cancel()
        scope.launch(Dispatchers.IO) {
            downloadJob?.join()
            downloader.deleteOthers(null)
            _state.update { it.copy(download = DownloadStatus.Idle) }
        }
    }

    fun setCheckOnLaunch(enabled: Boolean) {
        scope.launch { preferencesRepository.update { it.copy(checkOnLaunch = enabled) } }
    }

    fun setIncludePrereleases(enabled: Boolean) {
        scope.launch { preferencesRepository.update { it.copy(includePrereleases = enabled) } }
    }

    /** The verified APK ready for the installer, or null. Re-checks that the file still exists. */
    fun verifiedApk(): File? {
        val finished = _state.value.download as? DownloadStatus.Finished ?: return null
        if (!finished.verification.allPassed) return null
        return finished.filePath?.let(::File)?.takeIf { it.isFile }
    }

    private fun verify(file: File, checksum: ExpectedChecksum): ApkVerification {
        val checksumCheck = UpdateRules.checksumCheck(checksum, Sha256.ofFile(file))
        if (!checksumCheck.passed) return ApkVerification(listOf(checksumCheck))
        val checks = UpdateRules.verifyApk(inspector.inspectArchive(file), inspector.installedSigning())
        return ApkVerification(listOf(checksumCheck) + checks)
    }

    /** Removes downloaded APKs that are already installed (or unreadable); keeps partial files for resume. */
    private fun deleteInstalledOrInvalidApks(installed: InstalledApp) {
        downloader.directory.listFiles { f -> f.isFile && f.name.endsWith(".apk") }?.forEach { f ->
            val facts = inspector.inspectArchive(f)
            if (facts == null || facts.versionCode <= installed.versionCode) f.delete()
        }
    }

    private fun DownloadStatus.assetId(): Long? = when (this) {
        DownloadStatus.Idle -> null
        is DownloadStatus.Downloading -> assetId
        is DownloadStatus.Cancelled -> assetId
        is DownloadStatus.Verifying -> assetId
        is DownloadStatus.Failed -> assetId
        is DownloadStatus.Finished -> assetId
    }

    companion object {
        /** Content-addressed name so a partial file is never resumed with bytes of a different release. */
        fun fileNameFor(asset: ReleaseAsset, checksum: ExpectedChecksum): String {
            val safe = asset.name.filter { it.isLetterOrDigit() || it in "._-" }.ifEmpty { "EdgeDeck.apk" }
            return checksum.sha256Hex.take(12).lowercase() + "-" + safe
        }
    }
}
