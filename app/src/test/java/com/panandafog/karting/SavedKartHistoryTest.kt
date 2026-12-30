package com.panandafog.karting

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35])
class SavedKartHistoryTest {
    @get:Rule val folder = TemporaryFolder()
    private fun store(club: Club = Club.PREMIUM) = FinishStore(folder.root, club)
    @Test fun savedResultsRespectSwapsMissingKartNumbersAndPrefixes() = runBlocking {
        val store = store()
        val heat = finish("A", 500L, lap(null, 22000), lap("7", 23000, false), lap("8", 24000),
            lap("#007", 33000), lap("№ 7", 31500), lap("0", 20100), lap("—", 20000), lap("7", 0))
        val second = finish("A", 500L, lap("07", 30500)).drivers.single()
        store.save(heat.copy(drivers = heat.drivers + second))
        store.save(finish("B", 800L, lap(null, 21000), lap("8", 26000)))
        val rows = checkNotNull(store.kartHistory("7"))
        check(rows.single().best == 30500 && rows.single().title == "A")
        check(store.kartHistory(" №007 ") == rows)
        check(store.kartHistory("8")?.map { it.best } == listOf(26000, 24000))
        check(store.kartHistory("0")?.isEmpty() == true)
        val stats = SavedKartStats(rows)
        check(stats.best == 30500 && stats.average == null)
        val stored = checkNotNull(store.details(rows.single().id))
        check(!stored.drivers.first().laps[1].counted)
    }

    @Test fun allTimeReadsBeyondOnePageAndDoesNotNeedTheRecentWorkingSet() = runBlocking {
        val initial = store()
        initial.save(finish("Oldest", 10L, lap("7", 32101)))
        repeat(FinishStore.PAGE) { index ->
            initial.save(finish("Other-$index", 2000L + index, lap("17", 28000)))
        }
        val newest = finish("Latest", 9_000_000L, lap("7", 31000)).copy(start = null)
        initial.save(newest)
        initial.save(finish("Oldest", 10L, lap("7", 32101), lap("7", 32001)))
        val reopened = store()
        val rows = checkNotNull(reopened.kartHistory("7"))
        check(reopened.races.value.isEmpty())
        check(rows.map { it.title } == listOf("Latest", "Oldest"))
        check(rows.first().start == newest.seen && reopened.details(rows.first().id)?.title == "Latest")
        val stats = SavedKartStats(rows)
        check(stats.points.map { it.ms } == listOf(32001, 31000))
        check(stats.average == 31501 && stats.best == 31000)
        check(store(Club.REVO).kartHistory("7")?.isEmpty() == true)
    }

    @Test fun damagedRaceDoesNotHideValidLapsOrInventTimesFromTheSummary() = runBlocking {
        store().apply {
            save(finish("Bad", 200L, lap("7", 24000)))
            save(finish("Good", 100L, lap("7", 26000)))
        }
        SQLiteDatabase.openOrCreateDatabase(folder.root.resolve("live-premium.db"), null).use {
            it.execSQL("UPDATE finishes SET body = X'7B' WHERE heat = 'Bad'")
        }
        val reopened = store()
        check(reopened.kartHistory("7")?.single()?.title == "Good")
        check(reopened.storageError.value)
    }
}

private fun lap(kart: String?, ms: Int, counted: Boolean = true) =
    Lap(1, lapTime(ms), null, null, true, ms, counted, live = LiveLapInfo(kart, null, null, null, null))

private fun finish(title: String, start: Long, vararg laps: Lap): LiveFinish {
    val driver = Driver("1", "Pilot", "7", "20.000", 12, null, null, laps.toList(), bestKart = "7")
    return LiveFinish(title, title, start, start + 5, start + 100, listOf(driver))
}

// JNI belongs to the Gradle test JVM, not Robolectric's per-SDK classloaders.
class KartWindowTest {
    @Test fun recentAndAllTimeNormalizeKartNumbersTheSameWay() {
        val race = finish("A", 500L, lap(null, 22000), lap("7", 23000, false), lap("8", 24000),
            lap("#007", 33000), lap("№ 7", 31500), lap("0", 20100), lap("—", 20000), lap("7", 0))
        val metrics = KartAnalysis.scores(Club.PREMIUM, 1, emptyList(), listOf(race), now = 1500)
        check(metrics.map { it.id }.toSet() == setOf("7", "8"))
        check(metrics.single { it.id == "7" }.heats.single().ms == 31500)
        check(race.kartResult(1, "7")?.best == 31500)
    }

    @Test fun shorterWindowDoesNotRetainOldKartResults() {
        val now = 9_000_000L
        val races = listOf(1, 4, 12, 49).mapIndexed { index, days ->
            finish("Race-$days", now - days * 86400L, lap("7", 32000 - index * 100))
        }
        fun scores(days: Int) = KartAnalysis.scores(Club.PREMIUM, days, emptyList(), races, now = now).single()
        check(scores(14).count == 3 && scores(14).best == 31800)
        check(scores(7).count == 2 && scores(7).best == 31900)
        check(scores(1).count == 1 && scores(1).best == 32000)
        check(races.mapNotNull { it.kartResult(1, "7") }.size == 4)
    }
}
