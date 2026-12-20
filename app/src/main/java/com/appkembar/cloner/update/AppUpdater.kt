package com.appkembar.cloner.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.appkembar.cloner.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class ReleaseUpdateInfo(
    val versionName: String,
    val changelog: String,
    val apkUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val releasePageUrl: String
)

sealed interface UpdateCheckResult {
    data class Available(val info: ReleaseUpdateInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

object AppUpdater {

    private val repoOwner get() = BuildConfig.GITHUB_OWNER
    private val repoName get() = BuildConfig.GITHUB_REPO
    private val latestReleaseApi get() = "https://api.github.com/repos/$repoOwner/$repoName/releases/latest"
    private val fallbackUpdateJson get() = "https://raw.githubusercontent.com/$repoOwner/$repoName/main/update.json"
    private val releasesPage get() = "https://github.com/$repoOwner/$repoName/releases/latest"
    private val userAgent get() = "$repoName-Android/${BuildConfig.VERSION_NAME}"

    suspend fun checkForUpdate(): ReleaseUpdateInfo? =
        (checkForUpdateDetailed() as? UpdateCheckResult.Available)?.info

    suspend fun checkForUpdateDetailed(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val currentVersion = BuildConfig.VERSION_NAME
        var lastError: String? = null

        val primary = runCatching { fetchFromGitHubApi() }
            .onFailure { lastError = it.message ?: it.javaClass.simpleName }
            .getOrNull()

        val candidate = primary ?: runCatching { fetchFromUpdateJson() }
            .onFailure { lastError = it.message ?: it.javaClass.simpleName }
            .getOrNull()

        if (candidate == null) {
            return@withContext if (lastError != null) {
                UpdateCheckResult.Error(lastError!!)
            } else {
                UpdateCheckResult.UpToDate(currentVersion)
            }
        }

        if (isNewerVersion(candidate.versionName, currentVersion)) {
            UpdateCheckResult.Available(candidate)
        } else {
            UpdateCheckResult.UpToDate(currentVersion)
        }
    }

    private fun fetchFromGitHubApi(): ReleaseUpdateInfo? {
        val conn = (URL(latestReleaseApi).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", userAgent)
        }
        return try {
            val code = conn.responseCode
            if (code == 404) return null
            if (code !in 200..299) {
                throw IllegalStateException("GitHub API ($code)")
            }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val versionClean = json.optString("tag_name", "").removePrefix("v").removePrefix("V").trim()
            if (versionClean.isEmpty()) return null

            val changelog = json.optString("body", "").trim()
                .ifBlank { "Pembaruan performa dan perbaikan terbaru." }
            val htmlUrl = json.optString("html_url", releasesPage).ifBlank { releasesPage }

            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    val url = asset.optString("browser_download_url", "")
                    if (url.isNotBlank()) {
                        return ReleaseUpdateInfo(
                            versionName = versionClean,
                            changelog = changelog,
                            apkUrl = url,
                            apkFileName = name,
                            apkSizeBytes = asset.optLong("size", 0L),
                            releasePageUrl = htmlUrl
                        )
                    }
                }
            }
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchFromUpdateJson(): ReleaseUpdateInfo? {
        val conn = (URL(fallbackUpdateJson).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("User-Agent", userAgent)
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Server mengembalikan kode $code")
            }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val versionClean = json.optString("versionName", "").removePrefix("v").removePrefix("V").trim()
            val apkUrl = json.optString("apkUrl", "").ifBlank { json.optString("downloadUrl", "") }.trim()
            if (versionClean.isEmpty() || apkUrl.isEmpty()) return null

            val changelog = json.optString("changelog", "").trim()
                .ifBlank { "Pembaruan versi terbaru tersedia." }
            val apkName = apkUrl.substringAfterLast('/').ifBlank { "$repoName-v$versionClean.apk" }

            ReleaseUpdateInfo(
                versionName = versionClean,
                changelog = changelog,
                apkUrl = apkUrl,
                apkFileName = apkName,
                apkSizeBytes = 0L,
                releasePageUrl = releasesPage
            )
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        info: ReleaseUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        updatesDir.listFiles()?.forEach { it.delete() }

        val safeName = info.apkFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val outFile = File(updatesDir, safeName)

        var currentUrl = info.apkUrl
        var redirects = 0
        var conn: HttpURLConnection
        while (true) {
            coroutineContext.ensureActive()
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", userAgent)
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308) && redirects < 6) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Redirect URL kosong")
                currentUrl = loc
                redirects++
            } else {
                break
            }
        }

        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Server mengembalikan kode ${conn.responseCode}")
            }
            val total = conn.contentLengthLong.let { if (it > 0L) it else info.apkSizeBytes }
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var read: Int
                    var lastReport = 0L
                    while (input.read(buffer).also { read = it } != -1) {
                        coroutineContext.ensureActive()
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 120L) {
                            lastReport = now
                            onProgress(downloaded, total)
                        }
                    }
                }
            }
            onProgress(downloaded, total.coerceAtLeast(downloaded))
            outFile
        } finally {
            conn.disconnect()
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true

    fun openUnknownSourcesSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    internal fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = remote.removePrefix("v").removePrefix("V")
            .split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val cParts = current.removePrefix("v").removePrefix("V")
            .split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }
}
