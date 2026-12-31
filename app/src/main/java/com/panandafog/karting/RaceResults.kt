package com.panandafog.karting

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val leaderLap = Regex("Lap +([0-9]+)", RegexOption.IGNORE_CASE)
private val lapsBehind = Regex("[+]?([0-9]+) +Laps?", RegexOption.IGNORE_CASE)

@Composable
internal fun Driver.resultLabel(): String = when {
    !anonymous -> name
    kart != null -> stringResource(R.string.kart_with_number, kart)
    else -> "–"
}

@Composable
internal fun resultGapLabel(raw: String, hasLapCount: Boolean): String? {
    val gap = raw.trim()
    val lap = leaderLap.matchEntire(gap)?.groupValues?.get(1)
    // Primo puts the leader's current lap in the gap column, one ahead of completed laps.
    if (lap != null) return if (hasLapCount) null else stringResource(R.string.lap) + "\u00a0" + lap
    val behind = lapsBehind.matchEntire(gap)?.groupValues?.get(1)?.toIntOrNull() ?: return raw
    return pluralStringResource(R.plurals.gap_laps, behind, behind).replace(' ', '\u00a0')
}

// Only use classified places. Lap times alone cannot decide a race or break a tie.
internal fun <T> podiumOrder(rows: List<T>, rank: (T) -> String?): List<T> =
    listOf(2, 1, 3).map { place ->
        rows.singleOrNull { rank(it)?.removePrefix("P")?.toIntOrNull() == place } ?: return emptyList()
    }

@Composable
internal fun <T> RacePodium(
    podium: List<T>, colors: PaceColors, name: @Composable (T) -> String, best: (T) -> String?,
    action: (T) -> (() -> Unit)?, avatar: @Composable (T, Modifier) -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        podium.forEachIndexed { index, driver ->
            val place = when (index) { 0 -> 2; 1 -> 1; else -> 3 }
            val medal = requireNotNull(medalColor(place))
            val open = action(driver)
            Column(Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                .then(if (open == null) Modifier else Modifier.clickable(onClick = open))
                .padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                avatar(driver, Modifier.size(if (place == 1) 60.dp else 48.dp)
                    .border(2.dp, medal, CircleShape).padding(4.dp))
                Box(Modifier.fillMaxWidth().padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                    Text(name(driver), style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val time = best(driver)
                Text(time.orEmpty(), Modifier.padding(bottom = 6.dp), color = colors[time],
                    style = MaterialTheme.typography.titleSmall, maxLines = 1)
                val height = when (place) { 1 -> 60.dp; 2 -> 44.dp; else -> 34.dp }
                Box(Modifier.fillMaxWidth().heightIn(min = height)
                    .background(medal.copy(alpha = .24f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center) {
                    Text(place.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

internal enum class RaceAnalysis(val title: Int, val icon: Int) {
    CHARTS(R.string.charts, R.drawable.race_chart),
    PACE(R.string.comparison, R.drawable.race_pace)
}

@Composable
internal fun AnalysisLink(page: RaceAnalysis, open: () -> Unit) {
    Entry(stringResource(page.title), null, {
        Icon(painterResource(page.icon), null, Modifier.padding(end = 12.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }, {}, open = open)
}

@Composable
internal fun PaceList(
    drivers: List<Driver>, mine: (Driver) -> Boolean, avatar: @Composable (Driver, Modifier) -> Unit,
    open: (Driver) -> Unit
) {
    val colors = PaceColors(drivers.mapNotNull { it.pace?.median })
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Caption(stringResource(R.string.comparison_hint)) }
        items(drivers) { driver ->
            val pace = requireNotNull(driver.pace)
            val title = driver.resultLabel() + if (mine(driver)) " · " + stringResource(R.string.you) else ""
            Entry(title, lapTime(pace.median), { avatar(driver, Modifier.padding(end = 12.dp).size(36.dp)) }, {
                // Primo serves each driver separately, with no cross-driver gap.
                val delta = pace.median - requireNotNull(drivers.first().pace).median
                val gap = if (delta > 0) "+" + lapTime(delta) else null
                Caption(listOfNotNull(gap, stringResource(R.string.laps, pace.count)).joinToString(" · "))
            }, tint = colors[pace.median]) { open(driver) }
        }
    }
}

internal fun Driver.profilePerson(owner: String?): String? = person ?: owner?.takeIf { personal }

@Composable
internal fun DriverAvatar(driver: Driver, modifier: Modifier) {
    val person = driver.profilePerson(LocalPilots.current.ownerPerson)
    PublicAvatar(driver.publicId, driver.name, person, modifier)
}

internal fun personalResult(drivers: List<Driver>, person: String?, archive: Long?): Driver? {
    if (drivers.any { it.personal }) return drivers.singleOrNull { it.personal }
    return drivers.singleOrNull {
        when {
            person != null && it.person != null -> person == it.person
            else -> archive != null && archive == it.publicId
        }
    }
}

// A classification can identify the kart even when the lap replay is missing.
internal fun Driver.hasKartDetails(source: Provider): Boolean = when (source) {
    Provider.KART_CENTER -> primoKartNumber(kart) != null || primoKartNumber(bestKart) != null
    Provider.SAMPLE -> false
    else -> kart?.let(::kartKey) != null || bestKart?.let(::kartKey) != null
}

internal fun LazyListScope.driverRows(
    drivers: List<Driver>, personal: Driver? = null, profile: ((Long) -> Unit)? = null,
    primo: PrimoLinks? = null, source: Provider = Provider.ARCHIVE, book: PilotBook? = null, open: (Driver) -> Unit
) {
    val owner = personal ?: book?.let { personalResult(drivers, it.ownerPerson, it.myArchiveId) }
    fun mine(driver: Driver) = driver === owner || primo?.mine(driver) == true
    fun openProfile(driver: Driver): (() -> Unit)? =
        if (profile != null && driver.publicId != null) ({ profile(driver.publicId) }) else primo?.open(driver)
    fun action(driver: Driver): (() -> Unit)? =
        if (!driver.hasKartDetails(source) &&
            driver.laps.isEmpty() && !driver.details.hasData && driver.gap == null && driver.nickname == null &&
            (driver.profilePerson(book?.ownerPerson) == null || driver.publicId != null)) openProfile(driver) else ({ open(driver) })
    val avatar: @Composable (Driver, Modifier) -> Unit = { driver, modifier ->
        if (driver.anonymous) Icon(painterResource(R.drawable.ic_karting), null, modifier,
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (primo != null) primo.Avatar(driver, modifier)
        else DriverAvatar(driver, modifier)
    }
    val bestColors = PaceColors(drivers.mapNotNull { displayedLap(it.best) })
    if (BuildConfig.DEBUG) item { diagnostics()?.Results(LocalPilots.current.club, source, drivers) }
    val podium = podiumOrder(drivers) { it.position }
    if (podium.isNotEmpty()) item {
        RacePodium(podium, bestColors, { it.resultLabel() }, Driver::best, ::action, avatar)
    }
    if (source == Provider.KART_CENTER && drivers.any { it.anonymous && it.laps.isNotEmpty() }) item {
        Caption(stringResource(R.string.primo_anonymous_results))
    }
    raceSummary(drivers)
    val comparison = drivers.filter { it.pace != null }.sortedBy { it.pace?.order }
    val charts = drivers.any(::canChart) || publishedSectors(drivers).isNotEmpty()
    if (charts || comparison.size > 1) item {
        var page by rememberSaveable { mutableStateOf<RaceAnalysis?>(null) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (charts) AnalysisLink(RaceAnalysis.CHARTS) { page = RaceAnalysis.CHARTS }
            if (comparison.size > 1) AnalysisLink(RaceAnalysis.PACE) { page = RaceAnalysis.PACE }
        }
        page?.let { active ->
            DetailPage(stringResource(active.title), { page = null }) {
                when (active) {
                    RaceAnalysis.CHARTS -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                        item { LapChart(drivers) { index, modifier -> avatar(drivers[index], modifier) } }
                    }
                    RaceAnalysis.PACE -> PaceList(comparison, ::mine, avatar) {
                        page = null
                        open(it)
                    }
                }
            }
        }
    }
    items(drivers) { driver ->
        val title = driver.resultLabel() + if (mine(driver)) " · " + stringResource(R.string.you) else ""
        val showProfile = openProfile(driver)
        Entry(title, driver.best, {
            Text(driver.position, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold,
                modifier = Modifier.widthIn(min = 32.dp))
            if (primo != null && !driver.anonymous) primo.Avatar(driver) else avatar(driver, Modifier.padding(end = 12.dp).size(36.dp))
        }, {
            val kart = driver.kart?.takeUnless { driver.anonymous }?.let { stringResource(R.string.kart, it) }
            val count = driver.count?.let { stringResource(R.string.laps, it) }
            Caption(listOfNotNull(kart, count, driver.gap?.let { resultGapLabel(it, count != null) }).joinToString("  ·  "))
            if (primo != null && showProfile != null && driver.laps.isNotEmpty()) {
                TextButton(showProfile) { Text(stringResource(R.string.pilot_profile)) }
            }
        }, tint = bestColors[driver.best], open = action(driver))
    }
    drivers.firstOrNull()?.details?.report?.source?.let { url ->
        item {
            val context = androidx.compose.ui.platform.LocalContext.current
            TextButton({ context.openClubLink(url) }) { Text(stringResource(R.string.report_source)) }
        }
    }
}
