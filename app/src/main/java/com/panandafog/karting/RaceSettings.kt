package com.panandafog.karting

import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.core.content.edit
import com.panandafog.karting.DisplayField.*

internal enum class DisplayField(val label: Int) {
    LAST(R.string.last_lap), BEST(R.string.best), PREVIOUS(R.string.previous_lap),
    AVERAGE(R.string.average), DELTA(R.string.lap_delta), TO_BEST(R.string.to_best),
    POSITION(R.string.position), LAPS(R.string.primo_laps), PROGRESS(R.string.race_progress),
    LEADER(R.string.to_leader), AHEAD(R.string.to_ahead), KART(R.string.kart_number),
    PITS(R.string.primo_live_pits), RACE_BEST(R.string.race_fastest), RACE_DELTA(R.string.race_delta)
}

internal enum class DisplayLayout(val label: Int, vararg fields: DisplayField) {
    CLASSIC(R.string.layout_classic),
    FOCUS(R.string.layout_focus, LAST),
    SPLIT(R.string.layout_split, LAST, DELTA),
    CHASE(R.string.layout_chase, POSITION, AHEAD, LEADER, LAST),
    PACE(R.string.layout_pace, DELTA, LAST, PREVIOUS, AVERAGE),
    GRID(R.string.layout_grid, POSITION, LAST, BEST, LEADER, DELTA, AVERAGE),
    ENDURANCE(R.string.layout_endurance, PROGRESS, LAPS, POSITION, AVERAGE, PITS),
    QUALIFYING(R.string.layout_qualifying, BEST, TO_BEST, LAST),
    FINISH(R.string.layout_finish, POSITION, BEST, AVERAGE, RACE_BEST);

    val defaults = fields.toList()
    val key get() = "fields.$name"
    val choices get() = DisplayField.entries.filter {
        if (this == FINISH) it != PROGRESS else it != RACE_BEST && it != RACE_DELTA
    }

    fun decode(raw: String?): List<DisplayField> {
        val fields = raw?.split(",")?.map { name -> choices.find { it.name == name } ?: return defaults }
        return fields?.takeIf { it.size == defaults.size && it.distinct().size == it.size } ?: defaults
    }

    companion object {
        val driving = entries.filter { it != FINISH }
    }
}

internal fun List<DisplayField>.assign(slot: Int, field: DisplayField) = toMutableList().apply {
    val other = indexOf(field)
    if (other >= 0) this[other] = this[slot]
    this[slot] = field
}.toList()

internal class RaceSettings(private val prefs: SharedPreferences, private val sourceChanged: (Boolean) -> Unit) {
    var kartMethod by mutableStateOf(KartMethod.entries.find { it.key == prefs.getString("kartMethod", null) }
        ?: KartMethod.BALANCED)
        private set
    var provenKartsOnly by mutableStateOf(prefs.getBoolean("provenKartsOnly", false))
        private set

    var kartTrends by mutableStateOf(prefs.getBoolean("experimentalKartTrends", false))
        private set

    fun showKartTrends(enabled: Boolean) {
        kartTrends = enabled
        prefs.edit { putBoolean("experimentalKartTrends", enabled) }
    }

    var kartInsights by mutableStateOf(prefs.getBoolean("experimentalKartInsights", false))
        private set

    fun showKartInsights(enabled: Boolean) {
        kartInsights = enabled
        prefs.edit { putBoolean("experimentalKartInsights", enabled) }
    }

    fun chooseKartMethod(value: KartMethod) {
        kartMethod = value
        prefs.edit { putString("kartMethod", value.key) }
    }

    fun filterKarts(enabled: Boolean) {
        provenKartsOnly = enabled
        prefs.edit { putBoolean("provenKartsOnly", enabled) }
    }

    var preferBox by mutableStateOf(!BuildConfig.DEBUG || prefs.getBoolean("preferBox", true))
        private set
    var banner by mutableStateOf(prefs.getBoolean("banner", true))
        private set
    var refreshPilots by mutableStateOf(prefs.getBoolean("refreshPilots", false))
        private set
    var landscape by mutableStateOf(prefs.getBoolean("landscape", true))
        private set
    var layout by mutableStateOf(DisplayLayout.driving.find { it.name == prefs.getString("layout", null) }
        ?: DisplayLayout.CLASSIC)
        private set
    private val saved = DisplayLayout.entries.associateWith { it.decode(prefs.getString(it.key, null)) }
        .toList().toMutableStateMap()

    fun chooseSource(box: Boolean) {
        if (!BuildConfig.DEBUG || preferBox == box) return
        preferBox = box
        prefs.edit { putBoolean("preferBox", box) }
        sourceChanged(box)
    }

    fun showBanner(value: Boolean) {
        banner = value
        prefs.edit { putBoolean("banner", value) }
    }

    fun setPilotRefresh(value: Boolean) {
        refreshPilots = value
        prefs.edit { putBoolean("refreshPilots", value) }
    }

    fun forceLandscape(value: Boolean) {
        landscape = value
        prefs.edit { putBoolean("landscape", value) }
    }

    fun select(value: DisplayLayout) {
        require(value in DisplayLayout.driving)
        layout = value
        prefs.edit { putString("layout", value.name) }
    }

    fun fields(forLayout: DisplayLayout) = saved.getValue(forLayout)

    fun customize(forLayout: DisplayLayout, fields: List<DisplayField>) {
        val raw = fields.joinToString(",") { it.name }
        require(forLayout.decode(raw) == fields)
        saved[forLayout] = fields
        prefs.edit { putString(forLayout.key, raw) }
    }
}
