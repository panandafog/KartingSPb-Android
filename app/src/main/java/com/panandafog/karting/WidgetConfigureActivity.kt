package com.panandafog.karting

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

class WidgetConfigureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val reply = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, reply)
        val kind = WidgetKind.installed(this, id)
        if (kind == null || intent.action != AppWidgetManager.ACTION_APPWIDGET_CONFIGURE) {
            finish()
            return
        }
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        val store = WidgetStore(applicationContext)
        setContent {
            KartingTheme {
                WidgetEditor(kind, store, id, ::finish) { options ->
                    if (WidgetKind.installed(this, id) == kind) {
                        store.configure(id, options.forKind(kind, store.selected))
                        WidgetUpdates.bind(applicationContext, store.instance(id, kind))
                        setResult(RESULT_OK, reply)
                    }
                    finish()
                }
            }
        }
    }
}

@Composable
private fun WidgetEditor(kind: WidgetKind, store: WidgetStore, id: Int, cancel: () -> Unit, save: (WidgetOptions) -> Unit) {
    var encoded by rememberSaveable(id) { mutableStateOf(store.options(id, kind).encode()) }
    val options = remember(encoded) { WidgetOptions.decode(encoded, kind, store.selected) }
    val club = options.club ?: store.selected
    val isPrimo = club == Club.PRIMO
    val description = when (kind) {
        WidgetKind.FORM -> R.string.widget_form_description
        WidgetKind.RANK -> R.string.widget_rank_hint
        WidgetKind.ACTIONS -> R.string.widget_actions_description
        WidgetKind.KARTS -> R.string.widget_karts_description
        else -> if (isPrimo) R.string.widget_primo_hint else R.string.widget_edit_hint
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Text(stringResource(kind.title), Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                style = MaterialTheme.typography.titleLarge)
            HeaderDivider()
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                WidgetPreview(store, id, WidgetInstance(AppWidgetManager.INVALID_APPWIDGET_ID, kind, options, club))
                Text(stringResource(description), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
                if (kind in listOf(WidgetKind.PACE, WidgetKind.OVERVIEW, WidgetKind.FORM, WidgetKind.WIDE)) {
                    Text(stringResource(R.string.widget_line_hint), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium)
                }
                WidgetChoices(R.string.widget_club_label, listOf(null) + Club.entries, options.club, {
                    stringResource(it?.title ?: R.string.widget_follow)
                }) { encoded = options.copy(club = it).encode() }
                if (kind.periods(club).isNotEmpty()) {
                    WidgetChoices(R.string.widget_period, kind.periods(club), options.period, {
                        stringResource(it.label(kind, club))
                    }) { encoded = options.copy(period = it).encode() }
                }
                if (kind.supportsCount) {
                    WidgetChoices(R.string.widget_count, WidgetOptions.counts, options.limit, { it.toString() }) {
                        encoded = options.copy(limit = it).encode()
                    }
                }
                WidgetChoices(R.string.widget_theme, WidgetTheme.entries, options.theme, { stringResource(it.title) }) {
                    encoded = options.copy(theme = it).encode()
                }
            }
            HeaderDivider()
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(cancel, Modifier.weight(1f)) { Text(stringResource(R.string.widget_cancel)) }
                Button({ save(options) }, Modifier.weight(1f)) { Text(stringResource(R.string.widget_save)) }
            }
        }
    }
}

@Composable
private fun <T> WidgetChoices(title: Int, choices: List<T>, value: T, label: @Composable (T) -> String, choose: (T) -> Unit) {
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in choices) {
                FilterChip(choice == value, { choose(choice) }, { Text(label(choice)) })
            }
        }
    }
}

@Composable
private fun WidgetPreview(store: WidgetStore, id: Int, instance: WidgetInstance) {
    val context = LocalContext.current
    val kind = instance.kind
    val bounds = remember(context, id) { AppWidgetManager.getInstance(context).getAppWidgetOptions(id) }
    val targetWidth = bounds.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
    val targetHeight = bounds.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
    // Some hosts give a size only after the first placement. Bound the preview
    // to the editor while keeping the on-device choice of compact or tall layout.
    val desiredWidth = targetWidth.takeIf { it > 0 }?.coerceIn(110, 350) ?:
        if (kind == WidgetKind.SUMMARY || kind == WidgetKind.LATEST) 148 else 350
    val height = targetHeight.takeIf { it > 0 }?.coerceIn(110, 288) ?:
        if (kind == WidgetKind.OVERVIEW) 260 else 148
    val snapshot = remember(instance.query, instance.options.limit) {
        store.read(instance.query)?.takeUnless { it.failed && it.updated == 0L }?.shown(instance.options.limit)
    }
    val example = snapshot == null && kind != WidgetKind.ACTIONS
    val result = remember(instance, snapshot) { if (example) instance.example() else snapshot }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth.value.toInt(), desiredWidth)
        val views = remember(context, instance, width, result) {
            clubStatsViews(context, result?.stats ?: WidgetStats(instance.club), width, kind.receiver.name,
                height, instance, result)
        }
        AndroidView(modifier = Modifier.size(width.dp, height.dp), factory = { FrameLayout(it).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } }, update = { frame ->
            frame.removeAllViews()
            frame.addView(views.apply(context, frame))
        })
    }
    if (kind != WidgetKind.ACTIONS) {
        Text(stringResource(if (example) R.string.widget_example else R.string.widget_preview_real),
            color = if (example) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
    }
}

// Configuration only. No account data or network requests on chip taps. Build the
// example for the selected club, period and series length, and never cache it.
internal fun WidgetInstance.example(): WidgetResult {
    require(id == AppWidgetManager.INVALID_APPWIDGET_ID)
    val laps = club == Club.PRIMO && query.feed == WidgetFeed.PROFILE
    val times = listOf(35380, 34920, 35006, 34675, 33987, 34500, 34700, 34190,
        34140, 33562, 33721, 33019, 33177, 32854, 32940, 32605)
    val samples = times.takeLast(options.limit).mapIndexed { index, time ->
        val minutes = 15 * index
        val start = java.time.LocalTime.of(15, 0).plusMinutes(minutes.toLong())
        val stamp = if (laps) "#${index + 1}" else "17.05  $start"
        WidgetSample(time, stamp, if (laps) null else (options.limit - index - 1) % 8 + 1)
    }
    val stats = WidgetStats(club, lapTime(times.last()), "16", "2", linked = true, podiums = "6",
        samples = samples, lapSeries = laps)
    val picks = if (club == Club.PRIMO) listOf(WidgetKart("17", null, 32800, 8),
        WidgetKart("11", null, 33045, 6), WidgetKart("3", null, 33200, 9))
    else listOf(WidgetKart("17", -0.85, null, 8), WidgetKart("11", -0.57, null, 6), WidgetKart("3", -0.39, null, 9))
    return WidgetResult(stats, 0, rank = WidgetRank(12, times.last(), 490, 15), karts = picks)
}
