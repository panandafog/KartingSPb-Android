package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.IOException

class PortraitReadsTest {
    @Test fun publicSearchUsesPublishedHintsWhilePersonalSearchIncludesOtherNames() {
        val known = Driver("1", "Pilot", "2", null, null, null, null, emptyList(), 1, nickname = "Pilot A")
        val guest = known.copy(publicId = 2, name = "Guest", nickname = null)
        val rows = listOf(guest, known, known, known.copy(publicId = null))
        val ranked = BoxRank(1, "pilot a", "123", "3", 32100, 3600L)
        val records = listOf(ranked, ranked.copy(name = "Guest", person = null))
        check(portraitTargets(rows, records, true) == listOf(known))
        check(portraitTargets(rows, emptyList(), true).isEmpty())
        check(portraitTargets(rows, records, false) == listOf(known, guest))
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
