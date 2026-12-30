package com.panandafog.karting

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import kotlinx.coroutines.runBlocking

class PilotDirectoryTest {
    private val club = Club.PREMIUM
    private val member = "63000000000000001"
    private val first = PilotRow(1, null, "Driver", "Rocket")
    private val second = PilotRow(2, null, "Driver")
    private val owner = PilotRow(null, member, "Rocket", favorite = true)
    private fun rows(input: JSONObject) = JSONArray(club.directory(input)).objects().map(PilotRow::decode)

    @Test fun portraitsRequireAnUnambiguousResultOrCorroboratedRoster() {
        val rocket = Driver("1", "Rocket", "7", "30.210", null, null, null, emptyList())
        val other = rocket.copy(position = "2", name = "Other", best = "31.210", kart = "8")
        val records = """[{"position":1,"participant":"Rocket","personId":$member,
            "score":"30.210","kart":"7","date":"1970-01-01T00:00:00Z"},
            {"position":2,"participant":"Other","personId":123,
            "score":"31.210","kart":"8","date":"1970-01-01T00:00:00Z"}]"""
        fun resolve(vararg rows: Driver) = PilotLinks.enrich(club, rows.toList(), 3600, listOf(records))
        check(resolve(rocket).single().person == member)
        check(resolve(rocket.copy(kart = "8")).single().person == null)
        check(resolve(rocket, rocket.copy(position = "2")).all { it.person == null })
        check(resolve(rocket.copy(kart = null)).single().person == null)
        check(resolve(rocket.copy(kart = null), other).map { it.person } == listOf(member, "123"))
        check(resolve(rocket.copy(person = "456")).single().person == "456")
        val ambiguous = listOf(records, records.replace(member, "999"))
        check(PilotLinks.enrich(club, listOf(rocket), 3600, ambiguous).single().person == null)
    }

    @Test fun matchDuringRaceUsesFullNameAndNicknameWithoutOverridingConflicts() {
        val lap = Lap(1, "30.210", null, null, false, 30210, details = LapDetails(recorded = 4200))
        val driver = Driver("1", "Driver", "7", "30.210", null, null, null, listOf(lap), 21, nickname = "Rocket")
        fun record(name: String, id: String) = """[{"position":1,"participant":"$name","personId":$id,
            "score":"30.210","kart":"7","date":"1970-01-01T01:09:00Z"}]"""
        fun match(vararg records: String) = PilotLinks.enrich(club, listOf(driver), 3600, records.toList()).single().person
        check(match(record("Driver", member)) == member)
        check(match(record("Rocket", member)) == member)
        check(match(record("Driver", "123"), record("Rocket", member)) == null)
        check(PilotLinks.raceEnd(3600, listOf(driver.copy(laps = emptyList()))) == 3660L)
        check(PilotLinks.raceEnd(3600, listOf(driver.copy(laps = List(70) { lap }))) == 5400L)
    }

    private fun rank(row: BoxRank): String {
        val record = JSONObject().put("position", row.rank).put("participant", row.name)
            .put("personId", row.person).put("kart", row.kart).put("score", lapTime(row.ms))
            .put("date", row.date?.let { java.time.Instant.ofEpochSecond(it).toString() })
        return JSONArray().put(record).toString()
    }

    @Test fun otherRaceRequiresTheSameProfileAndAnUnambiguousTimingResult() = runBlocking {
        val driver = Driver("1", "Driver", "7", "30.210", null, null, null, emptyList(), 21, nickname = "Rocket")
        val record = BoxRank(1, "Rocket", member, "7", 30210, 3600)
        val heat = PilotHeat(3, "Race", "", "7", "30.210", 4200)
        val profile = PilotProfile("Driver", 1, 1, listOf(heat))
        suspend fun match(roster: List<Driver>, vararg ranks: BoxRank): List<PilotRow> {
            val lookup = PortraitLookup(club, null, false)
            lookup.select(listOf(driver), ranks.map(::rank))
            return lookup.resolve(mapOf(driver to profile), { roster }, { emptyList() })
        }
        check(match(listOf(driver), record).single().person == member)
        check(match(listOf(driver), record, record.copy(person = "234")).isEmpty())
        check(match(listOf(driver), record.copy(date = 10)).isEmpty())
        check(match(listOf(driver), record.copy(kart = "8")).isEmpty())
        check(match(listOf(driver.copy(publicId = 22)), record).isEmpty())
        check(match(listOf(driver, driver.copy(publicId = 22)), record).isEmpty())
    }

    @Test fun calendarPrefersSharedVisitsAndSkipsTheCurrentHeat() = runBlocking {
        val first = Driver("1", "Rocket", "7", "30.210", null, null, null, emptyList(), 21)
        val second = first.copy(position = "2", publicId = 22)
        val shared = PilotHeat(3, "Shared", "", null, "", 4200)
        val newer = shared.copy(id = 4, timestamp = 7200)
        val current = shared.copy(id = 5, timestamp = 8200)
        val profiles = mapOf(
            first to PilotProfile("Rocket", null, null, listOf(current, shared, newer)),
            second to PilotProfile("Rocket", null, null, listOf(shared, shared)))
        val lookup = PortraitLookup(club, 8230, false)
        val reads = mutableListOf<Long>()
        lookup.select(profiles.keys.toList(), emptyList())
        lookup.resolve(profiles, { reads += it; null }, { error("Missing protocol") })
        check(reads == listOf(3L, 4L))
    }

    @Test fun calendarVerifiesPreviousNicknameAgainstTheExactPublicProtocol() = runBlocking {
        val driver = Driver("1", "Rocket", "7", "30.210", null, null, null, emptyList(), 21)
        val heat = PilotHeat(3, "Race", "", null, "", 7200)
        val profile = PilotProfile("Rocket", null, null, listOf(heat))
        val earlier = driver.copy(name = "Old name", kart = "9", bestKart = "4", best = "30.123")
        val record = BoxRank(1, "old NAME", member, "4", 30123, 3600)
        suspend fun match(vararg records: BoxRank, roster: List<Driver> = listOf(earlier)): List<PilotRow> {
            val lookup = PortraitLookup(club, null, false)
            lookup.select(listOf(driver), emptyList())
            return lookup.resolve(mapOf(driver to profile), { roster }, { records.map(::rank) })
        }
        check(match(record, record).single().person == member)
        check(match(record, record.copy(person = "234")).isEmpty())
        check(match(record, record.copy(person = null)).isEmpty())
        check(match(record.copy(date = 3599)).isEmpty())
        check(match(record.copy(kart = "9")).isEmpty())
        check(match(record.copy(ms = 30124)).isEmpty())
        check(match(record, roster = listOf(earlier.copy(publicId = 22))).isEmpty())
        check(match(record, roster = listOf(earlier.copy(person = "234"))).isEmpty())
        check(match(record, roster = listOf(earlier, earlier.copy(publicId = 22))).isEmpty())
    }

    @Test fun oneSharedProtocolResolvesBothPublicAndPersonalGrids() = runBlocking {
        val first = Driver("1", "Nova", "5", "32.100", null, null, null, emptyList(), publicId = 1)
        val second = first.copy(name = "Comet", kart = "6", publicId = 2)
        val roster = listOf(first, second)
        val profiles = roster.associateWith {
            PilotProfile(it.name, 1, 1, listOf(PilotHeat(19, "Previous", "", it.kart, "32.100", 5400)))
        }
        val published = roster.map { rank(BoxRank(1, it.name, it.publicId.toString(), it.kart, 32100, 5400)) }
        for (public in listOf(true, false)) {
            val lookup = PortraitLookup(club, 7200, public)
            val targets = lookup.select(roster, published).second
            check(lookup.days(profiles, targets).isEmpty())
            var reads = 0
            var rankingReads = 0
            val links = lookup.resolve(profiles, { reads++; roster }, { rankingReads++; emptyList() })
            check(links.map { it.id to it.person } == listOf(1L to "1", 2L to "2"))
            check(reads == 1 && rankingReads == 0)
        }
    }

    @Test fun relatedRacesPrioritizeWinsAndSkipCurrentAndDuplicateRaces() {
        val driver = Driver("1", "Driver", "7", null, null, null, null, emptyList(), 8, nickname = "Racer")
        val raw = """[
            {"id":"current","date":"2026-12-01T10:00:00+03:00","winner":"Racer","winnerPersonId":"1"},
            {"id":"near","date":"2026-12-01T10:30:00+03:00"},
            {"id":"near","date":"2026-12-01T10:30:00+03:00"},
            {"id":"win","date":"2026-11-01T10:30:00+03:00","winner":"RACER","winnerPersonId":"1"},
            {"id":"old","date":"2026-11-01T10:40:00+03:00","winner":"Racer"}
        ]"""
        val start = java.time.Instant.parse("2026-12-01T07:00:00Z").epochSecond
        val lookup = PortraitLookup(club, start, false, "current")
        check(lookup.related(listOf(driver), raw) == listOf("win", "near"))
    }

    @Test fun livePhotoIsTiedToOneDriverAndBestLap() {
        val records = listOf("""[{"position":1,"participant":"Rocket","personId":$member,
            "score":"30.210","kart":"7","date":"1970-01-01T01:00:00Z"}]""")
        val key = LivePortrait("1", "Rocket", "7", 30210, null)
        val links = livePortraitLinks(club, 3600, listOf(key), records)
        check(links[key] == member && links[key.copy(best = 30000)] == null)
        check(livePortraitLinks(club, 3600, listOf(key, key.copy(id = "2")), records).isEmpty())
        check(livePortraitLinks(club, 3600, listOf(key.copy(person = "234")), records).isEmpty())
    }

    @Test fun manualLinksSurviveRelaunchAndRejectConflicts() {
        val automatic = first.copy(person = member)
        val people = JSONArray(listOf(first.json(), second.json(), owner.json(), automatic.json()))
        fun resolve(choices: PilotChoices) = rows(PilotChoices.read(choices.json().toString()).json()
            .put("operation", "directory").put("rows", people).put("signedIn", true).put("owner", owner.json()))
        val choices = checkNotNull(PilotChoices().connect(second, owner))
        check(choices.connect(first, owner) == null)
        check(choices.connect(second, owner.copy(person = "456")) == null)
        val linked = resolve(choices)
        check(linked.size == 2 && linked.single { it.me && it.favorite }.id == 2L)
        val restored = rows(PilotChoices.read(choices.json().toString()).json().put("operation", "directory"))
        check(restored.single().name == "Driver" && restored.single().alias == "Rocket")
        val search = JSONObject().put("operation", "filter").put("rows", JSONArray(restored.map { it.json() }))
        for (query in listOf("Rocket", "Driver", "2", member)) {
            check(JSONArray(club.directory(search.put("query", query))).getInt(0) == 0)
        }
        val unlinked = choices.disconnect(member)
        check(resolve(unlinked).single { it.me }.id == null)
        check(resolve(checkNotNull(unlinked.connect(first, owner))).single { it.me }.id == 1L)
    }

    @Test fun evidenceFromSeparateVisitsIsScopedAndAmbiguityCancelsALink() {
        fun records(id: String) = JSONArray().put("""[{"position":1,"participant":"Rocket","personId":$id,
            "score":"30.210","kart":"7","date":"1970-01-01T00:00:00Z"}]""")
        val raw = JSONObject().put("operation", "directory").put("persistIndex", true)
            .put("raceRecords", records(member))
        val cache = JSONObject(club.directory(raw)).getString("index")
        val next = JSONObject().put("operation", "directory").put("persistIndex", true)
            .put("cachedIndex", cache).put("rows", JSONArray().put(first.json()))
            .put("facts", JSONArray("""[{"id":1,"name":"Rocket","kart":"7","best":"30.210","heat":11,"time":3600}]"""))
        fun matched(track: Club) = JSONObject(track.directory(next)).getJSONArray("rows")
            .objects().map(PilotRow::decode).single { it.id == 1L }.person
        check(matched(Club.REVO) == null)
        check(matched(club) == member)
        next.put("raceRecords", records("123456"))
        check(matched(club) == null)
    }

    @Test fun nicknameAloneDoesNotLinkAndSavedSelectionIsIgnoredAfterLogin() {
        val input = JSONObject().put("operation", "directory")
            .put("rows", JSONArray(listOf(first.json(), second.json(), owner.json())))
            .put("selected", second.json())
        check(rows(input).single { it.me }.id == 2L)
        input.put("signedIn", true).put("owner", owner.json())
        val initial = rows(input)
        check(initial.size == 3 && initial.single { it.me }.id == null)
        input.put("facts", JSONArray("""[{"id":1,"name":"Rocket","kart":"7","best":"30.210","heat":11,"time":3600}]"""))
        input.put("raceRecords", JSONArray().put("""[{"position":1,"participant":"Rocket","personId":$member,
            "score":"30.210","kart":"7","date":"1970-01-01T00:00:00Z"}]"""))
        val merged = rows(input)
        val linked = merged.single { it.favorite }
        check(merged.size == 2 && linked.id == 1L && linked.person == member && linked.me && linked.best == 30210)
        val request = JSONObject().put("operation", "filter").put("rows", JSONArray(merged.map { it.json() }))
        check(JSONArray(club.directory(request.put("query", member))).getInt(0) == 0)
        check(JSONArray(club.directory(request.put("query", "driver"))).length() == 2)
    }

    @Test fun candidatePlanRequiresLapEvidenceForOtherTimes() {
        val input = JSONObject().put("operation", "candidates").put("start", 3600).put("title", "Final")
            .put("heats", JSONArray("""[{"id":1,"date":"01.01.1970","time":"04:00","name":"Final"},
                {"id":2,"date":"01.01.1970","time":"03:00","name":"Final"}]"""))
        check(JSONObject(club.directory(input)).getJSONArray("matches").length() == 1)
        val matches = JSONObject(club.directory(input.put("wide", true))).getJSONArray("matches")
        check(matches.length() == 2 && !matches.getJSONObject(1).getBoolean("aligned"))
    }
}
