package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun BoxStats(profile: BoxProfile) {
    val facts = listOfNotNull(
        profile.races?.let { R.string.box_races to it.toString() },
        profile.best?.let { R.string.best to it },
        profile.first?.let { R.string.box_wins to it.toString() },
        profile.second?.let { R.string.box_seconds to it.toString() },
        profile.third?.let { R.string.box_thirds to it.toString() },
        profile.since?.let { R.string.box_since to it },
        profile.latest?.let { R.string.box_latest to it }
    )
    if (facts.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((label, value) in facts) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(value, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
internal fun AccountLinks(account: BoxAccount, club: BoxClub, profile: BoxProfile) {
    var membership by rememberSaveable(club.key, profile.personId) { mutableStateOf(false) }
    var inbox by rememberSaveable(club.key, profile.personId) { mutableStateOf(false) }
    var orders by rememberSaveable(club.key, profile.personId) { mutableStateOf(false) }
    OutlinedButton({ membership = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.box_membership)) }
    OutlinedButton({ inbox = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.box_inbox)) }
    OutlinedButton({ orders = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.box_orders)) }
    if (orders) OrdersPage(account, club) { orders = false }
    if (profile.editable) {
        OutlinedButton(account::editProfile, Modifier.fillMaxWidth()) { Text(stringResource(R.string.box_edit)) }
    }
    account.editor?.let { ProfileEditor(account, club, profile, it) }
    if (membership) DetailPage(stringResource(R.string.box_membership), { membership = false }) {
        var attempt by remember { mutableIntStateOf(0) }
        val state by produceState<Load<Boolean>>(Load.Loading, club, attempt) {
            value = Load.Loading
            value = read { listOf(account.membership(club)) }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                when (val status = state) {
                    Load.Loading -> LoadingRows(1)
                    Load.Error -> RetryRow { attempt++ }
                    is Load.Ready -> Text(stringResource(if (status.items.single()) R.string.box_active else R.string.box_inactive),
                        style = MaterialTheme.typography.titleMedium)
                }
            }
            items(profile.memberships) { entry ->
                ListItem(supportingContent = entry.expires?.let { date -> { Text(stringResource(R.string.box_until, date)) } }) {
                    Text(entry.name ?: stringResource(R.string.box_membership))
                }
            }
        }
    }
    if (inbox) DetailPage(stringResource(R.string.box_inbox), { inbox = false }) {
        var attempt by remember { mutableIntStateOf(0) }
        val state by produceState<Load<InboxMessage>>(Load.Loading, club, attempt) {
            value = Load.Loading
            value = read { account.messages(club) }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val messages = state) {
                Load.Loading -> item { LoadingRows(3) }
                Load.Error -> item { RetryRow { attempt++ } }
                is Load.Ready -> {
                    if (messages.items.isEmpty()) item { Caption(stringResource(R.string.box_no_mail)) }
                    items(messages.items) { message ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                val meta = listOfNotNull(message.date,
                                    if (message.unread) stringResource(R.string.box_unread) else null)
                                if (meta.isNotEmpty()) Caption(meta.joinToString(" · "))
                                message.title?.let { Text(it, style = MaterialTheme.typography.titleMedium,
                                    fontWeight = if (message.unread) FontWeight.Bold else FontWeight.Medium) }
                                message.text?.let { Text(it) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RetryRow(message: Int = R.string.box_unavailable, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Caption(stringResource(message))
        TextButton(retry) { Text(stringResource(R.string.retry)) }
    }
}
