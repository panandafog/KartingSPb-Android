package com.panandafog.karting

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class AccountFeaturesTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    @Test fun liveArchiveMigratesAndFindsOldFinishesOutsideTheWorkingSet() {
        val directory = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "archive").toFile()
        try {
            val driver = Driver("1", "Fixture", "7", "31.000", 1, null, null,
                listOf(Lap(1, "31.000", "1", null, true, 31000,
                    live = LiveLapInfo("7", null, null, null, null))), person = "123")
            val first = LiveFinish("test", "Original", 120L, 120L, 190L, listOf(driver))
            val file = directory.resolve("live-${Club.REVO.key}.json")
            file.writeText(org.json.JSONArray().put(first.json()).toString())
            kotlinx.coroutines.runBlocking {
                val store = FinishStore(directory, Club.REVO)
                store.load()
                check(store.races.value.single() == first && !file.exists())
                val other = driver.copy(person = "1234", name = "Other")
                val laps = (1..500).map { driver.laps.single().copy(number = it, live = null) }
                for (i in 1..55) {
                    val start = i * 7200L
                    val drivers = (1..4).map { other.copy(name = "Other $it", laps = laps) }
                    store.save(LiveFinish("heat$i", "Race $i", start, start, start + 60, drivers))
                }
                val restored = FinishStore(directory, Club.REVO)
                restored.load()
                check(restored.races.value.none { it.heat == first.heat })
                check(restored.count(null) == 56 && restored.count("123") == 1)
                val batch = checkNotNull(restored.browse(null, ""))
                check(batch.size == FinishStore.PAGE + 1)
                val page = batch.take(FinishStore.PAGE)
                val rest = checkNotNull(restored.browse(null, "", page.last().id))
                check(page.size + rest.size == 56 && rest.last().title == "Original")
                val found = checkNotNull(restored.browse("123", "fixture")).single()
                check(restored.details(found.id) == first && found.best == 31000)
                check(restored.kartHistory("7")?.single()?.id == found.id)
                check(restored.nearby(120L) == listOf(first))
                restored.save(first.copy(drivers = listOf(driver.copy(laps = emptyList()))))
                check(restored.count(null) == 56 && restored.details(found.id) == first)
                check(!restored.storageError.value)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun liveHistoryKeepsClubsSeparateAndReconstructsPaceOnDevice() {
        val directory = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "fixture").toFile()
        try {
            val laps = listOf(31000, 32000).mapIndexed { i, ms ->
                Lap(i + 1, lapTime(ms), "1", null, true, ms)
            }
            val row = Driver("1", "Fixture", "7", "31.000", 2, null, null, laps)
            val heat = LiveFinish("test", "Race", 123L, 123L, 190L, listOf(row))
            kotlinx.coroutines.runBlocking {
                FinishStore(directory, Club.PREMIUM).save(heat)
                val restored = FinishStore(directory, Club.PREMIUM)
                restored.load()
                val other = FinishStore(directory, Club.REVO)
                other.load()
                check(other.races.value.isEmpty())
                val finish = restored.races.value.single()
                check(finish == heat)
                check(observedPace(Club.PREMIUM, finish.drivers).single().pace?.median == 31500)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun encryptedLoginIsIndependentOfSessionAndRemovable() {
        val club = BoxClub("fixture", 0, JSONObject().put("venue", "fixture"))
        val other = BoxClub("another-fixture", 0, JSONObject().put("venue", "another-fixture"))
        val store = BoxLogins(app)
        val email = "test@example.org"
        try {
            store.remember(club, SavedBoxLogin(club.venue, email, "example1", 1))
            store.remember(club, SavedBoxLogin(club.venue, email, "example2", 2))
            val restored = BoxLogins(app).read(club).single()
            check(restored.email == email && restored.code == "example2")
            check(store.read(other).isEmpty())
            val raw = app.noBackupFilesDir.resolve("box-login-fixture").readBytes().decodeToString()
            check(email !in raw && "example2" !in raw)
        } finally { store.forget(club, email) }
        check(store.read(club).isEmpty())
    }

    @Test fun previewAndShareAnOriginalTwoPagePdf() {
        val output = ByteArrayOutputStream()
        val pdf = PdfDocument()
        try {
            for (page in 1..2) {
                val sheet = pdf.startPage(PdfDocument.PageInfo.Builder(250, 400, page).create())
                sheet.canvas.drawColor(if (page == 1) Color.RED else Color.BLUE)
                pdf.finishPage(sheet)
            }
            pdf.writeTo(output)
        } finally { pdf.close() }
        val bytes = output.toByteArray()
        val second = renderReceipt(app, bytes, 1)
        check(second.count == 2 && Color.blue(second.image.getPixel(30, 30)) > 200)
        val intent = ClubDocument(bytes, "application/pdf", ".pdf").shareIntent(app)
        check(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        check(intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0)
        @Suppress("DEPRECATION")
        val uri = checkNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        check(uri.authority == app.packageName + ".documents")
        check(app.contentResolver.openInputStream(uri)!!.use { it.readBytes().contentEquals(bytes) })
        app.contentResolver.delete(uri, null, null)
        check(ClubDocument.card(bytes) == null)
        val image = ByteArrayOutputStream()
        second.image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, image)
        val card = checkNotNull(ClubDocument.card(image.toByteArray()))
        check(card.type == "image/png" && card.thumbnail().height <= 1600)
    }

    @Test fun engineerUsesSelectedLanguageWithoutChangingInterface() {
        val before = app.resources.configuration.locales[0]
        val cue = RadioCue(false, false, null, null)
        val row = LiveRow("12", position = 1, last = 32840)
        fun message(language: String) = cue.message(app, row, RadioOptions(speech = VoiceOptions(language)))
        check(message("ru").contains("Тридцать две и восемь") && message("en").contains("32 point 8"))
        check(app.resources.configuration.locales[0] == before)
    }
}
