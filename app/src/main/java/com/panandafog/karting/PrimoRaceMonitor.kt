package com.panandafog.karting

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*

// A new object for each sign-in. No password, cookies or Activity references enter the service.
internal class PrimoPilot(val member: String, val nickname: String)

private data class Candidate(val heat: String, val id: String, val name: String, val kart: String?)

private fun Board.eligible() = fresh(System.currentTimeMillis()) && !raceID.isNullOrBlank() &&
    rows.isNotEmpty() && state != BoxPhase.WAITING && state != BoxPhase.STOPPED

internal suspend fun detectPrimo(
    feed: ClubFeed, pilot: PrimoPilot,
    boards: Flow<Board?> = snapshotFlow { feed.board },
    lookup: suspend (PrimoLiveTarget) -> String? = { it.lookupMember() }
) {
    try {
        boards
            // Position, lap and clock updates must not restart a pending member lookup.
            .distinctUntilChangedBy { board ->
                if (board == null || !board.eligible()) null
                else board.raceID to board.rows.associate { it.id to (it.name to it.kart) }
            }
            .map { board ->
                board?.takeIf { it.eligible() }?.let {
                    val row = PilotLinks.primo(it, pilot) ?: return@let null
                    Candidate(requireNotNull(it.raceID), row.id, row.name, row.kart)
                }
            }
            .distinctUntilChanged()
            .collectLatest { candidate ->
                feed.mine = null
                if (EngineerLog.sink != null && RaceAssistant.active?.let { it.owner === pilot && it.waiting } == true) {
                    engineerDecision("primo") { "Primo wait candidate=${candidate != null}" }
                }
                if (candidate == null) return@collectLatest
                while (true) {
                    val board = feed.board ?: return@collectLatest
                    if (board.raceID != candidate.heat || !board.eligible()) return@collectLatest
                    val row = board.rows.singleOrNull { it.id == candidate.id && it.name == candidate.name && it.kart == candidate.kart }
                        ?: return@collectLatest
                    val target = PrimoLiveTarget(board, row)
                    val published = optionalPrimo { lookup(target) }
                    val latest = feed.board ?: return@collectLatest
                    if (!latest.eligible() || target.current(latest) == null) return@collectLatest
                    if (published != null) {
                        val match = PilotLinks.primo(latest, pilot, target, published)
                        if (EngineerLog.sink != null && RaceAssistant.active?.let { it.owner === pilot && it.waiting } == true) {
                            engineerDecision("primo-lookup") { "Primo verification matched=${match != null}" }
                        }
                        if (match == null) return@collectLatest
                        feed.mine = DisplayTarget(Club.PRIMO, latest, match, pilot)
                        return@collectLatest
                    }
                    if (EngineerLog.sink != null && RaceAssistant.active?.let { it.owner === pilot && it.waiting } == true) {
                        engineerDecision("primo-lookup") { "Primo verification unavailable retry=45s" }
                    }
                    delay(45_000)
                }
            }
    } finally {
        if (feed.mine?.primoOwner === pilot) feed.mine = null
    }
}
