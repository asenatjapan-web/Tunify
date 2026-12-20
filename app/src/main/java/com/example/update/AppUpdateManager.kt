package com.example.update

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.util.Log
import com.example.model.AppReleaseInfo
import com.example.model.ReleaseSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object AppUpdateManager {

    private const val TAG = "AppUpdateManager"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Compares semantic versions like "2.4.0" vs "2.5.0" or "v2.5.1-beta".
     * Returns true when [latestVersion] is strictly newer than [currentVersion],
     * or when semver strings match and [latestCode] > [currentCode].
     */
    fun isNewerVersion(
        currentVersion: String,
        latestVersion: String,
        currentCode: Int = 1,
        latestCode: Int = 0
    ): Boolean {
        val cleanLatest = latestVersion.trim()
        if (cleanLatest.isBlank()) return false
        val currentParts = parseSemverParts(currentVersion)
        val latestParts = parseSemverParts(cleanLatest)
        if (latestParts.isEmpty()) return false

        val maxLen = maxOf(currentParts.size, latestParts.size)
        for (i in 0 until maxLen) {
            val cur = currentParts.getOrElse(i) { 0 }
            val lat = latestParts.getOrElse(i) { 0 }
            if (lat > cur) return true
            if (lat < cur) return false
        }
        return latestCode > currentCode
    }

    internal fun parseSemverParts(rawVersion: String): List<Int> {
        val stripped = rawVersion.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("-")
            .substringBefore("+")
            .trim()
        if (stripped.isBlank()) return emptyList()
        return stripped.split(".")
            .mapNotNull { segment ->
                val digits = segment.takeWhile { it.isDigit() }
                digits.toIntOrNull()
            }
    }

    fun normalizeGitHubRepoSlug(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return ""
        val withoutPrefix = trimmed
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .trim('/')
        val parts = withoutPrefix.split("/").filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[0]}/${parts[1]}" else ""
    }

    fun parseGitHubReleaseJson(jsonBody: String): AppReleaseInfo? {
        return try {
            val obj = JSONObject(jsonBody)
            if (obj.optBoolean("draft", false)) return null
            val tagName = obj.optString("tag_name", "").trim()
            val releaseName = obj.optString("name", "").trim()
            val rawVersion = tagName.ifBlank { releaseName }.removePrefix("v").removePrefix("V")
            if (rawVersion.isBlank()) return null

            val body = obj.optString("body", "").trim()
            val htmlUrl = obj.optString("html_url", "").trim()
            var apkAssetUrl = ""

            val assets = obj.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val assetName = asset.optString("name", "")
                    val downloadUrl = asset.optString("browser_download_url", "").trim()
                    if (assetName.endsWith(".apk", ignoreCase = true) && isSafeHttpUrl(downloadUrl)) {
                        apkAssetUrl = downloadUrl
                        break
                    }
                }
            }

            AppReleaseInfo(
                latestVersion = rawVersion,
                latestVersionCode = 0,
                changelogAr = body,
                changelogEn = body,
                apkDownloadUrl = apkAssetUrl.ifBlank { if (isSafeHttpUrl(htmlUrl)) htmlUrl else "" },
                storeUrl = "",
                forceUpdate = false,
                source = ReleaseSource.GITHUB,
                publishedAtMs = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing GitHub release JSON: ${e.message}")
            null
        }
    }

    suspend fun fetchGitHubLatestRelease(repoOrUrl: String): Result<AppReleaseInfo?> =
        withContext(Dispatchers.IO) {
            val slug = normalizeGitHubRepoSlug(repoOrUrl)
            if (slug.isBlank()) return@withContext Result.success(null)

            val apiUrl = "https://api.github.com/repos/$slug/releases/latest"
            try {
                val request = Request.Builder()
                    .url(apiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "Tunify-Android")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (response.code == 404) {
                        return@withContext Result.success(null)
                    }
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException("GitHub API ${response.code}")
                        )
                    }
                    val body = response.body?.string().orEmpty()
                    val parsed = parseGitHubReleaseJson(body)?.copy(githubRepo = slug)
                    Result.success(parsed)
                }
            } catch (e: Exception) {
                Log.w(TAG, "GitHub release check failed for $slug: ${e.message}")
                Result.failure(e)
            }
        }

    fun mergeReleaseSources(
        firestoreRelease: AppReleaseInfo?,
        githubRelease: AppReleaseInfo?
    ): AppReleaseInfo? {
        val activeFirestore = firestoreRelease?.takeIf { it.isActive }
        if (activeFirestore == null) return githubRelease
        if (githubRelease == null) return activeFirestore

        val githubIsNewer = isNewerVersion(
            currentVersion = activeFirestore.latestVersion,
            latestVersion = githubRelease.latestVersion,
            currentCode = activeFirestore.latestVersionCode,
            latestCode = githubRelease.latestVersionCode
        )
        val primary = if (githubIsNewer || githubRelease.apkDownloadUrl.endsWith(".apk", ignoreCase = true)) {
            githubRelease
        } else {
            activeFirestore
        }
        val secondary = if (primary === githubRelease) activeFirestore else githubRelease

        return primary.copy(
            changelogAr = primary.changelogAr.ifBlank { secondary.changelogAr },
            changelogEn = primary.changelogEn.ifBlank { secondary.changelogEn },
            apkDownloadUrl = githubRelease.apkDownloadUrl.takeIf { it.endsWith(".apk", ignoreCase = true) }
                ?: primary.apkDownloadUrl.ifBlank { secondary.apkDownloadUrl },
            storeUrl = "", // Never redirect update flows to Google Play Store
            githubRepo = primary.githubRepo.ifBlank { secondary.githubRepo },
            isActive = true,
            forceUpdate = activeFirestore.forceUpdate,
            latestVersionCode = maxOf(activeFirestore.latestVersionCode, githubRelease.latestVersionCode),
            source = ReleaseSource.COMBINED
        )
    }

    fun isSafeHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim().lowercase()
        return trimmed.startsWith("https://") || trimmed.startsWith("http://")
    }

    fun canInstallApks(context: Context): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return true
        return try {
            val intent = Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open unknown app sources settings: ${e.message}")
            false
        }
    }

    /**
     * Streams a GitHub Release `.apk` asset directly into app-private storage (`files/updates/`)
     * with live progress reporting so the user can install it immediately inside Tunify.
     */
    suspend fun downloadApkInApp(
        context: Context,
        release: AppReleaseInfo,
        isArabic: Boolean,
        onProgress: (progress: Float, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<java.io.File> = withContext(Dispatchers.IO) {
        var apkUrl = release.apkDownloadUrl.trim()
        // If only a GitHub repo is set or URL isn't a direct .apk asset, try resolving from GitHub latest release API
        if ((!isSafeHttpUrl(apkUrl) || !apkUrl.contains(".apk", ignoreCase = true)) &&
            release.githubRepo.isNotBlank()
        ) {
            val latest = fetchGitHubLatestRelease(release.githubRepo).getOrNull()
            val candidateApk = latest?.apkDownloadUrl?.trim().orEmpty()
            if (isSafeHttpUrl(candidateApk) && candidateApk.contains(".apk", ignoreCase = true)) {
                apkUrl = candidateApk
            }
        }

        if (!isSafeHttpUrl(apkUrl) || !apkUrl.contains(".apk", ignoreCase = true)) {
            return@withContext Result.failure(
                IllegalStateException(
                    if (isArabic) {
                        "لا يوجد ملف APK مباشر مرفق في إصدار GitHub الحالي."
                    } else {
                        "No direct APK file found in the latest GitHub release."
                    }
                )
            )
        }

        val updatesDir = java.io.File(context.filesDir, "updates").apply { mkdirs() }
        // Clean stale APKs before downloading
        updatesDir.listFiles()?.forEach { old ->
            runCatching { old.delete() }
        }

        val safeVer = release.latestVersion.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "latest" }
        val partFile = java.io.File(updatesDir, "Tunify-v$safeVer.apk.part")
        val finalFile = java.io.File(updatesDir, "Tunify-v$safeVer.apk")

        val downloadClient = httpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        return@withContext try {
            val req = Request.Builder()
                .url(apkUrl)
                .header("User-Agent", "Tunify-Android")
                .header("Accept", "application/vnd.android.package-archive,application/octet-stream,*/*")
                .get()
                .build()

            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            if (isArabic) "تعذر تحميل ملف التحديث (HTTP ${resp.code})"
                            else "Failed to download APK (HTTP ${resp.code})"
                        )
                    )
                }
                val body = resp.body ?: return@withContext Result.failure(
                    IllegalStateException(if (isArabic) "استجابة التحميل فارغة" else "Empty download response")
                )
                val totalBytes = body.contentLength().coerceAtLeast(0L)
                var downloaded = 0L
                val buffer = ByteArray(32 * 1024)
                var lastReportMs = 0L

                body.byteStream().use { input ->
                    java.io.FileOutputStream(partFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 120L) {
                                lastReportMs = now
                                val pct = if (totalBytes > 0L) (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.99f) else 0.1f
                                onProgress(pct, downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }

                // Verify ZIP/APK signature ('PK') & reasonable size
                if (!partFile.exists() || partFile.length() < 100_000L) {
                    runCatching { partFile.delete() }
                    return@withContext Result.failure(
                        IllegalStateException(if (isArabic) "ملف APK غير مكتمل أو تالف" else "Downloaded APK is incomplete")
                    )
                }
                val header = ByteArray(2)
                java.io.FileInputStream(partFile).use { it.read(header) }
                if (header[0] != 'P'.code.toByte() || header[1] != 'K'.code.toByte()) {
                    runCatching { partFile.delete() }
                    return@withContext Result.failure(
                        IllegalStateException(if (isArabic) "الرابط لم يُعد ملف APK صالحاً" else "Downloaded file is not a valid APK")
                    )
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                onProgress(1f, finalFile.length(), maxOf(totalBytes, finalFile.length()))
                Result.success(finalFile)
            }
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            Log.w(TAG, "In-app APK download failed: ${e.message}")
            Result.failure(e)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: java.io.File, isArabic: Boolean): Result<String> {
        if (!apkFile.exists()) {
            return Result.failure(
                IllegalStateException(if (isArabic) "ملف التحديث غير موجود" else "Update APK file missing")
            )
        }
        return try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            Result.success(
                if (isArabic) "تم فتح مثبت التحديث لتثبيت آخر إصدار" else "Opened installer for the new Tunify update"
            )
        } catch (e: Exception) {
            Log.w(TAG, "launchApkInstaller failed: ${e.message}")
            Result.failure(e)
        }
    }

    fun openExternalUrl(context: Context, rawUrl: String): Boolean {
        if (!isSafeHttpUrl(rawUrl)) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl.trim())).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open external URL: ${e.message}")
            false
        }
    }
}
