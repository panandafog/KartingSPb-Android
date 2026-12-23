package com.panandafog.karting

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@Composable
internal fun PrimoScreen(account: PrimoAccount) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(pagePadding()),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val config = account.ranking
            if (account.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            account.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            when {
                config != null -> {
                    PrimoProfile(account, null, config.value("nickname"))
                    OutlinedButton(account::logout, enabled = !account.busy) { Text(stringResource(R.string.logout)) }
                }
                account.saved -> {
                    Button(account::restore, enabled = !account.busy) { Text(stringResource(R.string.retry)) }
                    TextButton(account::logout, enabled = !account.busy) { Text(stringResource(R.string.logout)) }
                }
                else -> PrimoLogin(account)
            }
        }
    }
}

@Composable
private fun PrimoLogin(account: PrimoAccount) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var save by remember { mutableStateOf(true) }
    OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(R.string.primo_login)) }, enabled = !account.busy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(R.string.primo_password)) }, enabled = !account.busy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation())
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(save, { save = it }, enabled = !account.busy)
        Text(stringResource(R.string.remember))
    }
    Button({ account.login(email, password, save) }, Modifier.fillMaxWidth(),
        enabled = !account.busy && email.isNotBlank() && password.isNotEmpty()) { Text(stringResource(R.string.login)) }
}

@Composable
internal fun PrimoProfile(account: PrimoAccount, linked: String?, fallback: String?) {
    var refresh by remember { mutableIntStateOf(0) }
    val scope = account.directory
    var profile by remember(scope, linked) { mutableStateOf(scope?.profilePages?.get(PrimoProfileKey(linked))) }
    var refreshing by remember(scope, linked) { mutableStateOf(true) }
    var card by remember(scope, linked) { mutableStateOf<JSONObject?>(null) }
    var avatar by remember(scope, linked) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(scope, linked) { mutableStateOf(false) }
    var cardFailed by remember(scope, linked) { mutableStateOf(false) }
    var cardAttempt by remember(scope, linked) { mutableIntStateOf(0) }
    LaunchedEffect(scope, linked, refresh) {
        failed = false
        refreshing = true
        try {
            profile = account.profile(linked)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        finally { refreshing = false }
    }
    if (linked == null) LaunchedEffect(scope, cardAttempt) {
        cardFailed = false
        card = optionalPrimo { account.card() }
        cardFailed = card == null
    }
    val url = profile?.value("portrait") ?: card?.value("portrait")
    LaunchedEffect(scope, url) {
        avatar = url?.let { address ->
            scope?.portraits?.get(address) ?: optionalPrimo { account.portrait(address) }?.also { image ->
                if (scope != null && scope === account.directory) scope.portraits[address] = image
            }
        }
    }
    ProfileHeader {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            avatar?.let { photo ->
                var preview by remember(photo) { mutableStateOf(false) }
                val label = stringResource(R.string.primo_photo)
                Image(photo.asImageBitmap(), label, Modifier.size(86.dp).clip(CircleShape).clickable { preview = true },
                    contentScale = ContentScale.Crop)
                if (preview) Dialog(onDismissRequest = { preview = false }) {
                    Image(photo.asImageBitmap(), label, Modifier.fillMaxWidth().clickable { preview = false })
                }
            }
            Column {
                Text(profile?.value("nickname") ?: fallback.orEmpty(), style = MaterialTheme.typography.headlineSmall)
                if (cardFailed) TextButton({ cardAttempt++ }) { Text(stringResource(R.string.primo_retry_card)) }
                card?.value("qrPayload")?.let { qr ->
                    var open by remember { mutableStateOf(false) }
                    Button({ open = true }) { Text(stringResource(R.string.primo_card)) }
                    if (open) LicenseCard(qr, null, null, R.string.primo_card) { open = false }
                }
            }
        }
    }
    if (failed) {
        if (profile != null) CachedNotice { refresh++ } else PrimoRetry { refresh++ }
    } else if (profile == null) LoadingRows(chart = true)
    val data = profile ?: return
    var latest by remember(scope, linked) {
        mutableStateOf(if (linked == null) scope?.historyPage?.get(Unit)?.latest else null)
    }
    var selected by remember(scope, linked) { mutableStateOf<PrimoHeat?>(null) }
    if (linked == null) key(scope) {
        if (!refreshing && !failed && data.positive("historyPageSize") != null) {
            LaunchedEffect(data) {
                optionalPrimo { account.history(data, 1) }?.let { latest = it.latest }
            }
        }
        PrimoProgress(account)
    }
    selected?.let { heat -> PrimoRaceScreen(account, heat) { selected = null } }
    val skill = listOfNotNull(data.value("skill"), data.value("skillPoints")).joinToString(" · ")
    if (skill.isNotBlank()) PrimoStat(R.string.primo_skill, skill)
    PrimoStat(R.string.primo_distance, data.value("distance"))
    PrimoStat(R.string.primo_laps, data.value("lapCount"))
    PrimoStat(R.string.primo_sessions, data.value("sessions"))
    PrimoStat(R.string.primo_races, data.value("races"))
    val laps = remember(data) {
        data.getJSONArray("lastLaps").objects().map {
            val ms = it.getInt("milliseconds")
            Lap(it.getInt("number"), lapTime(ms), null, null, false, ms)
        }
    }
    val best = data.positive("lastBestLap")?.let(::lapTime)
    if (laps.isNotEmpty() || best != null || data.value("lastRank") != null) {
        HorizontalDivider()
        Text(stringResource(R.string.primo_latest), style = MaterialTheme.typography.titleLarge)
        latest?.let { race ->
            Entry(race.name, null, {}, { Caption(listOfNotNull(race.date, race.track).joinToString(" · ")) }) { selected = race }
        }
        PrimoStat(R.string.primo_position, data.value("lastRank"))
        PrimoStat(R.string.best, best)
        if (laps.isNotEmpty()) {
            LapChart(listOf(Driver("", data.value("nickname") ?: fallback.orEmpty(), null, best, laps.size, null, null, laps)))
            var expanded by remember { mutableStateOf(false) }
            TextButton({ expanded = !expanded }) {
                Text(stringResource(R.string.laps, laps.size) + if (expanded) " ▴" else " ▾")
            }
            if (expanded) for (lap in laps) PrimoStat(R.string.lap, lap.time, lap.number)
        }
    }
}

@Composable
private fun PrimoStat(label: Int, value: String?, number: Int? = null) {
    if (value == null) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Caption(listOfNotNull(stringResource(label), number?.toString()).joinToString(" "))
        Text(value)
    }
}
