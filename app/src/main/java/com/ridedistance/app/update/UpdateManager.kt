package com.ridedistance.app.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.ridedistance.app.BuildConfig
import com.ridedistance.app.analytics.InstallCounter
import com.ridedistance.app.data.SettingsRepository
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * In-app updates via GitHub Releases + remote config via a JSON file in the
 * repo. Publishing a new GitHub Release is all it takes for installed apps
 * to offer a one-tap update; editing config/app-config.json on main changes
 * announcement/banner behaviour with no update at all.
 *
 * Everything here fails silently: a rider with no signal just sees the app
 * as before. The only endpoints contacted are api.github.com and
 * raw.githubusercontent.com; no identifiers are sent.
 */
object UpdateManager {

    private const val RELEASES_URL =
        "https://api.github.com/repos/malikalibinhafeez/RideDistance/releases/latest"
    private const val CONFIG_URL =
        "https://raw.githubusercontent.com/malikalibinhafeez/RideDistance/main/config/app-config.json"
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L

    data class State(
        val checking: Boolean = false,
        val update: UpdateInfo? = null,
        val downloading: Boolean = false,
        val downloadPercent: Int? = null,
        val message: String? = null,
        /** True after a manual check that found nothing (for feedback). */
        val upToDate: Boolean = false
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _config = MutableStateFlow(RemoteConfig())
    val config: StateFlow<RemoteConfig> = _config.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var checkInFlight = false
    @Volatile private var downloadInFlight = false

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** True when the remote config says this build is too old. */
    fun isBelowMinSupported(): Boolean =
        VersionCompare.isNewer(_config.value.minSupportedVersion, currentVersion)

    /**
     * Loads the cached config immediately (so banners show offline), then
     * refreshes update + config from GitHub at most once per 6 hours
     * unless [force] (manual "Check for updates").
     */
    fun checkIfDue(context: Context, force: Boolean = false) {
        if (checkInFlight) return
        checkInFlight = true
        val appContext = context.applicationContext
        scope.launch {
            try {
                SettingsRepository.getCachedRemoteConfig()?.let { cached ->
                    parseRemoteConfig(cached)?.let { _config.value = it }
                }
                // Anonymous install/active counting (kill-switch in
                // remote config). Independent of the 6h update throttle.
                InstallCounter.maybePing(_config.value.analyticsEnabled)
                val last = SettingsRepository.getLastUpdateCheckMs()
                val due = force || System.currentTimeMillis() - last >= CHECK_INTERVAL_MS
                if (!due) return@launch
                if (force) {
                    _state.value = _state.value.copy(
                        checking = true, message = null, upToDate = false
                    )
                }
                val releaseJson = fetch(RELEASES_URL)
                val configJson = fetch(CONFIG_URL)
                // Only stamp the throttle when at least one call reached
                // GitHub, so a rider who was offline retries next launch.
                if (releaseJson != null || configJson != null) {
                    SettingsRepository.setLastUpdateCheckMs(System.currentTimeMillis())
                }
                if (configJson != null) {
                    parseRemoteConfig(configJson)?.let { parsed ->
                        _config.value = parsed
                        SettingsRepository.setCachedRemoteConfig(configJson)
                    }
                }
                val update = releaseJson?.let { parseLatestRelease(it, currentVersion) }
                _state.value = _state.value.copy(
                    checking = false,
                    update = update ?: _state.value.update,
                    upToDate = force && update == null && releaseJson != null,
                    message = if (force && releaseJson == null) {
                        "Could not check for updates. Check your internet and try again."
                    } else {
                        _state.value.message
                    }
                )
            } catch (_: Exception) {
                // Silent by design; manual check already reported above.
                _state.value = _state.value.copy(checking = false)
            } finally {
                checkInFlight = false
            }
        }
    }

    private suspend fun fetch(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "RideDistance/${BuildConfig.VERSION_NAME} (Android)")
                .header("Accept", "application/vnd.github+json")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Downloads the update APK with DownloadManager (system progress UI,
     * no storage permission) and launches the installer when done. The
     * update installs over the current app as long as it is signed with
     * the same key as the installed build.
     */
    fun downloadAndInstall(context: Context) {
        val info = _state.value.update ?: return
        val apkUrl = info.apkUrl
        if (apkUrl == null) {
            openReleasePage(context)
            return
        }
        if (downloadInFlight) return

        // Android 8+: the rider must allow installs from this app once.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            _state.value = _state.value.copy(
                message = "Allow RideDistance to install updates, then tap Update again."
            )
            try {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            } catch (_: Exception) {
                openReleasePage(context)
            }
            return
        }

        downloadInFlight = true
        val appContext = context.applicationContext
        _state.value = _state.value.copy(
            downloading = true, downloadPercent = 0, message = null
        )
        scope.launch {
            try {
                val fileName = "RideDistance-${info.version}.apk"
                val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                if (dir == null) throw IllegalStateException("No download folder")
                val target = File(dir, fileName)
                if (target.exists()) target.delete()

                val downloadManager =
                    appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                val request = DownloadManager.Request(Uri.parse(apkUrl))
                    .setTitle("RideDistance ${info.version}")
                    .setDescription("Downloading update…")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                    )
                    .setDestinationInExternalFilesDir(
                        appContext, Environment.DIRECTORY_DOWNLOADS, fileName
                    )
                val downloadId = downloadManager.enqueue(request)

                val downloaded = pollDownload(downloadManager, downloadId)
                if (!downloaded || !target.exists() || target.length() == 0L) {
                    _state.value = _state.value.copy(
                        downloading = false,
                        downloadPercent = null,
                        message = "Download failed. Tap Update to retry, or open the release page."
                    )
                    return@launch
                }
                _state.value = _state.value.copy(
                    downloading = false,
                    downloadPercent = null,
                    message = "Download complete — tap Install to finish updating."
                )
                launchInstaller(appContext, target)
            } catch (_: Exception) {
                _state.value = _state.value.copy(
                    downloading = false,
                    downloadPercent = null,
                    message = "Download failed. Tap Update to retry, or open the release page."
                )
            } finally {
                downloadInFlight = false
            }
        }
    }

    /** Polls DownloadManager until success/failure; updates progress state. */
    private suspend fun pollDownload(
        downloadManager: DownloadManager,
        downloadId: Long
    ): Boolean {
        // ~10 minutes ceiling: a 15 MB APK on slow mobile data.
        repeat(1200) {
            val query = DownloadManager.Query().setFilterById(downloadId)
            downloadManager.query(query)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val status = cursor.getInt(
                        cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                    )
                    when (status) {
                        DownloadManager.STATUS_SUCCESSFUL -> return true
                        DownloadManager.STATUS_FAILED -> return false
                        else -> {
                            val total = cursor.getLong(
                                cursor.getColumnIndexOrThrow(
                                    DownloadManager.COLUMN_TOTAL_SIZE_BYTES
                                )
                            )
                            val done = cursor.getLong(
                                cursor.getColumnIndexOrThrow(
                                    DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR
                                )
                            )
                            if (total > 0) {
                                val percent = ((done * 100) / total).toInt().coerceIn(0, 100)
                                if (percent != _state.value.downloadPercent) {
                                    _state.value =
                                        _state.value.copy(downloadPercent = percent)
                                }
                            }
                        }
                    }
                }
            }
            delay(500)
        }
        return false
    }

    private fun launchInstaller(context: Context, apk: File) {
        try {
            val uri = FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", apk
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                message = "Could not open the installer. Use the release page instead."
            )
        }
    }

    /** Fallback: open the GitHub release page in the browser. */
    fun openReleasePage(context: Context) {
        val url = _state.value.update?.releaseUrl
            ?: "https://github.com/malikalibinhafeez/RideDistance/releases/latest"
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            _state.value = _state.value.copy(message = url)
        }
    }

    fun dismissMessage() {
        _state.value = _state.value.copy(message = null, upToDate = false)
    }
}
