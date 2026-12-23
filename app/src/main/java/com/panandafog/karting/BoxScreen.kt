package com.panandafog.karting

import android.Manifest
import android.graphics.Bitmap
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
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
        } else if (account.profile != null && account.editor == null) account.connect(club)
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
            if (account.club != club || (account.busy && profile == null)) {
                if (club in account.saved) {
                    LoadingRows(1)
                    LoadingRows(chart = true)
                } else KartingLoader(Modifier.align(Alignment.CenterHorizontally))
            } else if (profile != null) {
                ProfileHeader {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PilotAvatar(PilotRow(null, profile.personId, profile.name), large = true)
                        Column {
                            Text(profile.name, style = MaterialTheme.typography.headlineSmall)
                            profile.alias?.let { Text(it) }
                        }
                    }
                    val license = account.license
                    val code = account.code
                    if (license != null) {
                        var visible by remember { mutableStateOf(false) }
                        Button(onClick = { visible = true }, modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.license)) }
                        if (visible) LicenseCard(license, code, account.transfer) { visible = false }
                    }
                }
                var retry by remember { mutableIntStateOf(0) }
                if (account.error != null) CachedNotice { account.connect(club) }
                val history = cachedList(account.historyPages, club, retry) { account.history(club) }
                when (val state = history) {
                    Load.Loading -> LoadingRows(chart = true)
                    Load.Error -> TextButton({ retry++ }) { Text(stringResource(R.string.retry_progress)) }
                    is Load.Ready -> {
                        if (state.stale) CachedNotice { retry++ }
                        ProgressCard(selected, remember(state.items) { state.items.map(::ProgressRun) }, profile.races)
                    }
                }
                BoxStats(profile)
                AccountLinks(account, club, profile)
                TextButton(onClick = { account.forget(club); account.select(club) }) { Text(stringResource(R.string.logout)) }
            } else {
                Text(stringResource(R.string.box_sign_in), style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(account.email, { account.email = it }, label = { Text(stringResource(R.string.email)) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, readOnly = account.awaitingCode,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                if (account.awaitingCode) {
                    OutlinedTextField(account.emailCode, { account.emailCode = it }, singleLine = true,
                        label = { Text(stringResource(R.string.email_code)) }, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation())
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.remember), Modifier.weight(1f))
                    Switch(account.remember, { account.remember = it })
                }
                if (account.awaitingCode) {
                    Button(onClick = { account.connect(club, confirmEmail = true) }, enabled = account.emailCode.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.login)) }
                    TextButton(onClick = account::changeEmail) { Text(stringResource(R.string.change_email)) }
                }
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
                if (club !in account.saved && !account.awaitingCode) publicProfile()
                if (club in account.saved) {
                    TextButton(onClick = { account.connect(club) }) { Text(stringResource(R.string.retry)) }
                    TextButton(onClick = { account.forget(club); account.select(club) }) { Text(stringResource(R.string.logout)) }
                }
            }
        }
    }
    if (pending != null && account.club == club) {
        AlertDialog(onDismissRequest = account::cancelScan, title = { Text(stringResource(club.title)) },
            text = { Text(stringResource(R.string.confirm)) },
            confirmButton = { TextButton(onClick = { account.connect(club, pending) }) { Text(stringResource(R.string.login)) } },
            dismissButton = { TextButton(onClick = account::cancelScan) { Text(stringResource(android.R.string.cancel)) } })
    }
}

@Composable
internal fun LicenseCard(license: String, code: String?, transferPayload: String?, titleId: Int = R.string.license,
                         dismiss: () -> Unit) {
    var transfer by remember { mutableStateOf(false) }
    val content = if (transfer && transferPayload != null) transferPayload else license
    val image by key(content) {
        produceState<Result<Bitmap>?>(null) {
            value = withContext(Dispatchers.Default) { runCatching { licenseBitmap(content) } }
        }
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Card {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val title = stringResource(if (transfer) R.string.transfer else titleId)
                Text(title)
                Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                    val result = image
                    when {
                        result == null -> KartingLoader()
                        result.isSuccess -> Image(result.getOrThrow().asImageBitmap(), title, Modifier.fillMaxSize())
                        else -> Text(stringResource(R.string.qr_render_failed))
                    }
                }
                if (code != null) Text(code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleLarge)
                if (transferPayload != null) {
                    TextButton(onClick = { transfer = !transfer }) {
                        Text(stringResource(if (transfer) R.string.license else R.string.transfer))
                    }
                }
                TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) }
            }
        }
    }
}

internal fun licenseBitmap(content: String): Bitmap {
    require(content.isNotBlank() && content.length <= 4096)
    val size = 600
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) 0xff000000.toInt() else -1 }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}
