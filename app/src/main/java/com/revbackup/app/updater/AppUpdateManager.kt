package com.revbackup.app.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.revbackup.app.BuildConfig
import com.revbackup.app.RevFeatureFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val publishedAt: String,
    val apkName: String?,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long
)

sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState
    data object Checking : AppUpdateUiState
    data class UpToDate(
        val currentVersion: String,
        val latestVersion: String,
        val htmlUrl: String
    ) : AppUpdateUiState
    data class UpdateAvailable(
        val currentVersion: String,
        val release: AppReleaseInfo
    ) : AppUpdateUiState
    data class Downloading(
        val release: AppReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateUiState {
        val progress: Float?
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
    }
    data class ReadyToInstall(
        val release: AppReleaseInfo,
        val apkFile: File
    ) : AppUpdateUiState
    data class Error(
        val message: String,
        val releaseUrl: String = AppUpdateManager.RELEASES_PAGE_URL
    ) : AppUpdateUiState
}

object AppUpdateManager {
    const val GITHUB_OWNER = "iArshman"
    const val GITHUB_REPO = "RevBackup"
    const val REPO_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO"
    const val ISSUES_URL = "$REPO_URL/issues"
    const val RELEASES_PAGE_URL = "$REPO_URL/releases"
    private const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

    suspend fun checkForUpdate(
        currentVersion: String = BuildConfig.VERSION_NAME,
        preferCloudAsset: Boolean = RevFeatureFlags.isCloudEnabled
    ): AppUpdateUiState = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(LATEST_RELEASE_API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RevBackup/$currentVersion")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                conn.disconnect()
                return@withContext AppUpdateUiState.UpToDate(
                    currentVersion = currentVersion,
                    latestVersion = currentVersion,
                    htmlUrl = RELEASES_PAGE_URL
                )
            }
            if (code !in 200..299) {
                val errBody = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull()
                conn.disconnect()
                val detail = when (code) {
                    403 -> "GitHub API rate limit reached. Try again later."
                    else -> "GitHub returned HTTP $code"
                }
                return@withContext AppUpdateUiState.Error(
                    message = if (!errBody.isNullOrBlank() && code != 403) detail else detail
                )
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val release = parseReleaseJson(body, preferCloudAsset)
                ?: return@withContext AppUpdateUiState.Error("Unable to parse release information.")

            if (compareVersions(release.versionName, currentVersion) > 0) {
                AppUpdateUiState.UpdateAvailable(
                    currentVersion = currentVersion,
                    release = release
                )
            } else {
                AppUpdateUiState.UpToDate(
                    currentVersion = currentVersion,
                    latestVersion = release.versionName.ifBlank { currentVersion },
                    htmlUrl = release.htmlUrl.ifBlank { RELEASES_PAGE_URL }
                )
            }
        } catch (e: Exception) {
            AppUpdateUiState.Error(
                message = e.message?.takeIf { it.isNotBlank() } ?: "Could not check for updates."
            )
        }
    }

    internal fun parseReleaseJson(
        rawJson: String,
        preferCloudAsset: Boolean
    ): AppReleaseInfo? {
        val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val tagName = json.optString("tag_name", "").trim()
        if (tagName.isBlank()) return null
        val normalizedVersion = normalizeVersion(tagName)
        val title = json.optString("name", "").trim().ifBlank { tagName }
        val notes = json.optString("body", "").trim()
        val htmlUrl = json.optString("html_url", "").trim().ifBlank { RELEASES_PAGE_URL }
        val publishedAt = json.optString("published_at", "").trim()

        val assets = json.optJSONArray("assets") ?: JSONArray()
        val apkAssets = buildList {
            for (i in 0 until assets.length()) {
                val item = assets.optJSONObject(i) ?: continue
                val name = item.optString("name", "").trim()
                val url = item.optString("browser_download_url", "").trim()
                val size = item.optLong("size", 0L)
                if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                    add(Triple(name, url, size))
                }
            }
        }

        val chosen = if (preferCloudAsset) {
            apkAssets.firstOrNull { it.first.contains("cloud", ignoreCase = true) }
                ?: apkAssets.firstOrNull()
        } else {
            apkAssets.firstOrNull { !it.first.contains("cloud", ignoreCase = true) }
                ?: apkAssets.firstOrNull()
        }

        return AppReleaseInfo(
            tagName = tagName,
            versionName = normalizedVersion,
            title = title,
            releaseNotes = notes,
            htmlUrl = htmlUrl,
            publishedAt = publishedAt,
            apkName = chosen?.first,
            apkDownloadUrl = chosen?.second,
            apkSizeBytes = chosen?.third ?: 0L
        )
    }

    suspend fun downloadReleaseApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val downloadUrl = release.apkDownloadUrl
            ?: return@withContext Result.failure(IllegalStateException("No APK asset found in this release."))
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Remove stale APKs before downloading
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".apk", ignoreCase = true)) {
                file.delete()
            }
        }
        val safeName = (release.apkName ?: "RevBackup-${release.tagName}.apk")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val tempFile = File(updatesDir, "$safeName.part")
        val targetFile = File(updatesDir, safeName)

        var conn: HttpURLConnection? = null
        try {
            conn = openFollowingRedirects(downloadUrl)
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Download failed (HTTP $code)."))
            }
            val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var downloaded = 0L
            onProgress(0L, contentLength)

            conn.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var lastReport = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 100L || (contentLength > 0L && downloaded >= contentLength)) {
                            onProgress(downloaded, contentLength)
                            lastReport = now
                        }
                    }
                    output.flush()
                }
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(downloaded, contentLength.coerceAtLeast(downloaded))
            Result.success(targetFile)
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun openFollowingRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", "RevBackup/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Redirect missing Location header.")
                currentUrl = URL(URL(currentUrl), loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects while downloading update.")
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").trim()

    /**
     * Compares semantic versions like "1.0", "1.0.1", "1.2", "2.0.0-beta1".
     * Returns > 0 if [candidate] is newer than [current], 0 if equal, < 0 if older.
     */
    fun compareVersions(candidate: String, current: String): Int {
        val leftBase = normalizeVersion(candidate).substringBefore('-')
        val rightBase = normalizeVersion(current).substringBefore('-')
        val leftParts = leftBase.split('.').map { it.toIntOrNull() ?: 0 }
        val rightParts = rightBase.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(leftParts.size, rightParts.size)
        for (i in 0 until maxLen) {
            val l = leftParts.getOrElse(i) { 0 }
            val r = rightParts.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }
        val leftPre = normalizeVersion(candidate).contains('-')
        val rightPre = normalizeVersion(current).contains('-')
        return when {
            !leftPre && rightPre -> 1
            leftPre && !rightPre -> -1
            else -> 0
        }
    }
}
