package com.carassistant.touchpad

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * 通过 GitHub Releases API 检测应用是否有新版本。
 * 仅在用户主动点击「检查更新」时触发网络请求，不做后台静默联网。
 */
object GitHubUpdateChecker {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    data class ReleaseInfo(
        val tagName: String,
        val versionName: String,
        val releaseName: String,
        val changelog: String,
        val htmlUrl: String,
        val apkDownloadUrl: String?,
        val apkName: String?,
        val apkSizeBytes: Long
    )

    sealed class CheckResult {
        data class UpdateAvailable(
            val currentVersion: String,
            val release: ReleaseInfo
        ) : CheckResult()

        data class UpToDate(
            val currentVersion: String,
            val latestVersion: String,
            val htmlUrl: String
        ) : CheckResult()

        object RepoNotConfigured : CheckResult()

        data class NoReleaseFound(val releasesPageUrl: String) : CheckResult()

        data class RateLimited(val releasesPageUrl: String) : CheckResult()

        data class Error(
            val message: String,
            val releasesPageUrl: String
        ) : CheckResult()
    }

    fun getConfiguredRepo(): String = BuildConfig.GITHUB_REPO.trim().trim('/')

    fun isRepoConfigured(repo: String = getConfiguredRepo()): Boolean {
        if (repo.isBlank()) return false
        val parts = repo.split("/")
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return false
        if (parts[0].equals("your-username", ignoreCase = true)) return false
        return true
    }

    fun getReleasesPageUrl(repo: String = getConfiguredRepo()): String {
        return "https://github.com/$repo/releases"
    }

    fun checkLatestRelease(
        currentVersion: String = BuildConfig.VERSION_NAME,
        repo: String = getConfiguredRepo(),
        callback: (CheckResult) -> Unit
    ) {
        if (!isRepoConfigured(repo)) {
            mainHandler.post { callback(CheckResult.RepoNotConfigured) }
            return
        }

        val releasesPageUrl = getReleasesPageUrl(repo)
        executor.execute {
            val result = fetchLatestReleaseSync(currentVersion, repo, releasesPageUrl)
            mainHandler.post { callback(result) }
        }
    }

    private fun fetchLatestReleaseSync(
        currentVersion: String,
        repo: String,
        releasesPageUrl: String
    ): CheckResult {
        var connection: HttpURLConnection? = null
        return try {
            val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
            TouchpadLogger.log("检查更新: 请求 $apiUrl")

            connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "CarTouchpad-Android/$currentVersion")
            }

            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> {
                    val body = BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use {
                        it.readText()
                    }
                    parseReleaseResponse(body, currentVersion, releasesPageUrl)
                }
                HttpURLConnection.HTTP_NOT_FOUND -> {
                    TouchpadLogger.log("检查更新: HTTP 404（暂无 Release 或仓库未公开）")
                    CheckResult.NoReleaseFound(releasesPageUrl)
                }
                HttpURLConnection.HTTP_FORBIDDEN -> {
                    TouchpadLogger.log("检查更新: HTTP 403（可能触发 GitHub API 频率限制）")
                    CheckResult.RateLimited(releasesPageUrl)
                }
                else -> {
                    TouchpadLogger.error("检查更新失败: HTTP $code")
                    CheckResult.Error("HTTP $code", releasesPageUrl)
                }
            }
        } catch (e: Exception) {
            TouchpadLogger.error("检查更新网络异常: ${e.message}")
            CheckResult.Error(e.message ?: e.javaClass.simpleName, releasesPageUrl)
        } finally {
            connection?.disconnect()
        }
    }

    private fun parseReleaseResponse(
        jsonText: String,
        currentVersion: String,
        releasesPageUrl: String
    ): CheckResult {
        val json = JSONObject(jsonText)
        val tagName = json.optString("tag_name", "").trim()
        if (tagName.isEmpty()) {
            return CheckResult.NoReleaseFound(releasesPageUrl)
        }

        val remoteVersion = normalizeVersion(tagName)
        val releaseName = json.optString("name", "").trim().ifEmpty { tagName }
        val changelog = json.optString("body", "").trim()
        val htmlUrl = json.optString("html_url", "").trim().ifEmpty { releasesPageUrl }

        var apkDownloadUrl: String? = null
        var apkName: String? = null
        var apkSizeBytes = 0L

        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val downloadUrl = asset.optString("browser_download_url", "")
                if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                    apkName = name
                    apkDownloadUrl = downloadUrl
                    apkSizeBytes = asset.optLong("size", 0L)
                    break
                }
            }
        }

        val release = ReleaseInfo(
            tagName = tagName,
            versionName = remoteVersion,
            releaseName = releaseName,
            changelog = changelog,
            htmlUrl = htmlUrl,
            apkDownloadUrl = apkDownloadUrl,
            apkName = apkName,
            apkSizeBytes = apkSizeBytes
        )

        val cmp = compareVersions(remoteVersion, currentVersion)
        TouchpadLogger.log("检查更新完成: 当前=$currentVersion, 最新=$remoteVersion (cmp=$cmp)")
        return if (cmp > 0) {
            CheckResult.UpdateAvailable(currentVersion, release)
        } else {
            CheckResult.UpToDate(currentVersion, remoteVersion, htmlUrl)
        }
    }

    internal fun normalizeVersion(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    /**
     * 比较语义化版本号（如 2.1.0 > 2.0.0，2.0.0 > 2.0.0-beta.1）。
     * 返回 > 0 表示 remote 更新，0 表示相同，< 0 表示 remote 更旧。
     */
    internal fun compareVersions(remote: String, current: String): Int {
        val remoteNorm = normalizeVersion(remote)
        val currentNorm = normalizeVersion(current)

        val remoteParts = remoteNorm.split("-", limit = 2)
        val currentParts = currentNorm.split("-", limit = 2)

        val remoteNums = remoteParts[0].split(".").map { it.toIntOrNull() ?: 0 }
        val currentNums = currentParts[0].split(".").map { it.toIntOrNull() ?: 0 }

        val maxLen = maxOf(remoteNums.size, currentNums.size)
        for (i in 0 until maxLen) {
            val r = remoteNums.getOrElse(i) { 0 }
            val c = currentNums.getOrElse(i) { 0 }
            if (r != c) return r.compareTo(c)
        }

        val remotePre = remoteParts.getOrNull(1)
        val currentPre = currentParts.getOrNull(1)
        return when {
            remotePre == null && currentPre == null -> 0
            remotePre == null -> 1   // 正式版 > 预发布版
            currentPre == null -> -1 // 预发布版 < 正式版
            else -> remotePre.compareTo(currentPre, ignoreCase = true)
        }
    }
}
