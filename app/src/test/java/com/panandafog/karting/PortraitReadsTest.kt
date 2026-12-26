package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.IOException

class PortraitReadsTest {
    @Test fun publicSearchUsesPublishedHintsWhilePersonalSearchIncludesOtherNames() {
        val known = Driver("1", "Pilot", "2", null, null, null, null, emptyList(), 1, nickname = "Pilot A")
        val guest = known.copy(publicId = 2, name = "Guest", nickname = null)
        val rows = listOf(guest, known, known, known.copy(publicId = null))
        val records = listOf("""[{"position":1,"participant":"pilot a","personId":"123","kart":"3",
            "score":"32.100","date":"1970-01-01T01:00:00Z"},{"position":2,"participant":"Guest","score":"33.000"}]""")
        fun lookup(public: Boolean) = PortraitLookup(Club.PREMIUM, 7200L, public)
        check(lookup(true).select(rows, records).second == listOf(known))
        check(lookup(true).select(rows, emptyList()).second.isEmpty())
        check(lookup(false).select(rows, records).second == listOf(known, guest))
    }

    @Test fun repeatedPagesDoNotConsumeBudgetAndExpire() = runBlocking {
        var time = 0L
        val archive = PortraitArchive { time }
        val allowance = PortraitReads(1)
        suspend fun read(key: String) = archive.load("archive", key, allowance) { byteArrayOf(1) }
        read("page")
        check(archive.load("archive", "page", allowance) { error("duplicate") }.single() == 1.toByte())
        check(runCatching { read("other") }.exceptionOrNull() is IOException)
        time += 120_000
        check(runCatching { read("page") }.exceptionOrNull() is IOException)
    }

    @Test fun cooldownIsSharedByHostAndDoesNotConsumeBudget() = runBlocking {
        var time = 0L
        val archive = PortraitArchive { time }
        val budget = PortraitReads(2)
        archive.pause("archive", "75")
        archive.pause("archive", null)
        archive.pause("another", "Thu, 01 Jan 1970 00:01:00 GMT")
        suspend fun allowed(host: String) = runCatching {
            archive.load(host, host, budget) { byteArrayOf(1) }
        }.isSuccess
        check(!allowed("archive") && !allowed("another"))
        time = 60_000
        check(allowed("another") && !allowed("archive"))
        time = 75_000
        check(allowed("archive"))
    }
}
