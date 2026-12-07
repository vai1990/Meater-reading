package com.example.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val tagName: String,
    val releaseName: String,
    val publishedAtFormatted: String,
    val publishedAtMillis: Long,
    val releasePageUrl: String,
    val releaseNotes: String
)

object AppUpdateChecker {

    private const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/vai1990/Meater-reading/releases/latest"
    const val FALLBACK_RELEASES_PAGE_URL =
        "https://github.com/vai1990/Meater-reading/releases/latest"

    private const val PREFS_NAME = "app_update_prefs"
    private const val KEY_DISMISSED_TAG = "dismissed_release_tag"
    private const val UPDATE_TIME_BUFFER_MS = 120_000L // 2-minute safety buffer

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    suspend fun checkLatestRelease(
        context: Context,
        includeDismissed: Boolean
    ): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(LATEST_RELEASE_API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "SmartMeterPro-Android")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    // No GitHub release published yet
                    return@runCatching null
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException("GitHub API HTTP ${response.code}")
                }
                val bodyText = response.body?.string().orEmpty()
                if (bodyText.isBlank()) return@runCatching null

                val json = JSONObject(bodyText)
                val tagName = json.optString("tag_name", "").trim()
                if (tagName.isEmpty()) return@runCatching null

                val releaseName = json.optString("name", "").trim().ifEmpty { tagName }
                val publishedAtRaw = json.optString("published_at", "").trim()
                val publishedAtMillis = parseIsoUtcMillis(publishedAtRaw)
                if (publishedAtMillis <= 0L) return@runCatching null

                val installedTimeMillis = getInstalledUpdateTimeMillis(context)
                val isNewerThanInstalled = publishedAtMillis > (installedTimeMillis + UPDATE_TIME_BUFFER_MS)
                if (!isNewerThanInstalled) {
                    return@runCatching null
                }

                if (!includeDismissed && tagName == getDismissedTag(context)) {
                    return@runCatching null
                }

                val htmlUrl = json.optString("html_url", "").trim()
                    .ifEmpty { FALLBACK_RELEASES_PAGE_URL }
                val notes = json.optString("body", "").trim()
                    .lineSequence()
                    .filter { it.isNotBlank() }
                    .take(4)
                    .joinToString("\n")
                    .take(280)

                AppUpdateInfo(
                    tagName = tagName,
                    releaseName = releaseName,
                    publishedAtFormatted = formatDisplayDate(publishedAtMillis),
                    publishedAtMillis = publishedAtMillis,
                    releasePageUrl = htmlUrl,
                    releaseNotes = notes
                )
            }
        }
    }

    fun dismissReleaseTag(context: Context, tagName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISMISSED_TAG, tagName)
            .apply()
    }

    fun openReleaseInBrowser(context: Context, releasePageUrl: String): Boolean {
        val safeUrl = releasePageUrl.trim().ifEmpty { FALLBACK_RELEASES_PAGE_URL }
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun getDismissedTag(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DISMISSED_TAG, "")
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
