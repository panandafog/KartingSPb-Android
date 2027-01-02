package com.panandafog.karting

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

@Composable
internal fun UpdateHost(updates: AppUpdates, racing: Boolean, visible: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(updates, lifecycle, racing, updates.automatic) {
        if (racing || !updates.automatic) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                updates.check(manual = false)
                delay(60 * 60 * 1000L)
            }
        }
    }

    // Only the explicit Update action can start this flow. Returning from permission
    // settings must never trigger another permission prompt on denial.
    fun install() {
        try {
            when {
                racing -> updates.finishRequest(R.string.updates_racing)
                !context.packageManager.canRequestPackageInstalls() ->
                    updates.finishRequest(R.string.updates_permission)
                else -> {
                    context.startActivity(updates.installer())
                    updates.finishRequest()
                }
            }
        } catch (_: Exception) {
            updates.finishRequest(R.string.updates_install_failed)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        install()
    }
    LaunchedEffect(updates.pendingInstall) {
        if (!updates.pendingInstall) return@LaunchedEffect
        try {
            when {
                racing -> updates.finishRequest(R.string.updates_racing)
                !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ->
                    updates.finishRequest(R.string.updates_ready)
                context.packageManager.canRequestPackageInstalls() -> install()
                else -> {
                    updates.finishRequest(R.string.updates_permission)
                    permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", context.packageName, null)))
                }
            }
        } catch (_: Exception) {
            updates.finishRequest(R.string.updates_install_failed)
        }
    }

    AnimatedVisibility(visible && !racing && updates.showBanner && updates.release != null,
        modifier.safeDrawingPadding().imePadding().padding(horizontal = 12.dp, vertical = 6.dp),
        enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 6.dp) {
            Column(Modifier.widthIn(max = 480.dp).padding(horizontal = 14.dp, vertical = 6.dp)) {
                UpdateActions(updates, banner = true)
            }
        }
    }
}

@Composable
internal fun UpdateSettings(updates: AppUpdates, racing: Boolean, onVersionClick: (() -> Unit)?) {
    SettingsGroup(R.string.updates_title) {
        val tap = if (onVersionClick == null) Modifier else Modifier.clickable(onClick = onVersionClick)
        Row(Modifier.fillMaxWidth().then(tap).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_version), Modifier.weight(1f))
            Text(updates.installedVersion, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Toggle(R.string.updates_auto, updates.automatic, updates::setChecks)
        Caption(stringResource(R.string.updates_info))
        TextButton({ updates.check(manual = true) },
            enabled = !updates.checking && updates.percent == null && !updates.pendingInstall) {
            Text(stringResource(if (updates.checking) R.string.updates_checking else R.string.updates_check))
        }
        if (racing) Caption(stringResource(R.string.updates_racing))
        else UpdateActions(updates, banner = false)
    }
}

@Composable
private fun UpdateActions(updates: AppUpdates, banner: Boolean) {
    val release = updates.release
    val percent = updates.percent
    if (release != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.updates_available, release.version),
                    style = MaterialTheme.typography.titleSmall)
                Caption(if (percent == null) stringResource(R.string.updates_size,
                    (release.size + 1_048_575L) / 1_048_576L) else stringResource(R.string.updates_progress, percent))
            }
            if (percent == null && !updates.pendingInstall) {
                if (banner) TextButton(updates::later) { Text(stringResource(R.string.updates_later)) }
                Button(updates::update, enabled = !updates.checking,
                    contentPadding = PaddingValues(horizontal = 14.dp)) {
                    Text(stringResource(R.string.updates_action))
                }
            }
        }
        if (percent != null) LinearProgressIndicator(progress = { percent / 100f },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
    }
    updates.message?.let { Caption(stringResource(it)) }
}
