package com.ujsbox.shared

import com.ujsbox.core.common.RemoteConfigDataSource
import com.ujsbox.core.common.RemoteConfigFetchResult
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val RELEASE_API = "https://api.github.com/repos/tlwsy/ujs-box/releases/latest"
private val versionPattern = Regex(
    """v?(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?"""
)

private fun identifiers(version: String): List<String> {
    val groups = requireNotNull(versionPattern.matchEntire(version)).groupValues
    val suffix = groups[4].split('.').filter(String::isNotEmpty)
    require(suffix.none { it.length > 1 && it.startsWith('0') && it.all(Char::isDigit) })
    return groups.slice(1..3) + suffix
}

internal fun compareVersions(a: String, b: String): Int {
    val left = identifiers(a)
    val right = identifiers(b)
    for (i in 0 until minOf(left.size, right.size)) {
        val x = left[i]
        val y = right[i]
        if (x == y) continue
        val nx = x.all(Char::isDigit)
        val ny = y.all(Char::isDigit)
        return when {
            nx && ny -> compareValuesBy(x, y, String::length, { it })
            nx -> -1
            ny -> 1
            else -> x.compareTo(y)
        }
    }
    return if (left.size == 3 || right.size == 3) right.size.compareTo(left.size)
        else left.size.compareTo(right.size)
}

@Serializable
data class AppReleaseInfo(
    @SerialName("latestVersion") val version: String,
    val versionCode: Int? = null,
    val publishedAt: String,
    val releaseNotes: String,
    val githubReleaseUrl: String,
    val giteeReleaseUrl: String? = null,
    val androidDownloadUrl: String? = null,
    val iosDownloadUrl: String? = null,
    val sha256SummaryUrl: String? = null,
    val minRecommendedVersion: String? = null,
)

@Serializable
private data class Asset(val name: String, @SerialName("browser_download_url") val url: String)

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    @SerialName("html_url") val url: String,
    @SerialName("published_at") val date: String,
    val body: String? = null,
    val assets: List<Asset> = emptyList(),
    val draft: Boolean = false,
    val prerelease: Boolean = false,
) {
    fun release(): AppReleaseInfo {
        require(!draft && !prerelease)
        fun asset(suffix: String) = assets.firstOrNull { it.name.endsWith(suffix, ignoreCase = true) }?.url
        return AppReleaseInfo(tag, publishedAt = date, releaseNotes = body.orEmpty(), githubReleaseUrl = url,
            androidDownloadUrl = asset(".apk"), iosDownloadUrl = asset(".ipa"), sha256SummaryUrl = asset("SHA256SUMS.txt"))
    }
}

private fun AppReleaseInfo.validated(): AppReleaseInfo {
    identifiers(version)
    minRecommendedVersion?.let(::identifiers)
    require(versionCode == null || versionCode > 0)
    require(publishedAt.isNotBlank())
    listOfNotNull(githubReleaseUrl, giteeReleaseUrl, androidDownloadUrl, iosDownloadUrl, sha256SummaryUrl).forEach { raw ->
        require(raw.startsWith("https://") && raw.none { it.isWhitespace() || it.isISOControl() || it == '\\' })
        val authority = raw.removePrefix("https://").takeWhile { it !in "/?#" }
        require(authority.isNotEmpty() && '@' !in authority && '%' !in authority)
        val url = Url(raw)
        require(url.host.isNotBlank() && url.user == null && url.password == null)
    }
    return copy(version = version.removePrefix("v"))
}

internal class AppReleaseFeed(private val source: RemoteConfigDataSource, primary: String?) {
    private val json = Json { ignoreUnknownKeys = true }
    private val urls = listOfNotNull(primary?.takeIf(String::isNotBlank),
        RAW_CONFIG_ROOT + "release-manifest.json", RELEASE_API).distinct()

    fun decode(raw: String): AppReleaseInfo = json.decodeFromString<AppReleaseInfo>(raw).validated()

    suspend fun latest(): AppReleaseInfo? = urls.firstNotNullOfOrNull { url ->
        try {
            val response = source.fetch(listOf(url), null, null) as? RemoteConfigFetchResult.Updated
            response?.let {
                if (url == RELEASE_API) json.decodeFromString<GitHubRelease>(it.rawJson).release().validated()
                else decode(it.rawJson)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null // Malformed mirrors fall back to the next trusted source.
        }
    }
}
