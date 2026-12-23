package com.panandafog.karting

import android.Manifest
import androidx.core.content.edit
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun RacePermission() {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val active = RaceAssistant.active
    val background = RaceAssistant.options.background
    LaunchedEffect(active, background) {
        if (Build.VERSION.SDK_INT >= 33 && active != null && background && !RaceService.canNotify(context)) {
            val prefs = context.getSharedPreferences("radio", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("asked", false)) {
                prefs.edit { putBoolean("asked", true) }
                request.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
internal fun EngineerBar(club: Club) {
    var show by remember { mutableStateOf(false) }
    val options = RaceAssistant.options
    val run = RaceAssistant.active?.takeIf { it.club == club }
    val stopped = RaceAssistant.isStopped(club, LocalMonitor.current.feeds.getValue(club).board)
    val status = when {
        stopped -> R.string.stopped
        run?.lost == true -> R.string.reconnect
        !options.enabled -> R.string.radio_off
        run == null -> R.string.radio_waiting
        else -> RaceAssistant.speech.status
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.large)
        .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.radio_title), style = MaterialTheme.typography.titleSmall)
            Caption(stringResource(status))
        }
        if (stopped && (options.enabled || options.background)) {
            TextButton(RaceAssistant::resume) { Text(stringResource(R.string.radio_resume)) }
        } else {
            Switch(options.enabled, {
                if (it) RaceAssistant.resume()
                RaceAssistant.configure(options.copy(enabled = it))
            })
        }
        FilledTonalIconButton({ show = true }) {
            Icon(painterResource(R.drawable.settings), stringResource(R.string.radio_menu))
        }
    }
    if (show) RadioSettings { show = false }
}

@Composable
internal fun RadioSettings(close: () -> Unit) {
    val context = LocalContext.current
    val options = RaceAssistant.options
    val speech = RaceAssistant.speech
    val previewText = stringResource(R.string.radio_preview_text)
    val set = RaceAssistant::configure
    var preview by remember { mutableStateOf(false) }
    var notify by remember { mutableStateOf(RaceService.canNotify(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notify = RaceService.canNotify(context)
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        notify = RaceService.canNotify(context)
    }
    DisposableEffect(Unit) {
        onDispose { if (RaceAssistant.active == null || !RaceAssistant.options.enabled) speech.close() }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.radio_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Toggle(R.string.radio_background, options.background) { set(options.copy(background = it)) }
                Caption(stringResource(R.string.radio_help))
                if (options.background && !notify) {
                    TextButton({
                        val prefs = context.getSharedPreferences("radio", Context.MODE_PRIVATE)
                        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked", false)) {
                            prefs.edit { putBoolean("asked", true) }
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }
                    }) { Text(stringResource(R.string.radio_notify)) }
                }
                if (options.background && RaceAssistant.backgroundFailed) Caption(stringResource(R.string.radio_no_background))
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Toggle(R.string.radio_enabled, options.enabled) { set(options.copy(enabled = it)) }
                Toggle(R.string.radio_headphones, options.headphones) {
                    if (preview) speech.stop()
                    preview = false
                    set(options.copy(headphones = it))
                }
                TextButton({
                    preview = true
                    speech.prepare(options.headphones)
                    speech.speak(previewText)
                }) { Text(stringResource(R.string.radio_preview)) }
                if (preview || (RaceAssistant.active != null && options.enabled)) Caption(stringResource(speech.status))
                Caption(stringResource(R.string.radio_frequency))
                listOf(R.string.radio_one, R.string.radio_every_two, R.string.radio_every_three).forEachIndexed { index, label ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(options.frequency == index + 1, { set(options.copy(frequency = index + 1)) })
                        Text(stringResource(label))
                    }
                }
                Toggle(R.string.position, options.position) { set(options.copy(position = it)) }
                Toggle(R.string.last_lap, options.time) { set(options.copy(time = it)) }
                Toggle(R.string.lap_delta, options.delta) { set(options.copy(delta = it)) }
                Toggle(R.string.radio_record, options.records) { set(options.copy(records = it)) }
                Toggle(R.string.radio_left, options.remaining) { set(options.copy(remaining = it)) }
                Toggle(R.string.finished, options.finish) { set(options.copy(finish = it)) }
                if (RaceAssistant.active != null) {
                    TextButton({ RaceAssistant.stopForHeat(); close() }) { Text(stringResource(R.string.radio_stop)) }
                }
            }
        },
        confirmButton = { TextButton(close) { Text(stringResource(R.string.radio_done)) } }
    )
}

@Composable
internal fun Toggle(label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked, null)
    }
}
