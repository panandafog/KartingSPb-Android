package com.panandafog.karting

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BoxProfileTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    @Test fun licenseCodeSurvivesACompleteRoundTrip() {
        val text = "https://example.org/race?sample=123"
        val image = licenseBitmap(text)
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        val source = com.google.zxing.RGBLuminanceSource(image.width, image.height, pixels)
        val bitmap = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source))
        check(com.google.zxing.qrcode.QRCodeReader().decode(bitmap).text == text)
        check(runCatching { licenseBitmap("") }.isFailure)
        check(runCatching { licenseBitmap("a".repeat(5000)) }.isFailure)
    }

    @Test fun oversizedVenuePhotosAreSampledBeforeDisplay() {
        val source = Bitmap.createBitmap(3072, 384, Bitmap.Config.ARGB_8888)
        val bytes = java.io.ByteArrayOutputStream().use {
            check(source.compress(Bitmap.CompressFormat.JPEG, 85, it))
            it.toByteArray()
        }
        check(decodePilotPhoto(bytes, full = false)?.width == 192)
        check(decodePilotPhoto(bytes, full = true)?.width == 768)
        check(decodePilotPhoto(byteArrayOf(1, 2), full = true) == null)
    }

    @Test fun exportedPhotoMatchesPreview() {
        val image = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.BLUE)
        Canvas(image).drawRect(500f, 0f, 1000f, 800f, Paint().apply { color = Color.RED })
        val square = PhotoCrop().encode(image).first
        check(square.width == 640 && square.height == 640)
        val crop = PhotoCrop().move(1000, 800, 2f, -1f, 0f, 0.5f, 0.5f)
        val (_, bytes) = crop.encode(image)
        val photo = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        check(photo.width == 400 && photo.height == 400)
        check(Color.red(photo.getPixel(20, 200)) > 240)
        val club = ActivityBox(app).clubs.first()
        val raw = """{"personId":"1","allowEdit":true,"alias":"Blue","firstPlaces":0}"""
        val profile = BoxProfile(club.step("profile", response = raw))
        val book = PilotBook(app, Club.PREMIUM, BoxAccount(app))
        book.replacePortrait(profile.personId, photo)
        check(book.portraitRevision == 1)
        val draft = BoxEditor(profile)
        check(!draft.canSave && profile.first == 0)
        draft.fields = draft.fields.copy(alias = "Green")
        check(draft.canSave)
        draft.saved = draft.fields
        draft.image = image
        check(draft.canSave)
        draft.image = null
        check(!draft.canSave)
    }

    // Explicit opt-in only. Read the device's signed-in clubs without printing account data.
    @Test fun signedInClubReads() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("boxReads") == "true")
        val account = BoxAccount(app)
        assumeTrue(account.saved.isNotEmpty())
        val failures = mutableListOf<String>()
        runBlocking {
            for (club in account.saved) {
                suspend fun verify(label: String, read: suspend () -> Unit) {
                    try {
                        read()
                    } catch (_: Exception) {
                        failures += club.key + "/" + label
                    }
                }
                verify("profile") { account.member(club) }
                verify("hours") { account.hours(club) }
                verify("membership") { account.membership(club) }
                verify("inbox") { account.messages(club) }
            }
            InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                putInt("clubsChecked", account.saved.size)
            })
        }
        check(failures.isEmpty()) { failures.joinToString() }
    }
}
