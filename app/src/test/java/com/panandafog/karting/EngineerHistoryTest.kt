package com.panandafog.karting

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.IOException
import java.time.Instant

class EngineerHistoryTest {
    private val club = Club.PREMIUM
    private val owner = "63000000000000001"
    private val slot = Instant.parse("2026-02-01T10:00:00Z").epochSecond
    private val heat = Race(11, "Rental", "01.02.2026", "13:05", 1)
    private val earlier = heat.copy(id = 10, time = "11:05")
    private val driver = Driver("1", "Driver", "8", "30.210", 10, null, null, emptyList(),
        publicId = 41, nickname = "Rocket", bestKart = "7")

    private fun rank(date: Long = slot, person: String = owner, kart: String = "7", best: String = "30.210") =
        JSONObject().put("position", 1).put("participant", "Rocket").put("personId", person)
            .put("date", Instant.ofEpochSecond(date).toString()).put("kart", kart).put("score", best)

    private fun records(vararg rows: JSONObject) = JSONArray(rows.toList()).toString()

    private fun index(vararg rows: JSONObject): String {
        val request = JSONObject().put("operation", "directory").put("persistIndex", true).put("records", records(*rows))
        return JSONObject(club.directory(request)).getString("index")
    }

    @Test fun cachedSlotMatchesFiveMinutesLaterInMoscowWithoutAWeeklyRequest() = runBlocking {
        val cache = index(rank())
        val legacy = JSONObject(cache).apply { remove("scope") }.toString()
        for (raw in listOf(cache, legacy)) {
            val id = previousEngineerPilot(club, owner, raw, { throw AssertionError("Unexpected refresh") },
                { cursor -> check(cursor == slot + 1800); listOf(heat) },
                { id -> check(id == heat.id); listOf(driver) })
            check(id == 41L)
        }
    }

    @Test fun anotherClubOrOwnerCannotUseTheCachedResult() = runBlocking {
        val cache = index(rank())
        for ((target, person) in listOf(Club.REVO to owner, club to "200")) {
            val id = previousEngineerPilot(target, person, cache, { null },
                { throw AssertionError("Unexpected archive lookup") }, { listOf(driver) })
            check(id == null)
        }
    }

    @Test fun shorterRankingCannotHideAConflictBetweenTwoCachedSlots() = runBlocking {
        val cache = index(rank(), rank(slot - 7200))
        suspend fun match(olderID: Long) = previousEngineerPilot(club, owner, cache, { records(rank()) },
            { listOf(heat, earlier) },
            { id -> listOf(if (id == earlier.id) driver.copy(publicId = olderID) else driver) })
        check(match(41) == 41L)
        check(match(42) == null)
    }

    @Test fun weeklyRankingUsesOnlyTheTwoLatestValidSlotsOfTheOwner() = runBlocking {
        val raw = records(rank(slot - 14400), rank(), rank(slot - 7200), rank(slot + 1800, best = "0"),
            rank(slot + 3600, person = "200"))
        val cursors = mutableListOf<Long>()
        val id = previousEngineerPilot(club, owner, null, { raw },
            { cursors += it; listOf(heat, earlier) }, { listOf(driver) })
        check(id == 41L)
        check(cursors == listOf(slot + 1800, slot - 7200 + 1800))
    }

    @Test fun duplicateProfilesAndConflictingAccountsCannotConfirmTheDriver() = runBlocking {
        suspend fun match(raw: String, vararg drivers: Driver) =
            previousEngineerPilot(club, owner, raw, { null }, { listOf(heat) }, { drivers.toList() })
        check(match(index(rank()), driver, driver.copy(publicId = 42)) == null)
        check(match(index(rank(), rank(person = "200")), driver) == null)
        check(match(index(rank(kart = "8")), driver) == null)
        check(match(index(rank(best = "30.211")), driver) == null)
    }

    @Test fun refreshReusesTheSlotAndProtocolWhenTheRankingIsCorrected() = runBlocking {
        var refreshes = 0
        var pages = 0
        var protocols = 0
        val id = previousEngineerPilot(club, owner, index(rank(best = "30.211")),
            { refreshes++; records(rank()) }, { pages++; listOf(heat) }, { protocols++; listOf(driver) })
        check(id == 41L)
        check(refreshes == 1 && pages == 1 && protocols == 1)
    }

    @Test fun emptyCacheMakesOnlyOneRequestEvenWhenTheRankingIsEmpty() = runBlocking {
        var requests = 0
        val id = previousEngineerPilot(club, owner, null, { requests++; "[]" },
            { throw AssertionError("No slots") }, { throw AssertionError("No heats") })
        check(id == null && requests == 1)
    }

    @Test fun missingProtocolInvalidatesTheWholeLookupAndCancellationPropagates() = runBlocking {
        val cache = index(rank(), rank(slot - 7200))
        suspend fun match(failure: Exception) = previousEngineerPilot(club, owner, cache, { null },
            { listOf(heat, earlier) }, { id -> if (id == earlier.id) throw failure else listOf(driver) })
        check(match(IOException("Offline")) == null)
        check(runCatching { match(CancellationException("Stopped")) }.exceptionOrNull() is CancellationException)
    }
}
