package com.panandafog.karting

import android.Manifest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
internal fun BoxScreen(account: BoxAccount, selected: Club, publicProfile: @Composable () -> Unit) {
    val club = account.clubs.first { it.key == selected.key }
    LaunchedEffect(club) {
        if (account.club != club) {
            // A notification can change clubs while the previous account is still loading.
            snapshotFlow { account.busy }.first { !it }
            account.select(club)
        } else if (account.canRestore(club) && account.editor == null) {
            account.connect(club)
        }
    }
    val title = stringResource(R.string.club, stringResource(club.title))
    val prompt = stringResource(R.string.prompt, title)
    val scanner = rememberLauncherForActivityResult(ScanContract()) {
        if (it.contents != null) account.scan(it.contents)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) {
            scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(prompt).setBeepEnabled(false).setBarcodeImageEnabled(false)
                .setOrientationLocked(false).addExtra("SAVE_HISTORY", false))
        } else account.cameraDenied()
    }
    val profile = account.profile
    val pending = account.pending
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(pagePadding()),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (account.club == club) {
                diagnostics()?.Source(Provider.ACTIVITY_BOX)
                diagnostics()?.Account(selected, account.canRestore(club), profile != null, account.license != null)
            }
            if (account.club != club || (account.busy && profile == null)) {
                if (club in account.saved) {
                    LoadingRows(1)
                    LoadingRows(chart = true)
                } else KartingLoader(Modifier.align(Alignment.CenterHorizontally))
            } else if (profile != null) {
                ProfileHeader(
                    name = profile.name, nickname = profile.alias, photo = pilotPhoto(profile.personId),
                    payload = account.license, code = account.code
                )
                var retry by remember { mutableIntStateOf(0) }
                if (account.error != null) CachedNotice { account.connect(club) }
                val history = cachedList(account.historyPages, club, retry) { account.history(club) }
                val period = rememberProfilePeriod(selected, profile.personId)
                val races = (history as? Load.Ready)?.items
                val progress = rememberProfileProgress(selected, races.orEmpty(), period, ::ProgressRun)
                when (val state = history) {
                    Load.Loading -> LoadingRows(chart = true)
                    Load.Error -> TextButton({ retry++ }) { Text(stringResource(R.string.retry_progress)) }
                    is Load.Ready -> {
                        if (state.stale) CachedNotice { retry++ }
                        ProgressCard(progress, profile.races)
                    }
                }
                if (progress.all) BoxStats(profile)
                val book = LocalPilots.current
                val member = book.rows.firstOrNull { it.person == profile.personId }
                    ?: PilotRow(null, profile.personId, profile.name, profile.alias, me = true)
                LaunchedEffect(book, profile.personId) { book.load() }
                member.id?.let { id ->
                    var show by remember(book, id) { mutableStateOf(false) }
                    Entry(stringResource(R.string.archive_profile), null, {}, { Caption(member.name) }) { show = true }
                    if (show) PilotWindow(id) { show = false }
                }
                PilotLinkControls(member)
                SavedFinishesLink(profile.personId)
                BoxRaceHistory(account, club, progress.takeIf { races != null })
                AccountLinks(account, club, profile)
                TextButton(onClick = { account.forget(club); account.select(club) }) { Text(stringResource(R.string.logout)) }
            } else if (account.canRestore(club)) {
                Text(stringResource(account.error ?: R.string.box_error), color = MaterialTheme.colorScheme.error)
                Button(onClick = { account.connect(club) }) { Text(stringResource(R.string.retry)) }
                TextButton(onClick = { account.forget(club); account.select(club) }) { Text(stringResource(R.string.logout)) }
            } else {
                Text(stringResource(R.string.box_sign_in), style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(account.email, account::enterEmail, label = { Text(stringResource(R.string.email)) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, readOnly = account.awaitingCode,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                if (account.awaitingCode || account.hasCode) {
                    OutlinedTextField(account.emailCode, { account.emailCode = it }, singleLine = true,
                        label = { Text(stringResource(R.string.email_code)) }, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation())
                    if (account.usingSavedCode) Caption(stringResource(R.string.box_code_hint))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.remember), Modifier.weight(1f))
                    Switch(account.remember, { account.remember = it })
                }
                Caption(stringResource(if (account.remember) R.string.box_remember_help else R.string.sign_in_temporary))
                if (account.canSignIn) {
                    Button(onClick = { account.connect(club, confirmEmail = true) },
                        modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.login)) }
                }
                if (account.awaitingCode) TextButton(onClick = account::changeEmail) { Text(stringResource(R.string.change_email)) }
                if (account.hasCode && club !in account.saved) {
                    TextButton(onClick = account::forgetCode) { Text(stringResource(R.string.box_forget_code)) }
                }
                HorizontalDivider()
                OutlinedButton(onClick = { account.requestCode(club) }, enabled = account.email.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (account.awaitingCode) R.string.resend else R.string.request_code))
                }
                HorizontalDivider()
                Text(prompt)
                OutlinedButton(onClick = {
                    camera.launch(Manifest.permission.CAMERA)
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.scan, title)) }
                account.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                SignInInfo()
                if (club !in account.saved && !account.awaitingCode) publicProfile()
                if (club in account.saved) {
                    TextButton(onClick = { account.forget(club); account.select(club) }) { Text(stringResource(R.string.logout)) }
                }
            }
        }
    }
    if (pending != null && account.club == club) {
        ConfirmationSheet(club.title, stringResource(R.string.confirm), R.string.login,
            dismiss = account::cancelScan, enabled = !account.busy) {
            account.connect(club, pending)
        }
    }
}
