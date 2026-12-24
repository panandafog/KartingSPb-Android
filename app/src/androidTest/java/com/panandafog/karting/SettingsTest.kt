package com.panandafog.karting

import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class SettingsTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    @Test fun diagnosticsAreInstalledInTheDebugApp() {
        check(app is Diagnostics)
        check(app.assets.open("ActivityBoxVenues.json").use { it.read() != -1 })
    }

    @Test fun offlinePrivacyAndResetInformationIsLocalized() {
        fun text(language: String, key: Int) = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        ).getString(key)
        for (key in listOf(R.string.privacy_title, R.string.privacy_clubs_body, R.string.privacy_login_body,
            R.string.privacy_local_body, R.string.privacy_live_body, R.string.privacy_external_body,
            R.string.erase_confirm, R.string.erase_details, R.string.debug_help, R.string.sample_race,
            R.string.privacy_processing, R.string.privacy_retention)) {
            val en = text("en", key)
            val ru = text("ru", key)
            check(en.isNotBlank() && ru.isNotBlank() && en != ru)
        }
    }
}
