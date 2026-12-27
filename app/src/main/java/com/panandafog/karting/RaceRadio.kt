package com.panandafog.karting

import android.content.Context
import android.content.res.Configuration
import java.util.Locale
import androidx.core.content.edit
import org.json.JSONObject

internal data class VoiceOptions(val language: String = "", val voice: String = "", val speed: Int = 100) {
    fun locale(system: Locale): Locale = if (language.ifEmpty { system.language } == "ru")
        Locale.forLanguageTag("ru-RU") else Locale.US

    fun strings(app: Context): Context {
        val config = app.resources.configuration
        val desired = locale(config.locales[0])
        return app.createConfigurationContext(Configuration(config).apply { setLocale(desired) })
    }

    fun changeLanguage(value: String) = if (value == language) this else copy(language = value, voice = "")
}

internal data class RadioOptions(
    val automaticStart: Boolean = true,
    val headphones: Boolean = true,
    val background: Boolean = true,
    val frequency: Int = 1,
    val position: Boolean = true,
    val time: Boolean = true,
    val delta: Boolean = false,
    val records: Boolean = false,
    val remaining: Boolean = true,
    val finish: Boolean = true,
    val speech: VoiceOptions = VoiceOptions(),
    val voiceEnabled: Boolean = true
) {
    val requiresHeadphones get() = automaticStart && headphones

    fun save(context: Context) {
        context.getSharedPreferences("radio", Context.MODE_PRIVATE).edit {
            putBoolean("voiceEnabled", voiceEnabled)
            putBoolean("automaticStart", automaticStart).putBoolean("headphones", headphones)
            .putBoolean("background", background).putInt("frequency", frequency)
            .putBoolean("position", position).putBoolean("time", time).putBoolean("delta", delta)
            .putBoolean("records", records).putBoolean("remaining", remaining).putBoolean("finish", finish)
            .putString("language", speech.language).putString("voice", speech.voice).putInt("speed", speech.speed)
        }
    }

    companion object {
        fun read(context: Context) = with(context.getSharedPreferences("radio", Context.MODE_PRIVATE)) {
            val defaults = RadioOptions()
            RadioOptions(
                voiceEnabled = getBoolean("voiceEnabled", defaults.voiceEnabled),
                automaticStart = getBoolean("automaticStart", defaults.automaticStart),
                headphones = getBoolean("headphones", defaults.headphones),
                background = getBoolean("background", defaults.background),
                frequency = getInt("frequency", defaults.frequency).coerceIn(1, 3),
                position = getBoolean("position", defaults.position),
                time = getBoolean("time", defaults.time),
                delta = getBoolean("delta", defaults.delta),
                records = getBoolean("records", defaults.records),
                remaining = getBoolean("remaining", defaults.remaining),
                finish = getBoolean("finish", defaults.finish),
                speech = VoiceOptions(getString("language", null)?.takeIf { it == "ru" || it == "en" }.orEmpty(),
                    getString("voice", "").orEmpty(), getInt("speed", 100).coerceIn(70, 140))
            )
        }
    }
}

internal data class RadioCue(val finish: Boolean, val record: Boolean, val previous: Int?, val remaining: Int?) {
    fun message(app: Context, driver: LiveRow, options: RadioOptions): String {
        val context = options.speech.strings(app)
        fun time(ms: Int): String {
            val value = (ms + 5L) / 10
            return context.getString(R.string.radio_seconds, (value / 100).toString(),
                (value / 10 % 10).toString(), (value % 10).toString())
        }
        val parts = mutableListOf<String>()
        if (finish) parts += context.getString(R.string.finished)
        if (options.position) driver.position?.let { parts += context.getString(R.string.radio_position, it) }
        if (record) parts += context.getString(R.string.radio_record)
        if (finish) {
            if (options.time) driver.best?.let { parts += context.getString(R.string.best) + " " + time(it) }
        } else {
            driver.last?.let { last ->
                if (options.time) parts += time(last)
                if (options.delta && previous != null && kotlin.math.abs(last - previous) >= 5) {
                    parts += context.getString(if (last < previous) R.string.radio_faster else R.string.radio_slower,
                        time(kotlin.math.abs(last - previous)))
                }
            }
            remaining?.let { parts += context.getString(if (it == 1) R.string.radio_last else R.string.radio_two) }
        }
        return parts.joinToString(". ")
    }
}

// The bridge returns an opaque, in-memory checkpoint scoped to a single driver in a single heat.
internal class LapRadio(private val club: Club) {
    private var state: JSONObject? = null

    fun step(board: Board, driver: LiveRow, options: RadioOptions): RadioCue? {
        if (board.disconnected) {
            state = null
            return null
        }
        val input = JSONObject().put("state", state).put("phase", board.state?.name ?: "SNAPSHOT")
            .put("received", board.received).put("last", driver.last)
            .put("laps", driver.laps.takeIf { club != Club.PRIMO || driver.hasLapCount })
            .put("passing", driver.passing)
            .put("best", driver.best).put("remaining", board.remaining).put("frequency", options.frequency)
            .put("records", options.records).put("warnings", options.remaining)
        val output = NativeArchive.radio(input.toString().encodeToByteArray(), club.key) ?: return null
        val data = JSONObject(output.decodeToString())
        state = data.getJSONObject("state")
        val cue = data.optJSONObject("cue") ?: return null
        if (cue.getBoolean("finish") && !options.finish) return null
        return RadioCue(cue.getBoolean("finish"), cue.getBoolean("record"), cue.positive("previous"), cue.positive("remaining"))
    }
}

internal fun Board.trackable(now: Long) = fresh(now) && raceID != null &&
    (state == BoxPhase.RUNNING || state == BoxPhase.WARMUP)

// A manual selection can also use a fresh live snapshot without a published heat ID.
internal fun Board.canSelectVoice(now: Long) = fresh(now) && when (state) {
    BoxPhase.RUNNING, BoxPhase.WARMUP -> true
    BoxPhase.SNAPSHOT, null -> lastPassing?.let { now - it in -2000L..180_000L } == true || rows.any { it.currentLapTime != null }
    else -> false
}

internal fun DisplayTarget.refreshed(board: Board?, now: Long, voice: Boolean): DisplayTarget? {
    if (board == null || !board.fresh(now) || (voice && !board.canSelectVoice(now))) return null
    val current = resolve(board) ?: return null
    if (driver.name != current.name || driver.kart != current.kart) return null
    return copy(initial = board, driver = current)
}

internal enum class VoiceMode { OFF, AUTOMATIC, MANUAL }

// Keep a manual stop local to the detected heat, including after a service reconnect.
internal class RaceVoicePolicy {
    private val muted = mutableMapOf<Club, DisplayTarget>()

    fun stop(target: DisplayTarget) { muted[target.club] = target }
    fun resume(club: Club) { muted.remove(club) }

    fun mode(current: VoiceMode, options: RadioOptions, club: Club, board: Board, now: Long,
             headphonesConnected: () -> Boolean): VoiceMode = when {
        !options.voiceEnabled -> VoiceMode.OFF
        current == VoiceMode.MANUAL -> current
        !options.automaticStart -> VoiceMode.OFF
        current == VoiceMode.AUTOMATIC -> current // Keep the session while audio is paused.
        !board.trackable(now) || muted[club]?.resolve(board) != null -> VoiceMode.OFF
        options.requiresHeadphones && !headphonesConnected() -> VoiceMode.OFF
        else -> VoiceMode.AUTOMATIC
    }
}

internal enum class RaceUpdate { CURRENT, LOST, END, FINISH, IGNORED }

// Pin the confirmed row. Do not follow a replacement driver, heat, feed or kart in the background.
internal class RaceTracker(val target: DisplayTarget) {
    var board = target.initial
        private set
    var driver = target.driver
        private set
    var lost = false
        private set

    private var confirmedPerson = driver.person
    private var confirmedStart = board.actualStart
    private var lastReceived = board.received
    private var missingSince: Long? = null
    fun missingExpired(now: Long) = missingSince?.let { now - it >= 10_000 } == true

    fun update(next: Board, now: Long): RaceUpdate {
        if (missingExpired(now)) return RaceUpdate.END
        if (!next.disconnected && next.received < lastReceived) return RaceUpdate.IGNORED
        if (next.disconnected || !next.fresh(now)) {
            lost = true
            return RaceUpdate.LOST
        }
        // Missing driver rows are still newer evidence than the last confirmed board.
        lastReceived = next.received
        if (next.phase != null && confirmedStart != null && next.actualStart != null &&
            next.actualStart != confirmedStart) return RaceUpdate.END
        val row = target.resolve(next)
        if (row == null) {
            // A partial roster is recoverable. A conflicting identity or changed heat is not.
            if (!target.sameHeat(next) || next.state == BoxPhase.WAITING || next.state == BoxPhase.STOPPED ||
                next.rows.any { it.id == driver.id || (driver.kart != null && it.kart == driver.kart) ||
                    (confirmedPerson != null && confirmedPerson == it.person) }) return RaceUpdate.END
            if (missingSince == null) missingSince = now
            lost = true
            return RaceUpdate.LOST
        }
        missingSince = null
        if (row.kart != driver.kart || (row.hasLapCount && row.laps < driver.laps) ||
            (confirmedPerson != null && row.person != null && row.person != confirmedPerson) ||
            row.name != driver.name || next.state == BoxPhase.WAITING || next.state == BoxPhase.STOPPED) {
            return RaceUpdate.END
        }
        if (confirmedPerson == null) confirmedPerson = row.person
        if (confirmedStart == null) confirmedStart = next.actualStart
        board = next
        // A missing counter decodes as zero. Only carry it forward for a previously counted race.
        driver = if (!row.hasLapCount && driver.hasLapCount) row.copy(laps = driver.laps, hasLapCount = true) else row
        lost = false
        return if (board.state == BoxPhase.FINISHED) RaceUpdate.FINISH else RaceUpdate.CURRENT
    }
}

internal fun LiveRow.crossedSince(previous: LiveRow, club: Club): Boolean {
    if (club != Club.PRIMO || (hasLapCount && previous.hasLapCount)) return laps > previous.laps
    return passing != null && previous.passing != null && passing > previous.passing
}

// If time has not caught up with the counter, announce only the confirmed fields.
internal fun LiveRow.settledAfter(before: LiveRow): LiveRow =
    if (last == before.last && !(previous != null && previous == last && previous != before.previous))
        copy(last = null) else this

internal fun Board.isNextHeat(current: Board?, now: Long): Boolean {
    if (!trackable(now) || rows.isEmpty()) return false
    if (current == null || current.state == BoxPhase.WAITING || current.state == BoxPhase.STOPPED) return true
    if (current.raceID == null || (current.phase == null) != (phase == null)) return false
    return current.raceID != raceID ||
        // A new connection can assign a different local key to the same race.
        (current.streamId == streamId && localHeatKey != null && current.localHeatKey != null && localHeatKey != current.localHeatKey) ||
        (current.actualStart != null && actualStart != null && actualStart > current.actualStart)
}
