package com.panandafog.karting

import android.app.Activity
import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

@Composable
internal fun RaceSettingsPage(activity: Activity, settings: RaceSettings, updates: AppUpdates,
                              racing: Boolean, close: () -> Unit) {
    var radio by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val tools = activity.application as? Diagnostics
    val locked = tools?.available == false
    val taps = remember(locked) { VersionTaps() }
    val scroll = rememberScrollState()
    var reveal by remember { mutableStateOf(false) }
    val observeTouches = if (!locked) Modifier else Modifier.pointerInput(taps) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            taps.touchDown()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { taps.reset() }
    MenuSheet(R.string.radio_menu, close, observeTouches, scroll) {
        SettingsGroup(R.string.driver_display) {
            Toggle(R.string.display_landscape, settings.landscape, settings::forceLandscape)
            SettingsLink(R.string.layout_racing, stringResource(settings.layout.label)) { editing = false }
            SettingsLink(R.string.layout_finish) { editing = true }
        }
        SettingsGroup(R.string.live) {
            val options = RaceAssistant.options
            SettingsLink(R.string.radio_title, stringResource(when {
                !options.voiceEnabled -> R.string.radio_off
                options.automaticStart -> R.string.radio_auto_start
                else -> R.string.radio_manual
            })) { radio = true }
            Toggle(R.string.race_banner, settings.banner, settings::showBanner)
            Caption(stringResource(R.string.race_banner_help))
        }
        SettingsGroup(R.string.experimental_features) {
            Toggle(R.string.kart_trends, settings.kartTrends, settings::showKartTrends)
            Caption(stringResource(R.string.kart_trends_help))
            Toggle(R.string.kart_insights, settings.kartInsights, settings::showKartInsights)
            Caption(stringResource(R.string.kart_insights_help))
        }
        if (BuildConfig.DEBUG) {
            SettingsGroup(R.string.race_source) {
                for (direct in listOf(true, false)) {
                    Row(Modifier.fillMaxWidth().selectable(settings.preferBox == direct, role = Role.RadioButton) {
                        settings.chooseSource(direct)
                    }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(settings.preferBox == direct, null, Modifier.padding(end = 12.dp))
                        Text(stringResource(if (direct) R.string.race_direct else R.string.race_public))
                    }
                }
                Caption(stringResource(R.string.race_source_help))
            }
        }
        if (settings.preferBox) {
            SettingsGroup {
                Toggle(R.string.pilot_refresh, settings.refreshPilots, settings::setPilotRefresh)
                Caption(stringResource(R.string.pilot_refresh_help))
            }
        }
        val onVersionClick: (() -> Unit)? = if (!locked) null else ({
            if (taps.register(SystemClock.elapsedRealtime())) {
                tools?.unlock()
                reveal = true
            }
        })
        UpdateSettings(updates, racing, onVersionClick)
        AppInfo(racing || updates.percent != null || updates.pendingInstall)
        if (!locked) {
            tools?.Settings(LocalPilots.current.club, close)
            if (reveal) LaunchedEffect(Unit) {
                // Wait for the newly added section to be measured before scrolling to it.
                withFrameNanos { }
                try { scroll.animateScrollTo(scroll.maxValue) } finally { reveal = false }
            }
        }
        if (radio) RadioSettings { radio = false }
        editing?.let { finish -> LayoutEditor(activity, settings, finish) { editing = null } }
    }
}

@Composable
internal fun SignInInfo() {
    var show by rememberSaveable { mutableStateOf(false) }
    SettingsLink(R.string.sign_in_info) { show = true }
    if (show) DetailPage(stringResource(R.string.sign_in_info), { show = false }) {
        androidx.compose.foundation.lazy.LazyColumn(contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(stringResource(R.string.storage_enabled)) }
            item { SettingsGroup(R.string.box_sign_in) {
                Text(stringResource(R.string.box_service_info))
                Text(stringResource(R.string.box_remember_help))
            } }
            item { SettingsGroup(R.string.primo) {
                Text(stringResource(R.string.primo_service_info))
                Text(stringResource(R.string.primo_remember_help))
            } }
            item { Text(stringResource(R.string.storage_files)) }
            item { PrivacyLink() }
        }
    }
}

@Composable
internal fun SettingsGroup(title: Int? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) Text(stringResource(title), color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleMedium)
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), content = content)
        }
    }
}

@Composable
internal fun SettingsLink(label: Int, value: String? = null, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label))
            if (value != null) Caption(value)
        }
        Chevron(direction = ChevronDirection.FORWARD)
    }
}

@Composable
private fun LayoutEditor(activity: Activity, settings: RaceSettings, finish: Boolean, close: () -> Unit) {
    val layout = if (finish) DisplayLayout.FINISH else settings.layout
    val fields = settings.fields(layout)
    var preview by rememberSaveable { mutableStateOf(false) }
    MenuSheet(if (finish) R.string.layout_finish else R.string.layout_racing, close) {
        if (!finish) {
            Choice(stringResource(R.string.display_layout), layout, DisplayLayout.driving, { it.label }, settings::select)
        }
        Button({ preview = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.display_preview)) }
        if (layout == DisplayLayout.CLASSIC) {
            Caption(stringResource(R.string.display_classic))
        } else key(layout) {
            Caption(stringResource(R.string.display_help))
            fields.forEachIndexed { index, field ->
                Choice(stringResource(R.string.display_slot, index + 1), field, layout.choices, { it.label }) {
                    settings.customize(layout, fields.assign(index, it))
                }
            }
            TextButton({ settings.customize(layout, layout.defaults) }, enabled = fields != layout.defaults) {
                Text(stringResource(R.string.display_reset))
            }
        }
        if (preview) {
            val done = { preview = false }
            Dialog(done, properties = fullScreenDialogProperties) {
                val row = LiveRow("sample", kart = "17", position = 3, laps = 12, best = 32610, last = 32845,
                    gap = 2420, interval = 375, average = 33190, delta = -225, previous = 33070, pits = 1,
                    lapStart = 0L, duration = 33000L)
                val board = Board("", listOf(row), null, phase = if (finish) BoxPhase.FINISHED else BoxPhase.RUNNING,
                    fastest = 32206, seconds = 294, received = 19000L)
                DisplayWindow(activity, settings, board, row, board.received, done)
            }
        }
    }
}

@Composable
private fun <T> Choice(title: String, current: T, options: List<T>, label: (T) -> Int, select: (T) -> Unit) {
    var show by remember { mutableStateOf(false) }
    Box {
        OutlinedCard(onClick = { show = true }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Caption(title)
                    Text(stringResource(label(current)), style = MaterialTheme.typography.titleMedium)
                }
                Chevron(expanded = show)
            }
        }
        DropdownMenu(show, { show = false }) {
            for (option in options) DropdownMenuItem(text = {
                Text(stringResource(label(option)), color = if (option == current) MaterialTheme.colorScheme.primary
                    else LocalContentColor.current)
            }, onClick = { show = false; select(option) })
        }
    }
}
