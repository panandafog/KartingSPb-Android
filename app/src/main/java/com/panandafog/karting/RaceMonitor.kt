package com.panandafog.karting

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal val LocalMonitor = staticCompositionLocalOf<RaceMonitor> { error("No live monitor") }

internal fun Board.fresh(now: Long) =
    !disconnected && now - received in -2000L..90_000L && (expiresAt == null || now < expiresAt)

internal sealed interface DisplaySelection { val club: Club }

internal fun kartNumber(input: String) = input.trim().removePrefix("#").removePrefix("№").trim()

internal val LiveRow.unnamed get() = when (name.trim()) {
    "", "–", "—", "-" -> true
    else -> false
}

internal data class WaitingKart(override val club: Club, val kart: String) : DisplaySelection {
    fun match(board: Board?, now: Long): DisplayTarget? {
        if (kart.isBlank() || board == null || !board.fresh(now) || board.state == BoxPhase.FINISHED) return null
        val row = board.rows.singleOrNull { it.kart?.trim().equals(kart, ignoreCase = true) } ?: return null
        return DisplayTarget(club, board, row).refreshed(board, now, voice = false)
    }
}

internal data class DisplayTarget(override val club: Club, val initial: Board, val driver: LiveRow,
                                  val primoOwner: PrimoPilot? = null) : DisplaySelection {
    fun sameHeat(board: Board) = initial.sameHeat(board)

    fun resolve(board: Board, allowNameFill: Boolean = false): LiveRow? {
        if (!sameHeat(board)) return null
        val row = if (driver.id.startsWith("kart:")) {
            board.rows.singleOrNull { !driver.kart.isNullOrEmpty() && it.kart == driver.kart }
        } else board.rows.singleOrNull { it.id == driver.id }
        if (row == null || (row.hasLapCount && driver.hasLapCount && row.laps < driver.laps)) return null
        if (driver.person != null && row.person != null && driver.person != row.person) return null
        if (driver.publicId != null && row.publicId != null && driver.publicId != row.publicId) return null
        if (club == Club.PRIMO && driver.kart != row.kart) return null
        if ((driver.id.startsWith("kart:") || club == Club.PRIMO) && row.name != driver.name &&
            !(allowNameFill && driver.unnamed && row.kart == driver.kart)) return null
        return row
    }
}

internal class ClubFeed {
    var board by mutableStateOf<Board?>(null)
    var mine by mutableStateOf<DisplayTarget?>(null)
    var dismissed by mutableStateOf<DisplayTarget?>(null)

    fun offersBanner(now: Long): Boolean {
        val current = board ?: return false
        val row = participant(now) ?: return false
        return dismissed?.resolve(current)?.id != row.id
    }

    fun participant(now: Long): LiveRow? {
        val current = board ?: return null
        if (!current.fresh(now)) return null
        return mine?.resolve(current)
    }
}

internal class RaceMonitor(val feeds: Map<Club, ClubFeed> = Club.entries.associateWith { ClubFeed() }) {
    var display by mutableStateOf<DisplaySelection?>(null)

    fun openDisplay(target: DisplayTarget): Boolean {
        val board = feeds.getValue(target.club).board ?: return false
        if (!board.fresh(System.currentTimeMillis())) return false
        val current = LiveDriverResult(target, target.driver.person).update(board, emptyMap()) ?: return false
        if (target.driver.kart != current.target.driver.kart) return false
        display = current.target
        return true
    }

    fun selectKart(club: Club, input: String) {
        val kart = kartNumber(input).ifEmpty { return }
        val request = WaitingKart(club, kart)
        display = request.match(feeds.getValue(club).board, System.currentTimeMillis()) ?: request
    }

    // Consume this request once. A reused kart number must not follow the next heat.
    suspend fun awaitKart(request: WaitingKart) {
        val target = snapshotFlow { feeds.getValue(request.club).board }
            .mapNotNull { request.match(it, System.currentTimeMillis()) }.first()
        if (display == request) display = target
    }
}

@Composable
internal fun PilotIndexing(books: Map<Club, PilotBook>, refresh: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    for (book in books.values) key(book) {
        if (book.club.usesBox) LaunchedEffect(book) {
            book.historyStore.load()
            book.historyStore.races.collect { book.restoreFinishes(it) }
        }
    }
    if (refresh) LaunchedEffect(books, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            delay(10_000)
            while (isActive) {
                for (book in books.values) {
                    if (book.signedIn && book.club.usesBox) {
                        optionalEvidence { book.refreshIndex(System.currentTimeMillis()) }
                    }
                }
                delay(900_000)
            }
        }
    }
}

@Composable
internal fun MonitorClubs(books: Map<Club, PilotBook>, account: BoxAccount, primo: PrimoPilot?, live: Club?) {
    val monitor = LocalMonitor.current
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    for ((club, book) in books) key(club) {
        val feed = monitor.feeds.getValue(club)
        val identified = if (club == Club.PRIMO) primo != null else book.identified
        if (identified) LaunchedEffect(feed, book, primo) {
            snapshotFlow {
                feed.board?.takeIf { it.state == BoxPhase.FINISHED && feed.mine?.resolve(it) != null }
            }.filterNotNull().collect { WidgetUpdates.finished(context, club, it) }
        }
        if (identified || live == club || monitor.display?.club == club) {
            LaunchedEffect(feed, lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    try {
                        LiveHub.boards(club).collect {
                            feed.board = if (it.disconnected) (feed.board ?: it).copy(disconnected = true) else it
                        }
                    } finally {
                        feed.board = feed.board?.copy(disconnected = true)
                    }
                }
            }
        }
        if (club == Club.PRIMO && primo != null) {
            LaunchedEffect(feed, primo, lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    detectPrimo(feed, primo)
                }
            }
        } else if (club != Club.PRIMO && book.identified) {
            LaunchedEffect(feed, book, book.myArchiveId, lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    try {
                        detect(feed, book, account)
                    } finally { feed.mine = null }
                }
            }
        }
    }
}

private suspend fun <T> optionalEvidence(read: suspend () -> T): T? = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) { null }

// Keep optional lookups off the socket collector. Never transfer evidence between heats.
internal suspend fun detect(feed: ClubFeed, book: PilotBook, account: BoxAccount, waiting: Boolean = false) {
    val club = book.club
    val target = account.signedIn(club)
    val manual = waiting && target != null
    val revision = account.sessionScope(club)
    detectPilot(feed, club, manual,
        owner = if (target == null) null else suspend {
            if (manual) book.ownerPerson ?: account.cachedMember(target)?.personId ?: account.member(target).personId
            else book.ownerId()
        },
        archiveId = { book.myArchiveId },
        previous = { book.previousEngineerId(it) },
        accepts = { person, id -> account.sessionScope(club) === revision && book.acceptsEngineerId(person, id) },
        rankings = { book.liveRankings(it) },
        publicBoards = { PublicTiming.boards(club) })
}

internal suspend fun detectPilot(
    feed: ClubFeed, club: Club, manual: Boolean,
    owner: (suspend () -> String?)?, archiveId: () -> Long?,
    previous: suspend (String) -> Long?, accepts: (String, Long) -> Boolean,
    rankings: suspend (Board) -> List<String>, publicBoards: () -> Flow<Board>
) = coroutineScope {
    var person: String? = null
    var nextOwner = 0L
    var temporary: Long? = null
    var archive: Long? = null
    var publicJob: Job? = null
    var rankingJob: Job? = null
    var heat: String? = null
    var started: Long? = null
    var nextLookup = 0L
    var records = emptyList<String>()
    var secondary: Board? = null
    var evaluated: Board? = null
    var evaluatedPublic: Board? = null
    var evaluatedRecords: List<String>? = null
    while (isActive) {
        val board = feed.board
        val now = System.currentTimeMillis()
        val ready = board != null && board.rows.isNotEmpty() && board.fresh(now) && board.state != BoxPhase.WAITING &&
            (board.state != BoxPhase.SNAPSHOT || board.supportsLapProgress || board.lastPassing != null ||
                (manual && board.canSelectVoice(now)))
        if (owner != null && person == null && (manual || ready) && now >= nextOwner) {
            nextOwner = now + if (manual) 15_000 else 60_000
            val id = optionalEvidence { owner() }
            person = id
            evaluated = null
            if (manual && id != null && archiveId() == null) launch {
                // This child belongs to a single wait, even when the same club is selected again.
                temporary = optionalEvidence { previous(id) }
                engineerEvent { "Wait history match=${temporary != null}" }
            }
        }
        if (board == null || !ready) {
            feed.mine = null
            evaluated = null
            heat = null
            publicJob?.cancel()
            publicJob = null
            rankingJob?.cancel()
            delay(1000)
            continue
        }
        val ownerId = person
        val current = archiveId() ?: temporary?.takeIf { ownerId != null && accepts(ownerId, it) }
        if (heat != board.heatKey || board.phase == null ||
            (started != null && board.actualStart != null && started != board.actualStart)) {
            publicJob?.cancel()
            publicJob = null
            rankingJob?.cancel()
            heat = board.heatKey
            started = null
            nextLookup = 0
            secondary = null
            records = emptyList()
        }
        if (started == null) started = board.actualStart
        if (archive != current) {
            archive = current
            evaluated = null
        }
        val public = secondary?.takeIf { !manual || it.fresh(now) }
        val proof = records
        if (evaluated !== board || evaluatedPublic !== public || evaluatedRecords !== proof) {
            val row = withContext(Dispatchers.Default) {
                PilotLinks.personal(club, board, ownerId, current, public, proof)
            }
            feed.mine = row?.let { DisplayTarget(club, board, it) }
            if (manual) engineerDecision("identity") {
                "Wait identity owner=${ownerId != null} archive=${current != null} public=${public != null} records=${proof.size} matched=${row != null}"
            }
            evaluated = board
            evaluatedPublic = public
            evaluatedRecords = proof
        }
        val needsEvidence = feed.mine == null && board.phase != null && board.raceID != null &&
            board.rows.any { it.best != null && it.person == null }
        if (manual && needsEvidence && current != null && publicJob == null) {
            // Standings can reach the two feeds in either order. Don't wait for the next ranking refresh.
            publicJob = launch {
                while (isActive) {
                    optionalEvidence { publicBoards().collect { ensureActive(); secondary = it } }
                    delay(5_000)
                }
            }
        }
        if (needsEvidence && now >= nextLookup && rankingJob?.isActive != true) {
            nextLookup = now + 60_000
            rankingJob = launch {
                if (!manual && current != null) {
                    val snapshot = optionalEvidence { withTimeoutOrNull(4500) { publicBoards().first() } }
                    ensureActive()
                    secondary = snapshot
                }
                if (ownerId != null && board.started != null && now / 1000 - board.started in -5..7200) {
                    val result = optionalEvidence { rankings(board) }.orEmpty()
                    ensureActive()
                    records = result
                }
            }
        }
        delay(if (manual) 500 else 1500)
    }
}
