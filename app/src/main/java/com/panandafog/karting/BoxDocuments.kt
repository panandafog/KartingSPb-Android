package com.panandafog.karting

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun OrdersPage(account: BoxAccount, club: BoxClub, close: () -> Unit) {
    var selected by remember(club) { mutableStateOf<ClubBill?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    DetailPage(stringResource(R.string.box_orders), close) {
        RefreshablePage(true, {}) { refresh ->
            val page = LocalPageRefresh.current
            val state by produceState<Load<ClubOrder>>(Load.Loading, club, refresh, attempt) {
                value = page.duringRefresh { read { account.orders(club) } }
            }
            val orders = state
            if (orders is Load.Ready && orders.items.isEmpty()) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                    item { Caption(stringResource(R.string.box_no_orders)) }
                }
            } else Results(orders, rememberLazyListState(), { attempt++ }) { rows ->
                items(rows) { order ->
                    SettingsGroup {
                        order.date?.let { Caption(it) }
                        Text(order.title ?: stringResource(R.string.box_order), style = MaterialTheme.typography.titleMedium)
                        if (order.bills.isEmpty()) Caption(stringResource(R.string.box_no_bills))
                        order.bills.forEach { bill ->
                            OutlinedButton({ selected = bill }, Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.box_bill) + " · " + (bill.number ?: "PDF"))
                            }
                        }
                    }
                }
            }
        }
        selected?.let { bill ->
            DetailPage(stringResource(R.string.box_bill), { selected = null }) {
                DocumentLoad(bill, { ClubDocument(account.receipt(bill), "application/pdf", ".pdf") }) { Receipt(it) }
            }
        }
    }
}

@Composable
internal fun RaceCardsLink(account: BoxAccount, club: BoxClub, race: PersonalRace) {
    var show by remember(club, race) { mutableStateOf(false) }
    val title = stringResource(R.string.box_cards)
    OutlinedButton({ show = true }, Modifier.fillMaxWidth()) { Text(title) }
    if (show) DetailPage(title, { show = false }) {
        DocumentLoad(race, { account.raceCards(club, race) }) { cards ->
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                cards.text?.let { caption ->
                    item {
                        Text(caption)
                        ShareButton(R.string.box_text_share, caption)
                    }
                }
                if (cards.images.isEmpty()) item { Caption(stringResource(R.string.box_no_cards)) }
                items(cards.images) { bytes ->
                    DocumentLoad(bytes, {
                        withContext(Dispatchers.IO) {
                            val card = checkNotNull(ClubDocument.card(bytes))
                            card to card.thumbnail()
                        }
                    }) { (card, bitmap) ->
                        Image(bitmap.asImageBitmap(), stringResource(R.string.box_card),
                            Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height))
                        ShareButton(R.string.box_card_share, cards.text, card)
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> DocumentLoad(key: Any, fetch: suspend () -> T, content: @Composable (T) -> Unit) {
    var retry by remember(key) { mutableIntStateOf(0) }
    val state by produceState<Load<T>>(Load.Loading, key, retry) {
        value = Load.Loading
        value = read { listOf(fetch()) }
    }
    when (val data = state) {
        Load.Loading -> LoadingRows(2)
        Load.Error -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Caption(stringResource(R.string.box_unavailable))
            TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
        }
        is Load.Ready -> content(data.items.single())
    }
}

@Composable
private fun Receipt(document: ClubDocument) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var index by remember(document) { mutableIntStateOf(0) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(document.type)) { uri ->
        if (uri != null) scope.launch {
            val message = try {
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(document.bytes) }
                }
                R.string.box_save_success
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { R.string.box_document_error }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                try {
                    save.launch("Receipt.pdf")
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(context, R.string.box_document_error, Toast.LENGTH_SHORT).show()
                }
            }) { Text(stringResource(R.string.box_save_pdf)) }
            ShareButton(R.string.box_share, file = document)
        }
        key(document, index) {
            DocumentLoad(index, { withContext(Dispatchers.IO) { renderReceipt(context, document.bytes, index) } }) { page ->
                val label = stringResource(R.string.box_page, index + 1, page.count)
                if (page.count > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ index = (index - 1).coerceAtLeast(0) }, enabled = index > 0) {
                        Chevron(direction = ChevronDirection.BACK, description = stringResource(R.string.box_page, index, page.count))
                    }
                    Text(label)
                    IconButton({ index = (index + 1).coerceAtMost(page.count - 1) }, enabled = index < page.count - 1) {
                        Chevron(direction = ChevronDirection.FORWARD, description = stringResource(R.string.box_page, index + 2, page.count))
                    }
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Image(page.image.asImageBitmap(), label, Modifier.fillMaxWidth()
                        .aspectRatio(page.image.width.toFloat() / page.image.height))
                }
            }
        }
    }
}

@Composable
private fun ShareButton(label: Int, caption: String? = null, file: ClubDocument? = null) {
    val context = LocalContext.current
    val title = stringResource(label)
    val scope = rememberCoroutineScope()
    Button({
        scope.launch {
            try {
                val intent = if (file != null) withContext(Dispatchers.IO) { file.shareIntent(context) }
                    else Intent(Intent.ACTION_SEND).setType("text/plain")
                if (caption != null) intent.putExtra(Intent.EXTRA_TEXT, caption)
                context.startActivity(Intent.createChooser(intent, title))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, R.string.box_document_error, Toast.LENGTH_SHORT).show() }
        }
    }) { Text(title) }
}
