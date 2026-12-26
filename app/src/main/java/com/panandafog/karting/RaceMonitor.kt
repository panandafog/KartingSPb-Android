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

internal data class DisplayTarget(val club: Club, val initial: Board, val driver: LiveRow, val primoOwner: PrimoPilot? = null) {
    fun sameHeat(board: Board): Boolean {
        if (initial.raceID != board.raceID || (initial.phase == null) != (board.phase == null)) return false
        if (initial.phase != null && initial.actualStart != null && board.actualStart != null &&
            initial.actualStart != board.actualStart) return false
        if (board.raceID == null && (initial.title != board.title || initial.started != board.started)) return false
        if (initial.state == BoxPhase.FINISHED && board.state != BoxPhase.FINISHED) return false
        return true
    }

    fun resolve(board: Board): LiveRow? {
        if (!sameHeat(board)) return null
        val row = if (driver.id.startsWith("kart:")) {
            board.rows.singleOrNull { !driver.kart.isNullOrEmpty() && it.kart == driver.kart }
        } else board.rows.singleOrNull { it.id == driver.id }
        if (row == null || (row.hasLapCount && driver.hasLapCount && row.laps < driver.laps)) return null
        if (driver.person != null && row.person != null && driver.person != row.person) return null
        if (driver.id.startsWith("kart:") && row.name != driver.name) return null
        if (club == Club.PRIMO && (driver.name != row.name || driver.kart != row.kart)) return null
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
    var display by mutableStateOf<DisplayTarget?>(null)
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
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    for ((club, book) in books) key(club) {
        val feed = monitor.feeds.getValue(club)
        val identified = if (club == Club.PRIMO) primo != null else book.identified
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
internal suspend fun detect(feed: ClubFeed, book: PilotBook, account: BoxAccount) {
    val club = book.club
    val target = account.signedIn(club)
    var person: String? = null
    var nextOwner = 0L
    var heat: String? = null
    var started: Long? = null
    var nextLookup = 0L
    var records = emptyList<String>()
    var secondary: Board? = null
    var evaluated: Board? = null
    while (currentCoroutineContext().isActive) {
        val board = feed.board
        val now = System.currentTimeMillis()
        if (board == null || board.rows.isEmpty() || !board.fresh(now) ||
            board.state == BoxPhase.WAITING || (board.state == BoxPhase.SNAPSHOT && board.lastPassing == null)) {
            feed.mine = null
            evaluated = null
            heat = null
            delay(1000)
            continue
        }
        if (heat != board.raceID || board.phase == null ||
            (started != null && board.actualStart != null && started != board.actualStart)) {
            heat = board.raceID
            started = null
            nextLookup = 0
            secondary = null
            records = emptyList()
        }
        if (started == null) started = board.actualStart
        if (target != null && person == null && now >= nextOwner) {
            nextOwner = now + 60_000
            person = optionalEvidence { book.ownerId() }
            evaluated = null
        }
        val archive = book.myArchiveId
        if (evaluated !== board) {
            val row = withContext(Dispatchers.Default) {
                PilotLinks.personal(club, board, person, archive, secondary, records)
            }
            feed.mine = row?.let { DisplayTarget(club, board, it) }
            evaluated = board
        }
        if (feed.mine == null && board.phase != null && board.raceID != null && now >= nextLookup &&
            board.rows.any { it.best != null && it.person == null }) {
            nextLookup = now + 60_000
            evaluated = null
            if (archive != null) {
                secondary = optionalEvidence { withTimeoutOrNull(4500) { PublicTiming.boards(club).first() } }
            }
            if (target != null && person != null && board.started != null && now / 1000 - board.started in -5..7200) {
                records = optionalEvidence { book.liveRankings(board) }.orEmpty()
            }
        }
        delay(1500)
    }
}
