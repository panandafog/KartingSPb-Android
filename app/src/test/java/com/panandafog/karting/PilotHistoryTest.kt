package com.panandafog.karting

import org.json.JSONObject
import org.junit.Test
import java.time.LocalDateTime

class PilotHistoryTest {
    private val pilot = PilotRow(21, "63000000000000033", "Driver")
    private val start = LocalDateTime.of(2026, 11, 24, 21, 22)
    private val time = start.atZone(ProgressRun.moscow).toEpochSecond()
    private val race = PersonalRace("99", "Final", "24.11", "35.100", 6, start, "Driver", pilot.person)
    private val heat = PilotHeat(5, "Final", "24.11", "7", "30.011", time + 25)

    @Test fun onlyPersonalRowsCanUseTheSignedInAccountForPhotoAndProfile() {
        val row = Driver("1", pilot.name, "1", null, null, null, null, emptyList())
        check(row.profilePerson(pilot.person) == null)
        check(row.copy(personal = true).profilePerson(pilot.person) == pilot.person)
        check(row.copy(personal = true).profilePerson(null) == null)
        check(row.copy(person = "234", personal = true).profilePerson(pilot.person) == "234")
    }

    @Test fun noOwnerDataLeaksToWinnersOrNamesakes() {
        val win = pilotHistory(pilot, emptyList(), listOf(race), emptyMap(), emptyList()).single()
        check(win.position == 1 && win.best == null && win.box == race)
        check(win.sharedLabel(pilot) == R.string.pilot_winner_race)
        check(win.sharedLabel(pilot.copy(me = true)) == null)
        check(win.copy(box = race.copy(winnerPersonId = "234")).sharedLabel(pilot) == R.string.pilot_common_race)
        check(pilotHistory(pilot.copy(person = "234"), emptyList(), listOf(race), emptyMap(), emptyList()).isEmpty())
        val result = pilotHistory(pilot.copy(me = true), emptyList(),
            listOf(race.copy(winnerPersonId = "234")), emptyMap(), emptyList()).single()
        check(result.position == 6 && result.best == "35.100")
    }

    @Test fun mergeUniqueStartsButNeverCollapseAmbiguousSlots() {
        val finish = PilotResult(finish = 7, title = "Final", date = "24.11", timestamp = time,
            best = "30.200", kart = "8", position = 1)
        val combined = pilotHistory(pilot, listOf(heat), listOf(race), emptyMap(), listOf(finish)).single()
        check(combined.archive == heat && combined.finish == 7L && combined.box == race)
        check(combined.best == "30.011" && combined.kart == "7" && combined.position == 1)
        val ambiguous = pilotHistory(pilot, listOf(heat, heat.copy(id = 6)), listOf(race), emptyMap(), emptyList())
        check(ambiguous.size == 3 && ambiguous.map { it.key }.distinct().size == 3)
    }

    @Test fun sharedRaceOpensTheOwnersResultAndRetainsTheArchiveRoute() {
        val club = BoxClub("premium", 0, JSONObject().put("venue", "fixture"))
        val merged = pilotHistory(pilot, listOf(heat), listOf(race), emptyMap(), emptyList()).single()
        val route = merged.route(club) as PilotRaceRoute.Personal
        check(route.club == club && route.archive == heat)
        check(merged.position == 1 && merged.best == "30.011")
        check(route.race.myResult(emptyList()) == MyResult(6, "35.100", null))
        check(merged.route(null) == PilotRaceRoute.Archive(heat))
        check(merged.copy(box = null).route(club) == PilotRaceRoute.Archive(heat))
        check(merged.copy(archive = null, finish = 7L).route(null) == PilotRaceRoute.Saved(7L))
    }

    @Test fun protocolAppearancesAreScopedToBothIds() {
        val other = race.copy(winnerPersonId = "234")
        val match = PilotAppearance(pilot.person, pilot.id, "31.700", "7", 3)
        fun results(vararg rows: PilotAppearance) = pilotHistory(pilot, emptyList(), listOf(other),
            mapOf(other.id to rows.toList()), emptyList())
        check(results(match).single().best == match.best && results(match).single().position == 3)
        check(results(match.copy(person = "234")).isEmpty())
        check(results(match.copy(publicId = 22)).isEmpty())
        check(results(match, match).isEmpty())
    }

    @Test fun nativeCalendarAndRosterRequireExactClubDriverAndDay() {
        val html = """<h2>Driver</h2><script id="calendar-heatmap-data" type="application/json">
            {"minDate":"2026-10-01","values":{"2026-11-24":46,"2026-11-22":0}}</script>"""
        val bytes = checkNotNull(NativeArchive.profile(html.encodeToByteArray(), 21L, Club.PREMIUM.key))
        val profile = PilotProfile.decode(JSONObject(bytes.decodeToString()))
        val day = profile.activityDays.single()
        check(day == start.toLocalDate().atStartOfDay(ProgressRun.moscow).toEpochSecond())
        val page = """<div class="heat-list-date"><b>Nov 24</b></div>
            <a href="/tracks/premium/heats/12"><strong>Final</strong></a><small>21:22</small>
            <a href="/tracks/premium/drivers/121">Driver</a>
            <a href="/tracks/premium/heats/11"><strong>Practice</strong></a><small>20:10</small>
            <a href="/tracks/premium/drivers/21">Driver</a>
            <a href="/tracks/premium/heats/10"><strong>Other</strong></a><small>19:00</small>
            <a href="/tracks/narvskaya/drivers/21">Driver</a>
            <div class="heat-list-date"><b>Nov 23</b></div>
            <a href="/tracks/premium/heats/9"><strong>Final</strong></a><small>18:55</small>
            <a href="/tracks/premium/drivers/21">Driver</a>"""
        val (heats, next) = Club.PREMIUM.listedHeats(21, day, day + 86400, page)
        check(next == null && heats.single().id == 11L)
    }

    @Test fun pilotHistoryKeepsTheExactKartLinkEvenForADecoratedTitle() {
        fun kart(track: String): PilotHeat {
            val html = """<h2>Driver</h2><table><tbody><tr><td><a href="/tracks/premium/heats/12">Heat</a></td>
                <td><a href="/tracks/$track/karts/17">Kart 017</a></td>
                <td>32.500</td><td>Jan 1, 10:00</td></tr></tbody></table>"""
            val data = checkNotNull(NativeArchive.profile(html.encodeToByteArray(), 21L, Club.PREMIUM.key))
            return PilotProfile.decode(JSONObject(data.decodeToString())).heats.single()
        }
        check(kart("premium").kartId == 17L)
        check(kart("revo").kartId == null)
    }
}
