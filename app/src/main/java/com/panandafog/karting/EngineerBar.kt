package com.panandafog.karting

import android.Manifest
import android.app.Application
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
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
internal fun EngineerBar(run: RaceAssistant.RaceRun, openSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.large)
        .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val row = if (run.waiting) null else run.tracker.driver
            val label = row?.name ?: stringResource(R.string.radio_waiting)
            Text(listOfNotNull(stringResource(run.club.title), row?.kart?.let { "#$it" }, label).joinToString(" · "),
                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val status = when {
                run.lost -> R.string.reconnect
                RaceAssistant.speech.status != R.string.radio_ready -> RaceAssistant.speech.status
                run.backgroundActive -> R.string.radio_background_active
                else -> R.string.radio_foreground
            }
            Caption(stringResource(status))
        }
        TextButton(run::stopVoice) { Text(stringResource(R.string.radio_voice_stop)) }
        IconButton(openSettings) {
            Icon(painterResource(R.drawable.voice_controls), stringResource(R.string.radio_title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun RadioSettings(close: () -> Unit) {
    val context = LocalContext.current
    val options = RaceAssistant.options
    // The sample must never relax the output restrictions of an active race.
    val app = context.applicationContext as Application
    val sample = remember(app) { RaceSpeech(app) }
    val set = RaceAssistant::configure
    var preview by remember { mutableStateOf(false) }
    var notify by remember { mutableStateOf(RaceService.canNotify(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notify = RaceService.canNotify(context)
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        notify = RaceService.canNotify(context)
    }
    DisposableEffect(sample) {
        onDispose { sample.close() }
    }
    LaunchedEffect(sample, options.speech) {
        sample.prepareSample(options.speech)
    }
    MenuSheet(R.string.radio_title, close) {
        SettingsGroup {
            Toggle(R.string.radio_enabled, options.voiceEnabled) {
                set(options.copy(voiceEnabled = it))
            }
            if (options.voiceEnabled) Toggle(R.string.radio_auto_start, options.automaticStart) {
                preview = false
                set(options.copy(automaticStart = it))
            }
            if (options.voiceEnabled && options.automaticStart) {
                Toggle(R.string.radio_headphones, options.headphones) {
                    preview = false
                    set(options.copy(headphones = it))
                }
            }
            if (options.voiceEnabled) Caption(stringResource(if (options.automaticStart) R.string.radio_auto_hint else R.string.radio_manual_hint))
        }
        SettingsGroup {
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
        }
        SettingsGroup(R.string.radio_voice) {
            val voice = options.speech
            val system = stringResource(R.string.radio_default)
            VoiceChoice(R.string.radio_language, voice.language, listOf("" to system, "ru" to "Русский", "en" to "English")) {
                set(options.copy(speech = voice.changeLanguage(it)))
            }
            VoiceChoice(R.string.radio_voice, voice.voice, listOf("" to system) + sample.voices.map { it to it }) {
                set(options.copy(speech = voice.copy(voice = it)))
            }
            Caption(stringResource(if (sample.fallback) R.string.radio_voice_missing else R.string.radio_voices_hint))
            val rate = rememberSliderState(value = voice.speed.toFloat(), trackRange = 70f..140f, steps = 13)
            LaunchedEffect(voice.speed) { rate.value = voice.speed.toFloat() }
            Text(stringResource(R.string.radio_speed) + " · " + rate.value.toInt() + "%")
            Slider(rate, onValueChange = { rate.value = it }, onValueChangeFinished = {
                set(options.copy(speech = voice.copy(speed = kotlin.math.round(rate.value / 5).toInt() * 5)))
            })
            TextButton({
                preview = true
                sample.prepareSample(voice)
                sample.speak(voice.strings(context).getString(R.string.radio_preview_text))
            }) { Text(stringResource(R.string.radio_preview)) }
            when {
                preview || sample.status == R.string.radio_unavailable -> Caption(stringResource(sample.status))
                RaceAssistant.active?.voiceActive == true -> Caption(stringResource(RaceAssistant.speech.status))
            }
            if (voice != VoiceOptions()) TextButton({ set(options.copy(speech = VoiceOptions())) }) {
                Text(stringResource(R.string.radio_reset))
            }
        }
        SettingsGroup(R.string.radio_frequency) {
            listOf(R.string.radio_one, R.string.radio_every_two, R.string.radio_every_three).forEachIndexed { index, label ->
                val selected = options.frequency == index + 1
                Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) {
                    set(options.copy(frequency = index + 1))
                }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected, null, Modifier.padding(end = 12.dp))
                    Text(stringResource(label))
                }
            }
        }
        SettingsGroup(R.string.radio_announcements) {
            Toggle(R.string.radio_position_label, options.position) { set(options.copy(position = it)) }
            Toggle(R.string.last_lap, options.time) { set(options.copy(time = it)) }
            Toggle(R.string.lap_delta, options.delta) { set(options.copy(delta = it)) }
            Toggle(R.string.radio_record, options.records) { set(options.copy(records = it)) }
            Toggle(R.string.radio_left, options.remaining) { set(options.copy(remaining = it)) }
            Toggle(R.string.finished, options.finish) { set(options.copy(finish = it)) }
            if (RaceAssistant.active != null) {
                TextButton({ RaceAssistant.stopForHeat(); close() }) { Text(stringResource(R.string.radio_stop)) }
            }
        }
        TextButton(close, Modifier.fillMaxWidth()) { Text(stringResource(R.string.radio_done)) }
    }
}

@Composable
private fun VoiceChoice(title: Int, selected: String, choices: List<Pair<String, String>>, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton({ expanded = true }, Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Caption(stringResource(title))
                Text(choices.firstOrNull { it.first == selected }?.second ?: choices.first().second)
            }
            Chevron(expanded = expanded)
        }
        DropdownMenu(expanded, { expanded = false }, Modifier.heightIn(max = 320.dp)) {
            for ((value, label) in choices) DropdownMenuItem(text = { Text(label) }, onClick = {
                expanded = false
                select(value)
            })
        }
    }
}

@Composable
internal fun Toggle(label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked, null)
    }
}
