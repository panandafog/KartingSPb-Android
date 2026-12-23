package com.panandafog.karting

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val rowPhoto = Modifier.padding(end = 10.dp).size(36.dp)

@Composable
internal fun PrimoAvatar(directory: PrimoDirectory?, id: String?, name: String) {
    PrimoAvatar(directory, id, name, rowPhoto)
}

@Composable
internal fun PrimoAvatar(directory: PrimoDirectory?, id: String?, name: String,
                         modifier: Modifier, open: (() -> Unit)? = null) {
    val bitmap by key(directory, id) {
        produceState<android.graphics.Bitmap?>(null) {
            if (directory != null && id != null) {
                delay(180)
                value = optionalPrimo { directory.thumbnail(id) }
            }
        }
    }
    val shape = modifier.clip(CircleShape)
    val profile = stringResource(R.string.pilot_profile)
    val image = bitmap
    Surface(modifier = if (open != null) shape.clickable(onClickLabel = profile, onClick = open) else shape,
        color = MaterialTheme.colorScheme.surfaceVariant) {
        if (image != null) Image(image.asImageBitmap(), null, contentScale = ContentScale.Crop)
        else Box(contentAlignment = Alignment.Center) { Text(name.take(1).uppercase()) }
    }
}

internal class PrimoLinks(
    val directory: PrimoDirectory,
    val races: Map<Long, Map<String, String>>,
    private val members: MutableMap<String, String>,
    private val select: (String, String) -> Unit,
    private val searchable: Set<String>
) {
    fun mine(driver: Driver) = members[driver.position] == directory.owner
    fun open(driver: Driver): (() -> Unit)? = members[driver.position]?.let { id -> { select(id, driver.name) } }

    @Composable
    fun Resolve(driver: Driver) {
        val rank = driver.position
        if (rank !in searchable || rank in members) return
        LaunchedEffect(directory, driver, members) {
            delay(250)
            val id = optionalPrimo { directory.resolve(driver) } ?: return@LaunchedEffect
            if (id !in members.values) members[rank] = id
        }
    }

    @Composable
    fun Avatar(driver: Driver) {
        Resolve(driver)
        PrimoAvatar(directory, members[driver.position], driver.name, rowPhoto, open(driver))
    }

    @Composable
    fun Avatar(driver: Driver, modifier: Modifier) {
        Resolve(driver)
        PrimoAvatar(directory, members[driver.position], driver.name, modifier)
    }
}

@Composable
internal fun primoArchiveLinks(model: RacesModel, account: PrimoAccount, showAccount: () -> Unit): PrimoLinks? {
    val directory = account.directory ?: return null
    val history = (model.history as? Load.Ready)?.items ?: return null
    val race = model.race
    val drivers = (model.results as? Load.Ready)?.items.orEmpty()
    var races by remember(directory, history) { mutableStateOf<Map<Long, Map<String, String>>?>(null) }
    LaunchedEffect(directory, history) {
        races = optionalPrimo { directory.matches(history) }.orEmpty()
    }
    var selected by remember(directory, race) { mutableStateOf<Pair<String, String>?>(null) }
    val known = race?.let { races?.get(it.id) }
    val unique = remember(drivers) {
        drivers.filter { d -> drivers.count { it.position == d.position } == 1 }
    }
    val members = remember(directory, race, drivers, known) {
        mutableStateMapOf<String, String>().apply {
            if (race != null && known != null) unique.forEach { driver ->
                PrimoRecognition.member(race, known, driver)?.let { put(driver.position, it) }
            }
        }
    }
    // Only search visible rows without a verified classification. The lap screen
    // also requests the selected row when opened before the lookup completes.
    val searchable = remember(unique, races, race) {
        if (races == null || known != null) emptySet() else unique.filter { driver ->
            driver.best != null && driver.position.toIntOrNull() != null &&
                drivers.count { it.name.equals(driver.name, true) } == 1
        }.map { it.position }.toSet()
    }
    selected?.let { (id, name) ->
        DetailPage(name, { selected = null }) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) { PrimoProfile(account, id, name) }
        }
    }
    return PrimoLinks(directory, races.orEmpty(), members, { id, name ->
        if (id == directory.owner) showAccount() else selected = id to name
    }, searchable)
}
