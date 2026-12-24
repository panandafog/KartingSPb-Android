package com.panandafog.karting

import android.app.ActivityManager
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun AppInfo(busy: Boolean) {
    val context = LocalContext.current
    var about by rememberSaveable { mutableStateOf(false) }
    var demo by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    SettingsGroup {
        SettingsLink(R.string.about_app) { about = true }
        PrivacyLink()
        SignInInfo()
        HorizontalDivider()
        TextButton({ confirm = true }, enabled = !busy,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Text(stringResource(R.string.erase_data))
        }
        if (busy) Caption(stringResource(R.string.erase_busy))
    }
    if (about) DetailPage(stringResource(R.string.about_app), { about = false }) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(stringResource(R.string.about_description)) }
            item { SettingsGroup {
                SettingsLink(R.string.sample_race, stringResource(R.string.sample_race_hint)) { demo = true }
            } }
            item { SettingsGroup {
                SettingsLink(R.string.about_repo) {
                    context.openClubLink("https://github.com/panandafog/KartingSPb-Android")
                }
                SettingsLink(R.string.about_issues, stringResource(R.string.about_issues_hint)) {
                    context.openClubLink("https://github.com/panandafog/KartingSPb/issues")
                }
                ContactLink()
            } }
        }
    }
    if (demo) SampleRace { demo = false }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.erase_confirm)) },
        text = { Text(stringResource(if (busy) R.string.erase_busy else R.string.erase_details)) },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                // Let Android stop the process and clear all app stores together.
                val started = try {
                    context.getSystemService(ActivityManager::class.java)?.clearApplicationUserData() == true
                } catch (_: SecurityException) { false }
                if (!started) Toast.makeText(context, R.string.erase_error, Toast.LENGTH_LONG).show()
            }, enabled = !busy, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(R.string.erase_data))
            }
        },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.erase_cancel)) } }
    )
}

@Composable
private fun ContactLink() {
    val context = LocalContext.current
    val email = "panandafog@gmail.com"
    SettingsLink(R.string.privacy_contact, email) { context.openClubLink("mailto:" + email) }
}

@Composable
internal fun PrivacyLink() {
    var show by rememberSaveable { mutableStateOf(false) }
    SettingsLink(R.string.privacy_title) { show = true }
    if (show) DetailPage(stringResource(R.string.privacy_title), { show = false }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { PolicySection(R.string.privacy_clubs, R.string.privacy_clubs_body) }
            item { PolicySection(R.string.privacy_login, R.string.privacy_login_body,
                R.string.privacy_processing, R.string.storage_enabled, R.string.privacy_retention, R.string.primo_remember_help) }
            item { PolicySection(R.string.privacy_local, R.string.privacy_local_body, R.string.storage_files) }
            item { PolicySection(R.string.privacy_live, R.string.privacy_live_body) }
            item { PolicySection(R.string.privacy_external, R.string.privacy_external_body) }
            item { ContactLink() }
        }
    }
}

@Composable
private fun PolicySection(title: Int, vararg paragraphs: Int) {
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            paragraphs.forEach { Text(stringResource(it)) }
        }
    }
}
