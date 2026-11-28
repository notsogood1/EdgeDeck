package com.edgedeck.data.update

import com.edgedeck.domain.InstalledApp
import com.edgedeck.domain.UpdateAvailability
import com.edgedeck.domain.UpdateCandidate
import com.edgedeck.domain.UpdatePreferences
import com.edgedeck.domain.UpdatePreferencesRepository
import com.edgedeck.domain.UpdateRules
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
import java.util.concurrent.atomic.AtomicBoolean

/** Build-time configuration supplied by :app (BuildConfig). Bound in `updateUiModule`. */
data class UpdateConfig(
    /** GitHub "owner/name". */
    val repository: String,
    /** Sent as User-Agent, e.g. "EdgeDeck/0.2.1". */
    val userAgent: String,
    /** The running app (package, versionName, versionCode) from BuildConfig. */
    val installed: InstalledApp,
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

data class UpdateState(
    val installed: InstalledApp,
    val check: CheckStatus = CheckStatus.Idle,
)

/**
 * App-scoped update CHECK against GitHub Releases. EdgeDeck never downloads or installs APKs itself:
 * when a newer release exists it shows the version, notes, asset name and published SHA-256, and the UI
 * opens the release page in the browser. Network access happens only from [check] (user action) and
 * [checkOnLaunchIfEnabled] (only when the user enabled "Check on launch").
 */
class UpdateManager(
    private val client: GitHubReleaseClient,
    private val preferencesRepository: UpdatePreferencesRepository,
    installed: InstalledApp,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(UpdateState(installed = installed))
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    val preferences: Flow<UpdatePreferences> = preferencesRepository.preferences

    private var checkJob: Job? = null
    private val launchCheckDone = AtomicBoolean(false)

    /** Runs one check per process if the user enabled "Check on launch". Safe to call repeatedly. */
    fun checkOnLaunchIfEnabled() {
        if (!launchCheckDone.compareAndSet(false, true)) return
        scope.launch {
            if (preferencesRepository.preferences.first().checkOnLaunch) check()
        }
    }

    fun check() {
        if (checkJob?.isActive == true) return
        checkJob = scope.launch {
            _state.update { it.copy(check = CheckStatus.Checking) }
            val prefs = preferencesRepository.preferences.first()
            val installed = _state.value.installed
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
            _state.update { it.copy(check = status) }
        }
    }

    fun setCheckOnLaunch(enabled: Boolean) {
        scope.launch { preferencesRepository.update { it.copy(checkOnLaunch = enabled) } }
    }

    fun setIncludePrereleases(enabled: Boolean) {
        scope.launch { preferencesRepository.update { it.copy(includePrereleases = enabled) } }
    }
}
