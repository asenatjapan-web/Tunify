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
                storeUrl = if (isSafeHttpUrl(htmlUrl)) htmlUrl else "",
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
        if (firestoreRelease == null) return githubRelease
        if (githubRelease == null) return firestoreRelease

        val githubIsNewer = isNewerVersion(
            currentVersion = firestoreRelease.latestVersion,
            latestVersion = githubRelease.latestVersion,
            currentCode = firestoreRelease.latestVersionCode,
            latestCode = githubRelease.latestVersionCode
        )
        val primary = if (githubIsNewer) githubRelease else firestoreRelease
        val secondary = if (githubIsNewer) firestoreRelease else githubRelease

        return primary.copy(
            changelogAr = primary.changelogAr.ifBlank { secondary.changelogAr },
            changelogEn = primary.changelogEn.ifBlank { secondary.changelogEn },
            apkDownloadUrl = primary.apkDownloadUrl.ifBlank { secondary.apkDownloadUrl },
            storeUrl = primary.storeUrl.ifBlank { secondary.storeUrl },
            githubRepo = primary.githubRepo.ifBlank { secondary.githubRepo },
            forceUpdate = firestoreRelease.forceUpdate,
            latestVersionCode = maxOf(firestoreRelease.latestVersionCode, githubRelease.latestVersionCode),
            source = ReleaseSource.COMBINED
        )
    }

    fun isSafeHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim().lowercase()
        return trimmed.startsWith("https://") || trimmed.startsWith("http://")
    }

    /**
     * Play-policy compliant APK / Release download:
     * Uses Android's DownloadManager for direct `.apk` assets (saving to Downloads with system notification)
     * and gracefully falls back to opening the release URL in the browser.
     */
    fun downloadOrOpenUpdate(
        context: Context,
        release: AppReleaseInfo,
        isArabic: Boolean
    ): Result<String> {
        val apkUrl = release.apkDownloadUrl.trim()
        val storeUrl = release.storeUrl.trim()

        if (isSafeHttpUrl(apkUrl) && apkUrl.contains(".apk", ignoreCase = true)) {
            try {
                val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                if (dm != null) {
                    val safeVer = release.latestVersion.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                        .ifBlank { "latest" }
                    val request = DownloadManager.Request(Uri.parse(apkUrl))
                        .setTitle("Tunify v$safeVer")
                        .setDescription(
                            if (isArabic) "جاري تحميل تحديث تونيفاي..." else "Downloading Tunify update..."
                        )
                        .setNotificationVisibility(
                            DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                        )
                        .setAllowedOverMetered(true)
                        .setAllowedOverRoaming(true)
                        .setDestinationInExternalPublicDir(
                            Environment.DIRECTORY_DOWNLOADS,
                            "Tunify-v$safeVer.apk"
                        )
                    dm.enqueue(request)
                    return Result.success(
                        if (isArabic) {
                            "بدأ تحميل ملف التحديث (APK) في مجلد التنزيلات"
                        } else {
                            "Started downloading APK to your Downloads folder"
                        }
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "DownloadManager enqueue failed, opening in browser: ${e.message}")
            }
        }

        val fallbackUrl = when {
            isSafeHttpUrl(apkUrl) -> apkUrl
            isSafeHttpUrl(storeUrl) -> storeUrl
            else -> ""
        }
        if (fallbackUrl.isNotBlank() && openExternalUrl(context, fallbackUrl)) {
            return Result.success(
                if (isArabic) "تم فتح صفحة التحديث في المتصفح" else "Opened update page in browser"
            )
        }

        if (openPlayStoreListing(context, storeUrl.takeIf { it.isNotBlank() })) {
            return Result.success(
                if (isArabic) "تم فتح صفحة التطبيق في المتجر" else "Opened app listing in store"
            )
        }

        return Result.failure(
            IllegalStateException(
                if (isArabic) "لا يوجد رابط تحديث متاح حالياً" else "No update download link available"
            )
        )
    }

    fun openPlayStoreListing(context: Context, customStoreUrl: String? = null): Boolean {
        val pkg = context.packageName
        if (!customStoreUrl.isNullOrBlank() && isSafeHttpUrl(customStoreUrl)) {
            if (openExternalUrl(context, customStoreUrl)) return true
        }
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(marketIntent)
            return true
        } catch (_: ActivityNotFoundException) {
            return openExternalUrl(
                context,
                "https://play.google.com/store/apps/details?id=$pkg"
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed opening Play Store market URI: ${e.message}")
            return openExternalUrl(
                context,
                "https://play.google.com/store/apps/details?id=$pkg"
            )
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
