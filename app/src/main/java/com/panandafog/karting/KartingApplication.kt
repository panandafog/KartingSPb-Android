package com.panandafog.karting

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.*

internal class KartingApplication : Application(), Diagnostics {
    private val prefs by lazy { getSharedPreferences(if (BuildConfig.DEBUG) "debug" else "release-diagnostics", MODE_PRIVATE) }
    override var available by mutableStateOf(false)
        private set
    override var sources by mutableStateOf(false)
        private set
    override var enabled by mutableStateOf(false)
        private set
    private var loadingStyle by mutableStateOf(LoadingStyle.SHIMMER)
    override var banner by mutableStateOf<Club?>(null)
        private set
    override fun dismiss() { banner = null }
    private val journal by lazy { EngineerJournal(this) }
    private val report = DebugReport(Build.VERSION.SDK_INT)

    override fun onCreate() {
        super.onCreate()
        available = BuildConfig.DEBUG || prefs.getBoolean("unlocked", false)
        if (!available) return
        sources = prefs.getBoolean("sources", false)
        enabled = prefs.getBoolean("enabled", false)
        loadingStyle = LoadingStyle.entries.firstOrNull { it.name == prefs.getString("loadingStyle", null) }
            ?: if (prefs.getBoolean("spinner", false)) LoadingStyle.SYSTEM else LoadingStyle.SHIMMER
        if (enabled) EngineerLog.sink = journal
    }

    override fun unlock() {
        if (available) return
        available = true
        prefs.edit { putBoolean("unlocked", true) }
        Toast.makeText(this, R.string.debug_unlocked, Toast.LENGTH_SHORT).show()
    }

    private fun setTools(value: Boolean) {
        if (!available) return
        enabled = value
        EngineerLog.sink = if (value) journal else null
        if (!value) {
            dismiss()
            RaceAssistant.stopDiagnostics()
        }
        prefs.edit { putBoolean("enabled", value) }
    }

    private fun hide() {
        if (BuildConfig.DEBUG) return
        setTools(false)
        sources = false
        loadingStyle = LoadingStyle.SHIMMER
        available = false
        journal.clear()
        prefs.edit { clear() }
    }

    @Composable
    override fun Settings(club: Club, close: () -> Unit) {
        if (!available) return
        SettingsGroup(R.string.debug_title) {
            Toggle(R.string.debug_sources, sources) {
                sources = it
                prefs.edit { putBoolean("sources", it) }
            }
            Toggle(R.string.debug_toggle, enabled, ::setTools)
            if (!BuildConfig.DEBUG) {
                TextButton(onClick = ::hide) { Text(stringResource(R.string.debug_hide)) }
                Caption(stringResource(R.string.debug_log_notice))
            }
            if (enabled) {
                Caption(stringResource(R.string.debug_help))
                Text(stringResource(R.string.debug_loading), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LoadingStyle.entries.forEach { style ->
                        FilterChip(loadingStyle == style, {
                            loadingStyle = style
                            prefs.edit { putString("loadingStyle", style.name) }
                        }, { Text(stringResource(style.label)) })
                    }
                }
                Loading(1, false, Modifier.fillMaxWidth().height(76.dp))
                SettingsLink(R.string.debug_banner, stringResource(club.title)) {
                    banner = club
                    close()
                }
                EngineerTools(club)
                if (club.usesBox) key(club) { Catalogue(club) }
            }
        }
    }

    @Composable
    override fun Loading(count: Int, chart: Boolean, modifier: Modifier) {
        when (loadingStyle) {
            LoadingStyle.SHIMMER -> LoadingSkeleton(count, chart, modifier)
            LoadingStyle.PULSE -> LoadingSkeleton(count, chart, modifier, pulse = true)
            LoadingStyle.TRACK, LoadingStyle.SYSTEM -> Box(modifier, contentAlignment = androidx.compose.ui.Alignment.Center) {
                if (loadingStyle == LoadingStyle.TRACK) TrackIndicator() else CircularProgressIndicator()
            }
        }
    }

    @Composable
    override fun EngineerTools(club: Club) {
        if (enabled) EngineerDiagnostics(club, journal) { build -> Copy(build) }
    }

    @Composable
    private fun Catalogue(club: Club) {
        var result by remember { mutableStateOf<String?>(null) }
        var loading by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        TextButton(onClick = {
            loading = true
            result = null
            scope.launch {
                try {
                    result = withContext(Dispatchers.IO) {
                        val api = ActivityBox(this@KartingApplication)
                        val venue = api.clubs.single { it.key == club.key }
                        report.catalogue(club, api.guestCatalogue(venue))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    result = report.catalogue(club, null)
                } finally {
                    loading = false
                }
            }
        }, enabled = !loading) { Text(stringResource(R.string.debug_catalogue)) }
        Caption(stringResource(R.string.debug_catalogue_help))
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        result?.let { text ->
            Caption(text)
            Copy { text }
        }
    }

    @Composable
    private fun Copy(build: () -> String) {
        val label = stringResource(R.string.debug_copy)
        TextButton({
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, build()))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.debug_copied, Toast.LENGTH_SHORT).show()
        }) { Text(label) }
    }

    @Composable
    override fun Source(source: Provider) {
        if (!sources) return
        val title = when (source) {
            Provider.ARCHIVE -> stringResource(R.string.public_archive)
            Provider.ACTIVITY_BOX -> "Activity Box"
            Provider.APEX -> "Apex Timing"
            Provider.PRIMO_MOBILE -> "app.primokarting.ru"
            Provider.PRIMO_COMBINED -> "Apex Timing + app.primokarting.ru"
            Provider.KART_CHRONO -> "Kart Chrono"
            Provider.KART_CENTER -> "Kart-Center"
            Provider.APEX_AND_CENTER -> "Apex Timing + Kart-Center"
            Provider.ARCHIVE_AND_BOX -> stringResource(R.string.public_archive) + " + Activity Box"
            Provider.SAVED_LIVE -> stringResource(R.string.debug_saved)
            Provider.SAMPLE -> stringResource(R.string.sample_race)
        }
        Box(Modifier.padding(horizontal = 12.dp)) { Caption(stringResource(R.string.debug_source, title)) }
    }

    @Composable
    override fun Account(club: Club, signedIn: Boolean, loaded: Boolean, license: Boolean?) {
        if (enabled) Copy { report.account(club, signedIn, loaded, license) }
    }

    @Composable
    override fun PrimoCabinet(account: PrimoAccount) {
        if (enabled) PrimoDebugCabinet(account) { build -> Copy(build) }
    }

    @Composable
    override fun Pilot(row: PilotRow) {
        val book = LocalPilots.current
        Source(when {
            row.id == null -> Provider.ACTIVITY_BOX
            row.person == null -> Provider.ARCHIVE
            else -> Provider.ARCHIVE_AND_BOX
        })
        if (enabled) Copy { report.pilot(book.club, row, book.rows) }
    }

    @Composable
    override fun DriverCheck(race: PersonalRace, driver: Driver) {
        if (enabled) {
            val book = LocalPilots.current
            if (book.signedIn) key(book, race.id, driver.position) {
                DriverCheckPage(book, race, driver) { build -> Copy(build) }
            }
        }
    }

    @Composable
    override fun Results(club: Club, source: Provider, drivers: List<Driver>) {
        if (sources || enabled) Column {
            Source(source)
            if (enabled) Copy { report.results(club, source, drivers) }
        }
    }

    @Composable
    override fun Live(club: Club, board: Board?, display: Boolean) {
        if (!display && board != null) Source(liveSource(club, board))
        if (!enabled) return
        val feed = LocalMonitor.current.feeds.getValue(club)
        Copy {
            val now = System.currentTimeMillis()
            report.live(club, board, now, display, feed.participant(now) != null)
        }
        if (!display && board != null) VoicePreview(club, board)
    }
}
