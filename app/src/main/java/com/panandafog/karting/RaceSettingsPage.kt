package com.panandafog.karting

import android.app.Activity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun RaceSettingsPage(activity: Activity, settings: RaceSettings, close: () -> Unit) {
    var radio by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Boolean?>(null) }
    DetailPage(stringResource(R.string.radio_menu), close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsGroup(R.string.driver_display) {
                Toggle(R.string.display_landscape, settings.landscape, settings::forceLandscape)
                SettingsLink(R.string.layout_racing, stringResource(settings.layout.label)) { editing = false }
                SettingsLink(R.string.layout_finish) { editing = true }
            }
            SettingsGroup(R.string.live) {
                val options = RaceAssistant.options
                SettingsLink(R.string.radio_title, stringResource(if (options.enabled) R.string.radio_on
                    else R.string.radio_off)) { radio = true }
                Toggle(R.string.race_banner, settings.banner, settings::showBanner)
                Caption(stringResource(R.string.race_banner_help))
            }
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
        if (radio) RadioSettings { radio = false }
        editing?.let { finish -> LayoutEditor(activity, settings, finish) { editing = null } }
    }
}

@Composable
private fun SettingsGroup(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(title), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), content = content)
        }
    }
}

@Composable
private fun SettingsLink(label: Int, value: String? = null, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label))
            if (value != null) Caption(value)
        }
        Text("›", fontSize = 24.sp, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun LayoutEditor(activity: Activity, settings: RaceSettings, finish: Boolean, close: () -> Unit) {
    val layout = if (finish) DisplayLayout.FINISH else settings.layout
    val fields = settings.fields(layout)
    var preview by rememberSaveable { mutableStateOf(false) }
    DetailPage(stringResource(if (finish) R.string.layout_finish else R.string.layout_racing), close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
        }
        if (preview) {
            val done = { preview = false }
            Dialog(done, properties = DialogProperties(usePlatformDefaultWidth = false)) {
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
                Text("▾", color = MaterialTheme.colorScheme.primary)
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
