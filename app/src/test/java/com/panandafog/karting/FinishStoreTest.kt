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
class FinishStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private fun store() = FinishStore(folder.root, Club.PREMIUM)
    private fun database() = SQLiteDatabase.openOrCreateDatabase(folder.root.resolve("live-premium.db"), null)

    private fun heat(id: String): LiveFinish {
        val lap = Lap(1, "31.000", "1", null, true, 31000)
        val driver = Driver("1", "Pilot", "4", "31.000", 1, null, null, listOf(lap), person = "123")
        return LiveFinish(id, id, 1000, 1000, 1040, listOf(driver))
    }

    @Test fun searchingStoredFinishesReturnsTheRightParticipantAndNoUnrelatedName() = runBlocking {
        val store = store()
        val original = heat("Sprint")
        val one = original.drivers.single().copy(name = "Лётчик")
        val other = one.copy(name = "Other", person = "124", kart = "9")
        store.save(original.copy(drivers = listOf(one, other)))
        for (query in listOf("лЕтч", "123", "4")) {
            check(store.browse(null, query)!!.single().matched == listOf(one.name))
        }
        check(store.browse(null, "spr")!!.single().matched.isEmpty())
        check(store.browse("222", "Other")!!.isEmpty())
    }

    @Test fun savedLiveResultKeepsItsDisplayDateSeparateFromTheConfirmedStart() = runBlocking {
        val store = store()
        val heat = heat("Live").copy(start = null, seen = 1020L)
        store.save(heat)
        val result = checkNotNull(store.browse("123", "")!!.single().result)
        check(result.timestamp == null && result.date == heat.date)
        check(result.progress.date == heat.seen)
    }

    @Test fun failedWritesCanBeRetriedWithoutLosingTheArchiveOrCreatingDuplicates() = runBlocking {
        val store = store()
        store.save(heat("A"))
        database().use {
            it.execSQL("CREATE TRIGGER blocked BEFORE INSERT ON finishes BEGIN SELECT RAISE(ABORT, 'no space'); END")
        }
        store.save(heat("B"))
        store.save(heat("C"))
        check(store.storageError.value)
        check(store.races.value.map { it.heat } == listOf("C", "B", "A"))
        check(store.browse(null, "")?.single()?.title == "A")
        database().use { it.execSQL("DROP TRIGGER blocked") }
        store.load()
        check(!store.storageError.value)
        store.save(heat("C"))
        val reopened = store()
        reopened.load()
        check(reopened.races.value.map { it.heat } == listOf("C", "B", "A"))
        check(reopened.count("123") == 3)
        check(reopened.browse("123", "")?.map { it.title } == listOf("C", "B", "A"))
    }

    @Test fun oneMalformedResultCannotHideGoodRacesOrBlockTheNextSave() = runBlocking {
        val initial = store()
        listOf("A", "B", "C").forEach { initial.save(heat(it)) }
        database().use {
            it.execSQL("UPDATE finishes SET body = X'7B', summary = '{' WHERE heat = 'B'")
        }
        val reopened = store()
        reopened.load()
        check(reopened.storageError.value)
        check(reopened.races.value.map { it.heat } == listOf("C", "A"))
        check(reopened.count("123") == 2)
        val visible = checkNotNull(reopened.browse("123", "Pilot"))
        check(visible.map { it.title } == listOf("C", "A"))
        check(reopened.details(visible.last().id) == heat("A"))
        check(reopened.nearby(1000).map { it.heat } == listOf("C", "A"))
        reopened.save(heat("B"))
        check(store().browse(null, "")?.map { it.title } == listOf("B", "C", "A"))
        // The unreadable row is preserved on disk.
        database().use { db ->
            db.rawQuery("SELECT count(*) FROM finishes WHERE body = X'7B'", null).use {
                check(it.moveToFirst() && it.getInt(0) == 1)
            }
        }
    }

    @Test fun eitherCopyCanRecoverTheResultsListWithoutFakingLaps() = runBlocking {
        val initial = store()
        initial.save(heat("A"))
        initial.save(heat("B"))
        database().use {
            it.execSQL("UPDATE finishes SET body = X'7B' WHERE heat = 'A'")
            it.execSQL("UPDATE finishes SET summary = '{' WHERE heat = 'B'")
        }
        val reopened = store()
        reopened.load()
        val rows = checkNotNull(reopened.browse(null, "Pilot"))
        check(rows.map { it.title } == listOf("B", "A"))
        check(reopened.count(null) == 2)
        check(reopened.details(rows.first().id) == heat("B"))
        val result = checkNotNull(reopened.details(rows.last().id))
        check(result.drivers.single().best == "31.000")
        check(result.drivers.single().laps.isEmpty())
        check(reopened.storageError.value)
    }
}
