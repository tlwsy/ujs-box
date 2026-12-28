package com.ujsbox.shared

import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

sealed interface AppUpdateStatus {
    data object Idle : AppUpdateStatus
    data object Checking : AppUpdateStatus
    data object UpToDate : AppUpdateStatus
    data class UpdateAvailable(val releaseInfo: AppReleaseInfo) : AppUpdateStatus
    data class Failed(val message: String) : AppUpdateStatus
}

data class AppUpdateUiState(
    val currentVersion: String = "",
    val status: AppUpdateStatus = AppUpdateStatus.Idle,
    val ignoredVersion: String? = null,
    val lastCheckedEpochMillis: Long? = null,
) {
    val hasUnreadUpdateBadge: Boolean
        get() = status is AppUpdateStatus.UpdateAvailable && status.releaseInfo.version != ignoredVersion
}

private const val CHECK_INTERVAL_MS = 86_400_000L
private const val LAST_CHECK = "updates.checked"
private const val IGNORED = "updates.ignored"
private const val RELEASE = "updates.release"

class AppUpdateViewModel internal constructor(
    private val cache: NamespacedCacheStore,
    private val feed: AppReleaseFeed,
    private val scope: CoroutineScope,
) {
    private val ns = StorageNamespace.REMOTE_CONFIG
    private val lock = Mutex()
    private var retired = false
    private fun read(key: String) = runCatching { cache.read(ns, key) }.getOrNull()
    private val ui = MutableStateFlow(AppUpdateUiState(ignoredVersion = read(IGNORED),
        lastCheckedEpochMillis = read(LAST_CHECK)?.toLongOrNull()))
    val state: StateFlow<AppUpdateUiState> = ui.asStateFlow()

    fun checkOnLaunchIfDue(currentVersion: String, nowEpochMillis: Long) = check(currentVersion, nowEpochMillis, false)
    fun checkManually(currentVersion: String, nowEpochMillis: Long) = check(currentVersion, nowEpochMillis, true)

    private fun status(release: AppReleaseInfo, version: String) =
        if (compareVersions(release.version, version) > 0) AppUpdateStatus.UpdateAvailable(release)
        else AppUpdateStatus.UpToDate

    private fun check(version: String, now: Long, manual: Boolean) {
        scope.launch {
            lock.withLock {
                if (retired) return@withLock
                val last = ui.value.lastCheckedEpochMillis
                val previous = runCatching { read(RELEASE)?.let { status(feed.decode(it), version) } }.getOrNull()
                    ?: AppUpdateStatus.Idle
                val due = last == null || now < last || now - last >= CHECK_INTERVAL_MS
                ui.update { it.copy(currentVersion = version, status = if (manual) AppUpdateStatus.Checking else previous) }
                if (!manual && !due) return@withLock
                val result = try {
                    cache.write(ns, LAST_CHECK, now.toString())
                    val release = checkNotNull(feed.latest())
                    val next = status(release, version)
                    cache.write(ns, RELEASE, Json.encodeToString(release))
                    next
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (manual) AppUpdateStatus.Failed("暂时无法检查更新，请稍后重试。") else previous
                }
                ui.update { it.copy(status = result, lastCheckedEpochMillis = now) }
            }
        }
    }

    fun ignoreVersion(version: String) = setIgnored(version.removePrefix("v"))
    fun clearIgnoredVersion() = setIgnored(null)

    private fun setIgnored(version: String?) {
        scope.launch {
            lock.withLock {
                if (retired) return@withLock
                try {
                    if (version == null) cache.delete(ns, IGNORED) else cache.write(ns, IGNORED, version)
                    ui.update { it.copy(ignoredVersion = version) }
                } catch (_: Exception) {
                    ui.update { it.copy(status = AppUpdateStatus.Failed("无法保存更新设置，请重试。")) }
                }
            }
        }
    }

    internal suspend fun retire() = lock.withLock {
        retired = true
        ui.value = AppUpdateUiState()
    }
}
