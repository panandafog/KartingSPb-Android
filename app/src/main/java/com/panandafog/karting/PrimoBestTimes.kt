package com.panandafog.karting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

private val filters = mapOf("track" to R.string.primo_track, "kart" to R.string.primo_category,
    "gender" to R.string.primo_gender, "period" to R.string.primo_period)

internal data class BestTime(val rank: Int, val name: String, val time: String, val kart: String?, val member: String?)

internal class BestPage(data: JSONObject) {
    val rows = data.getJSONArray("rows").objects().map {
        BestTime(it.getInt("rank"), it.getString("name"), it.getString("time"),
            it.value("kart"), it.value("linkedMemberID"))
    }.distinctBy { it.rank }
    val next = data.positive("nextStart")
    val total = data.getInt("total")
    val missing = !data.optBoolean("memberFound", true)
}

@Composable
internal fun PrimoBestTimes(account: PrimoAccount, config: JSONObject, refresh: Int, covered: Boolean) {
    val owner = config.getString("memberID")
    var selection by remember(owner) { mutableStateOf(filters.keys.associateWith { config.getJSONObject(it).getString("selected") }) }
    var name by remember(owner) { mutableStateOf("") }
    var search by remember(owner) { mutableStateOf("") }
    var profile by remember(owner) { mutableStateOf<BestTime?>(null) }
    val focus = LocalFocusManager.current
    val submit = { search = name.trim(); focus.clearFocus() }
    // A changed filter cancels the previous page load and starts from the top.
    val directory = account.directory ?: return
    key(selection, search, owner, directory) {
        val query = selection + ("search" to search)
        var attempt by remember { mutableIntStateOf(0) }
        val first = cachedList(directory.bestTimes, query, refresh to attempt) {
            listOf(BestPage(account.page(JSONObject(query), 1)))
        }
        val page = (first as? Load.Ready)?.items?.singleOrNull()
        val total = page?.total
        val missing = page?.missing == true
        var rows by remember(page) { mutableStateOf(page?.rows.orEmpty()) }
        var next by remember(page) { mutableStateOf(page?.next?.takeIf { it > 1 && rows.isNotEmpty() }) }
        var failed by remember(page) { mutableStateOf(false) }
        LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                filters.forEach { (key, title) ->
                    val options = remember(config) { config.getJSONObject(key).getJSONArray("options").objects() }
                    if (options.size > 1) FilterMenu(title, options, selection.getValue(key)) {
                        selection = selection + (key to it)
                    }
                }
                OutlinedTextField(name, {
                    name = it
                    if (it.isBlank()) search = ""
                }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.primo_search)) },
                    trailingIcon = { TextButton(submit) { Text(stringResource(R.string.primo_find)) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }))
            }
            when (first) {
                Load.Loading -> item { LoadingRows() }
                Load.Error -> item { PrimoRetry { attempt++ } }
                is Load.Ready -> if (first.stale) item { CachedNotice { attempt++ } }
            }
            total?.let { item { Caption(stringResource(R.string.primo_total, it)) } }
            if (missing) item { Text(stringResource(R.string.primo_missing)) }
            items(rows, key = { it.rank }) { row ->
                Entry(row.name, row.time, {
                    Text(row.rank.toString(), Modifier.widthIn(min = 40.dp).padding(end = 8.dp),
                        color = MaterialTheme.colorScheme.primary)
                    PrimoAvatar(account.directory, row.member, row.name)
                }, { row.kart?.let { Caption(it) } }, open = if (row.member != null) ({ profile = row }) else null)
            }
            val start = next
            if (failed) item {
                Text(stringResource(R.string.primo_error))
                TextButton({ failed = false }) { Text(stringResource(R.string.retry)) }
            } else if (start != null && !covered) item(key = "page-$start") {
                LoadingRows(1)
                LaunchedEffect(page, start) {
                    try {
                        val more = BestPage(account.page(JSONObject(query), start))
                        val known = rows.mapTo(mutableSetOf()) { it.rank }
                        val added = more.rows.filterNot { it.rank in known }
                        next = more.next?.takeIf { it > start && added.isNotEmpty() }
                        rows = rows + added
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
                }
            } else if (total == 0 && !missing) item { Caption(stringResource(R.string.empty)) }
        }
    }
    profile?.let { row ->
        AlertDialog(onDismissRequest = { profile = null }, confirmButton = {
            TextButton({ profile = null }) { Text(stringResource(android.R.string.ok)) }
        }, text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) { PrimoProfile(account, row.member, row.name) }
        })
    }
}

@Composable
private fun FilterMenu(title: Int, options: List<JSONObject>, selected: String, choose: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.getString("id") == selected }?.value("label")
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Caption(stringResource(title)) }
        Text(selectedLabel.orEmpty() + " ▾", color = MaterialTheme.colorScheme.primary)
    }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(stringResource(title)) },
        confirmButton = { TextButton({ open = false }) { Text(stringResource(android.R.string.cancel)) } },
        text = {
            LazyColumn {
                for ((group, entries) in options.groupBy { it.value("group") }) {
                    if (group != null) item { Caption(group) }
                    items(entries) { option ->
                        val id = option.getString("id")
                        Row(Modifier.fillMaxWidth().clickable { choose(id); open = false }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(id == selected, onClick = null)
                            Text(option.getString("label"), Modifier.padding(start = 10.dp))
                        }
                    }
                }
            }
        })
}
