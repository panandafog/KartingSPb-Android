package com.panandafog.karting

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ProtocolSearchTest {
    private val heat = PersonalRace("r1", "Sprint", "01.02.2026  14:30", "36.201", 4, winner = "Рысь", winnerPersonId = "74")
    private val pilot = ProtocolPilot("Лётчик", "52", 3, 32001)
    private val roster = """{"id":"r1","participants":[
        {"id":"a","alias":"Лётчик","personId":52,"score":"32.001","scoreDefault":32001,"position":3},
        {"id":"b","name":"Guest","personId":0},
        {"id":"c","alias":"-","name":"Рысь","personId":"74"}]}"""

    @Test fun archivedIdsAreStrictlyPositiveAndCannotOverflow() {
        check(archivePilotId(" 00052 ") == 52L && archivePilotId("#321") == 321L)
        check(archivePilotId("9223372036854775807") == Long.MAX_VALUE)
        for (text in listOf("", " ", "#", "0", "00", "-4", "+4", "1.5", "1e2", "12 3", "kart2", "9223372036854775808")) {
            check(archivePilotId(text) == null)
        }
    }

    @Test fun exactArchiveQueriesSelectExistingRowsWithoutConfusingMemberIds() {
        val archive = PilotRow(52, null, "Driver")
        val member = PilotRow(null, "52", "Blue")
        val numericName = PilotRow(53, null, "Kart 00052")
        val all = listOf(archive, member, numericName)
        check(Club.PREMIUM.filterPilots(all, " #0052 ") == listOf(archive))
        check(Club.PREMIUM.filterPilots(all, "#53") == listOf(numericName))
        check(Club.PREMIUM.filterPilots(all, "00052") == listOf(archive, numericName))
        check(Club.PREMIUM.filterPilots(all, "52") == all)
        check(Club.PREMIUM.filterPilots(all, "#222").isEmpty())
    }

    @Test fun directLookupMustResolveBeforeLinking() {
        val member = PilotRow(null, "52", "Blue")
        val lookup = PilotRow(35, null, "")
        val choices = PilotChoices()
        check(choices.connect(lookup, member) == null)
        check(choices.connect(lookup.copy(name = "#35"), member) == null)
        check(choices.connect(lookup.copy(name = "Driver"), member) != null)
    }

    @Test fun detailedResultsKeepNonStartersWithoutRestoringRejectedLinks() {
        val search = checkNotNull(pilot.appearance)
        val nonStarter = PilotAppearance("61", null, null, null, null)
        val detail = search.copy(publicId = 33L, kart = "8")
        val roster = listOf(search, nonStarter)
        check(OpenedRoster(emptyList(), emptySet()).withRoster(roster) == roster)
        val opened = OpenedRoster(listOf(detail), setOf("52"))
        check(opened.withRoster(roster) == listOf(detail, nonStarter))
        val unlinked = detail.copy(person = null)
        check(OpenedRoster(listOf(unlinked), setOf("52")).withRoster(roster) == listOf(unlinked, nonStarter))
        val redirected = detail.copy(person = "17")
        val more = roster + search.copy(person = "17")
        check(OpenedRoster(listOf(redirected), setOf("52")).withRoster(more) == listOf(redirected, nonStarter))
    }

    @Test fun historyKeepsNonStartersAndDoesNotDownloadLaps() {
        val entries = protocolRoster(Club.PREMIUM, "r1") { route ->
            check(route == "activity-history.details")
            roster
        }
        check(entries == listOf(pilot, ProtocolPilot("Guest", null), ProtocolPilot("Рысь", "74")))
        check(entries.first().appearance == PilotAppearance("52", null, "32.001", null, 3))
        check(entries[1].appearance == null)
    }

    @Test fun badOrMismatchedHistoryUsesTheSessionOnly() {
        for (bad in listOf(roster.replace("r1", "other"), "broken", """{"participants":[]}""", null)) {
            val actions = mutableListOf<String>()
            val entries = protocolRoster(Club.PULKOVO, "r1") { route ->
                actions += route
                if (actions.size == 1) bad else """[{"id":"a","alias":"Blue","personId":52}]"""
            }
            check(actions == listOf("activity-history.details", "racestatistics.session"))
            check(entries.single() == ProtocolPilot("Blue", "52"))
        }
        check(runCatching { protocolRoster(Club.PULKOVO, "r1") { null } }.exceptionOrNull() is IOException)
    }

    @Test fun deniedOrRateLimitedReadsNeverTryAnAlternateEndpoint() {
        for (failure in listOf(Rejected(403), RateLimited())) {
            var attempts = 0
            val error = runCatching { protocolRoster(Club.REVO, "r1") { attempts++; throw failure } }.exceptionOrNull()
            check(error === failure && attempts == 1)
        }
    }

    @Test fun bothSourcesMatchTheSameQueryEvenWhenOnlyTheRosterKnowsTheDriver() {
        val item = Driver("3", pilot.name, "4", "32.001", 5, null, null, emptyList(), person = pilot.person)
        val saved = LiveFinish("race", "Other", 100, 100, 125, listOf(item))
        val index = ProtocolIndex(listOf(heat), mapOf(heat.id to listOf(pilot, pilot)))
        for (query in listOf("летчик", "ЛЁТ", "52")) {
            check(saved.matches(query) && saved.matchingDrivers(query) == listOf(pilot.name))
            check(index.matches(query).single() == ProtocolMatch(heat, listOf(pilot.name)))
        }
        check(index.matches("02.2026").single().names.isEmpty())
        check(index.matches(" sprint ").single().names.isEmpty())
        check(index.matches("missing").isEmpty())
    }

    @Test fun neverMergeDifferentPeopleOrMakeProfilesForUnknownIds() {
        val rows = listOf(pilot, pilot.copy(person = null), pilot.copy(person = "90"))
        val index = ProtocolIndex(listOf(heat, heat.copy(id = "r2")), mapOf("r1" to rows, "r2" to rows))
        check(index.pilots("Лётчик", emptyList()).map { it.person } == listOf("52", "90"))
        val existing = PilotRow(52, "90", "Other")
        check(index.pilots("Лётчик", listOf(existing)).single().person == "52")
        check(index.pilots("52", listOf(existing)).single().person == "52")
        check(index.pilots("", emptyList()).isEmpty())
        check(index.matches("Лётчик").size == 2)
    }

    @Test fun missingRostersKeepRaceAndWinnerSearchableAndCacheIsReused() = runBlocking {
        val snapshots = mutableListOf<ProtocolIndex>()
        val requested = mutableListOf<String>()
        val races = listOf(heat, heat.copy(id = "r2"), heat.copy(id = "r3"), heat)
        searchProtocols(races, { if (it == "r1") listOf(pilot) else null }, {
            requested += it
            if (it == "r2") throw IOException()
            listOf(pilot)
        }) { snapshots += it }
        check(requested == listOf("r2", "r3"))
        check(snapshots.first().loading && snapshots.first().matches("52").size == 1)
        check(snapshots.first().missingRosters == 0)
        val result = snapshots.last()
        check(result.missingRosters == 1)
        check(!result.loading && result.matches("").size == 3 && result.matches("52").size == 2)
        check(result.matches("рысь").single().race.id == "r2")
        check(result.matches("74").single().race.id == "r2")
    }

    @Test fun longOutagesStopFurtherReadsAndCancellationIsNotSwallowed() = runBlocking {
        val races = (1..20).map { heat.copy(id = it.toString()) }
        var reads = 0
        searchProtocols(races, { null }, { reads++; throw IOException() }) { check(it.races == races) }
        check(reads == 4)
        val result = runCatching {
            searchProtocols(races, { null }, { throw CancellationException() }) { check(it.loading) }
        }
        check(result.exceptionOrNull() is CancellationException)
    }
}
