package com.panandafog.karting

import android.content.Context
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DriverSettingsTest {
    @Test fun restoresIndependentLayoutsAndTimingPreferences() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val prefs = context.getSharedPreferences("settings-test", Context.MODE_PRIVATE)
        prefs.edit { clear() }
        var changes = 0
        fun read() = RaceSettings(prefs) { changes++ }
        val start = read()
        check(start.landscape && start.preferBox && start.banner && start.layout == DisplayLayout.CLASSIC)
        start.chooseSource(false)
        start.chooseSource(false)
        start.forceLandscape(false)
        start.showBanner(false)
        start.select(DisplayLayout.FOCUS)
        start.customize(start.layout, listOf(DisplayField.BEST))
        start.customize(DisplayLayout.FINISH, DisplayLayout.FINISH.defaults.reversed())
        start.select(DisplayLayout.SPLIT)
        val restored = read()
        check(!restored.landscape && !restored.preferBox && !restored.banner && changes == 1)
        check(restored.layout == DisplayLayout.SPLIT)
        check(restored.fields(DisplayLayout.FOCUS) == listOf(DisplayField.BEST))
        check(restored.fields(DisplayLayout.FINISH) == DisplayLayout.FINISH.defaults.reversed())
        check(restored.fields(DisplayLayout.SPLIT) == DisplayLayout.SPLIT.defaults)
    }
}
