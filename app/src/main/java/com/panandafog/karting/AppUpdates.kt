package com.panandafog.karting

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.compose.runtime.*
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import java.io.File

class UpdateFileProvider : FileProvider()

private fun PackageInfo.signer() = signingInfo?.apkContentsSigners?.singleOrNull()

// Older Android parsers only collect APK certificates when GET_SIGNATURES is set.
// Always compare the actual current signer from SigningInfo, never a legacy signer.
@Suppress("DEPRECATION")
private const val ARCHIVE_FLAGS = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES

internal class AppUpdates(private val app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("github-updates", Context.MODE_PRIVATE)
    private val installed = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    private val directory = File(app.cacheDir, "updates")
    private var ready: File? = null
    val installedVersion = "${installed.versionName ?: "—"} (${installed.longVersionCode})"

    var automatic by mutableStateOf(prefs.getBoolean("automatic", true))
        private set
    var release by mutableStateOf(prefs.getString("release", null)?.let {
        runCatching { GitHubRelease.restore(it) }.getOrNull()?.takeIf { item -> item.code > installed.longVersionCode }
    })
        private set
    var checking by mutableStateOf(false)
        private set
    var percent by mutableStateOf<Int?>(null)
        private set
    var message by mutableStateOf<Int?>(null)
        private set
    var pendingInstall by mutableStateOf(false)
        private set
    var showBanner by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch(Dispatchers.IO) {
            directory.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - UPDATE_DAY }
                ?.forEach { it.delete() }
        }
    }

    private fun offer(now: Long) {
        val item = release ?: return
        showBanner = automatic && (prefs.getLong("laterCode", 0) != item.code ||
            elapsedSince(now, prefs.getLong("laterAt", 0), UPDATE_DAY))
    }

    fun setChecks(enabled: Boolean) {
        automatic = enabled
        prefs.edit { putBoolean("automatic", enabled) }
        if (!enabled) showBanner = false else check(manual = true)
    }

    fun later() {
        val item = release ?: return
        prefs.edit {
            putLong("laterCode", item.code)
            putLong("laterAt", System.currentTimeMillis())
        }
        showBanner = false
        pendingInstall = false
    }

    fun check(manual: Boolean) {
        if (checking || percent != null || pendingInstall || (!manual && !automatic)) return
        val now = System.currentTimeMillis()
        if (!manual) {
            offer(now)
            if (!elapsedSince(now, prefs.getLong("checkedAt", 0), UPDATE_DAY) ||
                !elapsedSince(now, prefs.getLong("attemptedAt", 0), 60 * 60 * 1000L)) return
        }
        checking = true
        prefs.edit { putLong("attemptedAt", now) }
        if (manual) message = null
        viewModelScope.launch {
            try {
                val next = withContext(Dispatchers.IO) { GitHubUpdates.latest(installed.longVersionCode) }
                if (release != next) ready = null
                release = next
                prefs.edit {
                    putLong("checkedAt", now)
                    putString("release", next?.cached())
                }
                showBanner = false
                if (next != null) offer(now)
                message = if (next == null) R.string.updates_current else null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (manual) message = R.string.updates_failed
            } finally {
                checking = false
            }
        }
    }

    fun update() {
        val item = release ?: return
        if (checking || percent != null || pendingInstall) return
        message = null
        if (ready?.length() == item.size) {
            pendingInstall = true
            return
        }
        percent = 0
        viewModelScope.launch {
            try {
                ready = withContext(Dispatchers.IO) {
                    directory.mkdirs()
                    val file = File.createTempFile("karting-", ".apk", directory)
                    try {
                        GitHubUpdates.download(item, file) { value ->
                            ensureActive()
                            percent = value
                        }
                        val apk = requireNotNull(app.packageManager.getPackageArchiveInfo(file.path, ARCHIVE_FLAGS))
                        require(apk.packageName == installed.packageName && apk.versionName == item.version &&
                            apk.longVersionCode == item.code && item.code > installed.longVersionCode)
                        require(apk.signer() != null && apk.signer() == installed.signer())
                        file
                    } catch (e: Exception) {
                        file.delete()
                        throw e
                    }
                }
                pendingInstall = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                message = R.string.updates_invalid
            } catch (_: Exception) {
                message = R.string.updates_download_failed
            } finally {
                percent = null
            }
        }
    }

    fun finishRequest(status: Int? = null) {
        pendingInstall = false
        message = status
    }

    fun installer(): Intent {
        val uri = FileProvider.getUriForFile(app, app.packageName + ".updates", checkNotNull(ready))
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
