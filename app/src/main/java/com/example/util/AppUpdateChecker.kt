package com.example.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val updateKey: String,
    val tagName: String,
    val releaseName: String,
    val publishedAtFormatted: String,
    val publishedAtMillis: Long,
    val downloadUrl: String,
    val releasePageUrl: String,
    val releaseNotes: String
)

object AppUpdateChecker {

    private const val REPO_OWNER = "vai1990"
    private const val REPO_NAME = "Meater-reading"

    private const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    private const val RAW_SHA256_URL =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/apk-distribution/app-debug.apk.sha256"
    private const val RAW_DIRECT_APK_URL =
        "https://github.com/$REPO_OWNER/$REPO_NAME/raw/main/apk-distribution/app-debug.apk"
    const val FALLBACK_RELEASES_PAGE_URL =
        "https://github.com/$REPO_OWNER/$REPO_NAME/releases/latest"
    private const val LATEST_RELEASE_DIRECT_APK_URL =
        "https://github.com/$REPO_OWNER/$REPO_NAME/releases/latest/download/app-debug.apk"

    private const val PREFS_NAME = "app_update_prefs"
    private const val KEY_DISMISSED_UPDATE = "dismissed_update_key"
    private const val FALLBACK_TIME_BUFFER_MS = 10_000L
    private val SHA256_REGEX = Regex("\\b([0-9a-fA-F]{64})\\b")

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private data class ReleaseMetadata(
        val tagName: String,
        val releaseName: String,
        val publishedAtMillis: Long,
        val htmlUrl: String,
        val apkDownloadUrl: String,
        val sha256: String,
        val notes: String
    )

    suspend fun checkLatestRelease(
        context: Context,
        includeDismissed: Boolean
    ): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val installedApkSha256 = computeInstalledApkSha256(context)
            val installedTimeMillis = getInstalledUpdateTimeMillis(context)

            val rawMainSha256 = fetchRawMainSha256()
            val releaseMetaResult = runCatching { fetchLatestGitHubRelease() }
            val releaseMeta = releaseMetaResult.getOrNull()

            if (releaseMeta == null && rawMainSha256.isEmpty()) {
                // Both GitHub Releases API and Raw CDN failed -> surface the underlying error
                throw (releaseMetaResult.exceptionOrNull()
                    ?: IllegalStateException("GitHub अपडेट सर्व्हरशी संपर्क होऊ शकला नाही"))
            }

            // Decide the freshest authoritative remote build:
            // 1. If main branch has a newer APK SHA-256 than the currently published release,
            //    point directly to main's verified APK so users get updates immediately after push.
            // 2. If the GitHub Release matches main (or raw SHA couldn't be fetched), use the GitHub Release.
            val useRawMainFallback = rawMainSha256.isNotEmpty() && (
                releaseMeta == null ||
                    (releaseMeta.sha256.isNotEmpty() && !releaseMeta.sha256.equals(rawMainSha256, ignoreCase = true))
                )

            val targetSha256: String
            val updateKey: String
            val tagName: String
            val releaseName: String
            val publishedAtMillis: Long
            val downloadUrl: String
            val releasePageUrl: String
            val notes: String

            if (useRawMainFallback) {
                targetSha256 = rawMainSha256
                updateKey = rawMainSha256.lowercase(Locale.US)
                tagName = "build-${rawMainSha256.take(8)}"
                releaseName = "Smart Meter Pro (Latest Build)"
                publishedAtMillis = System.currentTimeMillis()
                downloadUrl = RAW_DIRECT_APK_URL
                releasePageUrl = releaseMeta?.htmlUrl ?: FALLBACK_RELEASES_PAGE_URL
                notes = "नवीन अपडेट GitHub वर उपलब्ध आहे."
            } else {
                val meta = releaseMeta!!
                targetSha256 = meta.sha256.ifEmpty { rawMainSha256 }
                updateKey = targetSha256.ifEmpty { meta.tagName }.lowercase(Locale.US)
                tagName = meta.tagName
                releaseName = meta.releaseName
                publishedAtMillis = meta.publishedAtMillis
                downloadUrl = meta.apkDownloadUrl.ifEmpty { LATEST_RELEASE_DIRECT_APK_URL }
                releasePageUrl = meta.htmlUrl.ifEmpty { FALLBACK_RELEASES_PAGE_URL }
                notes = meta.notes
            }

            // Exact comparison using installed APK SHA-256 (immune to phone clock / timezone / reinstall time)
            val isUpdateAvailable = if (installedApkSha256.isNotEmpty() && targetSha256.isNotEmpty()) {
                !installedApkSha256.equals(targetSha256, ignoreCase = true)
            } else {
                publishedAtMillis > (installedTimeMillis + FALLBACK_TIME_BUFFER_MS)
            }

            if (!isUpdateAvailable) {
                return@runCatching null
            }

            if (!includeDismissed && updateKey == getDismissedUpdateKey(context)) {
                return@runCatching null
            }

            AppUpdateInfo(
                updateKey = updateKey,
                tagName = tagName,
                releaseName = releaseName,
                publishedAtFormatted = if (publishedAtMillis > 0L) formatDisplayDate(publishedAtMillis) else "Latest",
                publishedAtMillis = publishedAtMillis,
                downloadUrl = downloadUrl,
                releasePageUrl = releasePageUrl,
                releaseNotes = notes
            )
        }
    }

    fun dismissUpdate(context: Context, updateKey: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISMISSED_UPDATE, updateKey.lowercase(Locale.US))
            .apply()
    }

    fun openReleaseInBrowser(context: Context, targetUrl: String): Boolean {
        val safeUrl = targetUrl.trim().ifEmpty { FALLBACK_RELEASES_PAGE_URL }
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun fetchLatestGitHubRelease(): ReleaseMetadata? {
        val request = Request.Builder()
            .url(LATEST_RELEASE_API_URL)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Accept", "application/vnd.github+json")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "SmartMeterPro-Android")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (response.code == 404) {
                return null
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("GitHub API HTTP ${response.code}")
            }
            val bodyText = response.body?.string().orEmpty()
            if (bodyText.isBlank()) return null

            val json = JSONObject(bodyText)
            val tagName = json.optString("tag_name", "").trim()
            if (tagName.isEmpty()) return null

            val releaseName = json.optString("name", "").trim().ifEmpty { tagName }
            val publishedAtRaw = json.optString("published_at", "").trim()
            val publishedAtMillis = parseIsoUtcMillis(publishedAtRaw)
            val htmlUrl = json.optString("html_url", "").trim().ifEmpty { FALLBACK_RELEASES_PAGE_URL }
            val body = json.optString("body", "").trim()

            var apkDownloadUrl = ""
            var assetSha256 = ""
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkDownloadUrl = asset.optString("browser_download_url", "").trim()
                        val digest = asset.optString("digest", "").trim()
                        if (digest.startsWith("sha256:", ignoreCase = true)) {
                            val candidate = digest.substringAfter(":").trim()
                            if (SHA256_REGEX.matches(candidate)) {
                                assetSha256 = candidate.lowercase(Locale.US)
                            }
                        }
                        break
                    }
                }
            }

            val bodySha256 = SHA256_REGEX.find(body)?.groupValues?.getOrNull(1)?.lowercase(Locale.US).orEmpty()
            val resolvedSha256 = assetSha256.ifEmpty { bodySha256 }

            val notes = body
                .lineSequence()
                .filter { it.isNotBlank() }
                .take(4)
                .joinToString("\n")
                .take(280)

            return ReleaseMetadata(
                tagName = tagName,
                releaseName = releaseName,
                publishedAtMillis = publishedAtMillis,
                htmlUrl = htmlUrl,
                apkDownloadUrl = apkDownloadUrl.ifEmpty { LATEST_RELEASE_DIRECT_APK_URL },
                sha256 = resolvedSha256,
                notes = notes
            )
        }
    }

    private fun fetchRawMainSha256(): String {
        return runCatching {
            val cacheBustedUrl = "$RAW_SHA256_URL?t=${System.currentTimeMillis()}"
            val request = Request.Builder()
                .url(cacheBustedUrl)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Cache-Control", "no-cache")
                .header("User-Agent", "SmartMeterPro-Android")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching ""
                val text = response.body?.string().orEmpty().trim()
                SHA256_REGEX.find(text)?.groupValues?.getOrNull(1)?.lowercase(Locale.US).orEmpty()
            }
        }.getOrDefault("")
    }

    private fun computeInstalledApkSha256(context: Context): String {
        return runCatching {
            val sourcePath = context.applicationInfo?.sourceDir ?: return@runCatching ""
            val apkFile = File(sourcePath)
            if (!apkFile.exists() || !apkFile.canRead()) return@runCatching ""

            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(apkFile).use { fis ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = fis.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrDefault("")
    }

    private fun getDismissedUpdateKey(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DISMISSED_UPDATE, "")
            .orEmpty()
    }

    private fun getInstalledUpdateTimeMillis(context: Context): Long {
        return runCatching {
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            packageInfo.lastUpdateTime
        }.getOrDefault(0L)
    }

    private fun parseIsoUtcMillis(raw: String): Long {
        if (raw.isBlank()) return 0L
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
        )
        for (pattern in patterns) {
            runCatching {
                val parser = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = parser.parse(raw)
                if (parsed != null) return parsed.time
            }
        }
        return 0L
    }

    private fun formatDisplayDate(millis: Long): String {
        val formatter = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
        return formatter.format(Date(millis))
    }
}
