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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

@Composable
internal fun PrimoScreen(account: PrimoAccount) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(pagePadding()),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val config = account.ranking
            if (config == null) diagnostics()?.Account(Club.PRIMO, false, false, license = null)
            if (account.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            account.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            when {
                config != null -> {
                    PrimoProfile(account, null, config.value("nickname"))
                    diagnostics()?.PrimoCabinet(account)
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
    Caption(stringResource(if (save) R.string.primo_remember_help else R.string.sign_in_temporary))
    SignInInfo()
}

@Composable
internal fun PrimoPilotPage(account: PrimoAccount, id: String, name: String, close: () -> Unit) {
    DetailPage(stringResource(R.string.pilot_profile), close) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimoProfile(account, id, name)
        }
    }
}

// A preview is never a substitute for the QR issued when opening the card.
internal class PrimoCardState {
    var payload by mutableStateOf<String?>(null)
        private set
    var portrait by mutableStateOf<String?>(null)
        private set
    var request by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(true)
        private set
    var expanded by mutableStateOf(false)
        private set
    val failed get() = !loading && payload == null

    fun open() {
        refresh()
        expanded = true
    }

    fun close() { expanded = false }

    fun refresh() {
        payload = null
        loading = true
        request++
    }

    suspend fun load(fetch: suspend () -> JSONObject) {
        if (!loading) return
        val current = request
        val result = optionalPrimo { fetch() }
        currentCoroutineContext().ensureActive()
        if (current != request) return
        if (result != null) portrait = result.value("portrait")
        payload = result?.value("qrPayload")
        loading = false
    }
}

@Composable
private fun PrimoProfile(account: PrimoAccount, linked: String?, fallback: String?) {
    var refresh by remember { mutableIntStateOf(0) }
    val scope = account.directory
    var profile by remember(scope, linked) { mutableStateOf(scope?.profilePages?.get(PrimoProfileKey(linked))) }
    var refreshing by remember(scope, linked) { mutableStateOf(true) }
    val card = remember(scope, linked) { PrimoCardState() }
    var avatar by remember(scope, linked) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(scope, linked) { mutableStateOf(false) }
    LaunchedEffect(scope, linked, refresh) {
        failed = false
        refreshing = true
        try {
            profile = account.profile(linked)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        finally { refreshing = false }
    }
    if (linked == null) LaunchedEffect(card, card.request) {
        card.load { account.card() }
    }
    val url = profile?.value("portrait") ?: card.portrait
    LaunchedEffect(scope, url) {
        avatar = url?.let { address ->
            scope?.portraits?.get(address) ?: optionalPrimo { account.portrait(address) }?.also { image ->
                if (scope != null && scope === account.directory) scope.portraits[address] = image
            }
        }
    }
    diagnostics()?.Source(Provider.APEX)
    if (linked == null) diagnostics()?.Account(Club.PRIMO, account.ranking != null, profile != null,
        card.payload != null)
    val name = profile?.value("nickname") ?: fallback.orEmpty()
    ProfileHeader(
        name = name, photo = avatar, payload = card.payload, titleId = R.string.primo_card,
        waiting = linked == null && card.loading, onOpenCode = card::open
    )
    if (card.expanded) {
        val image = card.payload?.let { rememberQR(it) }
        LicenseCard(stringResource(R.string.primo_card), name, null, avatar, image, null,
            retry = if (card.failed || image?.isFailure == true) card::refresh else null, close = card::close)
    } else if (card.failed) {
        TextButton(card::refresh) { Text(stringResource(R.string.primo_retry_card)) }
    }
    var allRaces by remember(scope, linked) { mutableStateOf(false) }
    if (allRaces) PrimoMyRaces(account) { allRaces = false }
    if (failed) {
        if (linked == null && profile == null) MyRacesLink { allRaces = true }
        if (profile != null) CachedNotice { refresh++ } else PrimoRetry { refresh++ }
    } else if (profile == null) LoadingRows(chart = true)
    val data = profile ?: return
    var history by remember(scope, linked) {
        mutableStateOf(if (linked == null) scope?.historyPage?.get(Unit) else null)
    }
    var selected by remember(scope, linked) { mutableStateOf<PrimoHeat?>(null) }
    if (linked == null) key(scope) {
        if (!refreshing && !failed && data.positive("historyPageSize") != null) {
            LaunchedEffect(data) {
                optionalPrimo { account.history(data, 1) }?.let { history = it }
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
    if (linked == null) {
        MyRacesSection(history?.races, PrimoHeat::best, { allRaces = true }) { race, colors ->
            PrimoRaceRow(race, colors) { selected = race }
        }
    }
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
        history?.latest?.let { race ->
            Entry(race.name, null, {}, { Caption(listOfNotNull(race.date, race.track).joinToString(" · ")) }) { selected = race }
        }
        PrimoStat(R.string.primo_position, data.value("lastRank"))
        PrimoStat(R.string.best, best)
        if (laps.isNotEmpty()) {
            LapChart(listOf(Driver("", name, null, best, laps.size, null, null, laps))) { _, modifier ->
                val image = avatar
                if (image != null) Image(image.asImageBitmap(), null, modifier.clip(CircleShape), contentScale = ContentScale.Crop)
                else PrimoAvatar(null, null, name, modifier)
            }
            var expanded by remember { mutableStateOf(false) }
            TextButton({ expanded = !expanded }) {
                DisclosureLabel(stringResource(R.string.laps, laps.size), expanded)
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
