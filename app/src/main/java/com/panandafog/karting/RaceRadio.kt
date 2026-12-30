package com.panandafog.karting

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale
import androidx.core.content.edit
import org.json.JSONObject

internal data class VoiceOptions(
    val language: String = "",
    val voice: String = "",
    val speed: Int = 100,
    val style: RussianStyle = RussianStyle.CONCISE,
    val precision: TimePrecision = TimePrecision.TENTHS,
    val rounding: TimeRounding = TimeRounding.NEAREST,
    val otherVoice: String = ""
) {
    fun locale(system: Locale): Locale = if (language.ifEmpty { system.language } == "ru")
        Locale.forLanguageTag("ru-RU") else Locale.US

    fun changeLanguage(value: String, system: Locale = Locale.getDefault()): VoiceOptions {
        val next = copy(language = value)
        return if (locale(system) == next.locale(system)) next else next.copy(voice = otherVoice, otherVoice = voice)
    }
}

private inline fun <reified E : Enum<E>> SharedPreferences.choice(key: String, default: E): E {
    val value = getString(key, null)
    return enumValues<E>().firstOrNull { it.name == value } ?: default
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
    val voiceEnabled: Boolean = true,
    val ahead: Boolean = false,
    val behind: Boolean = false,
    val positionChange: Boolean = false,
    val bestDelta: Boolean = false,
    val yellow: Boolean = false,
    val trustedBluetooth: String? = null
) {
    val requiresHeadphones get() = automaticStart && headphones

    fun phrases(context: Context) = EngineerPhrases(this, speech.locale(context.resources.configuration.locales[0]).language == "ru")

    fun save(context: Context) {
        context.getSharedPreferences("radio", Context.MODE_PRIVATE).edit {
            putBoolean("voiceEnabled", voiceEnabled)
            putBoolean("ahead", ahead).putBoolean("behind", behind).putBoolean("positionChange", positionChange)
            putBoolean("bestDelta", bestDelta).putBoolean("yellow", yellow)
            putString("trustedBluetooth", trustedBluetooth)
            putString("voiceLanguage", speech.locale(context.resources.configuration.locales[0]).language)
            putString("otherVoice", speech.otherVoice).putString("style", speech.style.name)
            putString("precision", speech.precision.name).putString("rounding", speech.rounding.name)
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
            val speech = VoiceOptions(
                language = getString("language", null)?.takeIf { it == "ru" || it == "en" }.orEmpty(),
                voice = getString("voice", "").orEmpty(),
                speed = getInt("speed", 100).coerceIn(70, 140),
                style = choice("style", defaults.speech.style),
                precision = choice("precision", defaults.speech.precision),
                rounding = choice("rounding", defaults.speech.rounding),
                otherVoice = getString("otherVoice", "").orEmpty()
            )
            val language = speech.locale(context.resources.configuration.locales[0]).language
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
                ahead = getBoolean("ahead", defaults.ahead),
                behind = getBoolean("behind", defaults.behind),
                positionChange = getBoolean("positionChange", defaults.positionChange),
                bestDelta = getBoolean("bestDelta", defaults.bestDelta),
                yellow = getBoolean("yellow", defaults.yellow),
                trustedBluetooth = getString("trustedBluetooth", null),
                speech = if (getString("voiceLanguage", language) == language) speech
                    else speech.copy(voice = speech.otherVoice, otherVoice = speech.voice)
            )
        }
    }
}

internal data class RadioCue(
    val finish: Boolean, val record: Boolean, val previous: Int?, val remaining: Int?,
    val oldPosition: Int? = null, val ahead: Int? = null, val behind: Int? = null
) {
    fun message(app: Context, driver: LiveRow, options: RadioOptions) = options.phrases(app).message(driver, this)
}

// The bridge returns an opaque, in-memory checkpoint scoped to a single driver in a single heat.
internal class LapRadio(private val club: Club) {
    private var state: JSONObject? = null
    private var announcedPosition: Int? = null
    private var lastReceived: Long? = null

    fun step(board: Board, driver: LiveRow, options: RadioOptions): RadioCue? {
        if (board.disconnected) {
            announcedPosition = null
            lastReceived = null
            state = null
            return null
        }
        lastReceived?.let { previous ->
            if (board.received < previous) return null
            if (board.received - previous >= 90_000 || board.state == BoxPhase.PAUSED) announcedPosition = null
        }
        lastReceived = board.received
        val input = JSONObject().put("state", state).put("phase", board.state?.name ?: "SNAPSHOT")
            .put("received", board.received).put("last", driver.last)
            .put("laps", driver.laps.takeIf { club != Club.PRIMO || driver.hasLapCount })
            .put("passing", driver.passing)
            // Display estimates may already contain the new time when the counter arrives later.
            .put("previous", driver.publishedPrevious?.takeIf { it > 0 })
            .put("best", driver.best).put("remaining", board.remaining).put("frequency", options.frequency)
            .put("records", options.records).put("warnings", options.remaining)
        val output = NativeArchive.radio(input.toString().encodeToByteArray(), club.key) ?: return null
        val data = JSONObject(output.decodeToString())
        state = data.getJSONObject("state")
        // Keep the position from the previous spoken lap when the cadence skips laps.
        val cue = data.optJSONObject("cue")
        val previousPosition = announcedPosition
        if (previousPosition == null || cue != null) announcedPosition = driver.position
        if (cue == null) return null
        if (cue.getBoolean("finish") && !options.finish) return null
        return RadioCue(cue.getBoolean("finish"), cue.getBoolean("record"), cue.positive("previous"), cue.positive("remaining"),
            previousPosition.takeIf { options.positionChange }, driver.ahead.takeIf { options.ahead },
            driver.behind.takeIf { options.behind })
    }
}

internal fun Board.trackable(now: Long) = fresh(now) && raceID != null &&
    (state == BoxPhase.RUNNING || state == BoxPhase.WARMUP || (state == BoxPhase.SNAPSHOT && supportsLapProgress))

// A manual selection can also use a fresh live snapshot without a published heat ID.
internal fun Board.canSelectVoice(now: Long) = fresh(now) && when (state) {
    BoxPhase.RUNNING, BoxPhase.WARMUP -> true
    BoxPhase.SNAPSHOT, null -> supportsLapProgress || lastPassing?.let { now - it in -2000L..180_000L } == true || rows.any { it.currentLapTime != null }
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
        val finalRow = if (next.state == BoxPhase.FINISHED) row.finishTimes(target.resolve(board)) else row
        board = next
        // A missing counter decodes as zero. Only carry it forward for a previously counted race.
        driver = if (!finalRow.hasLapCount && driver.hasLapCount) {
            finalRow.copy(laps = driver.laps, hasLapCount = true)
        } else finalRow
        lost = false
        return if (board.state == BoxPhase.FINISHED) RaceUpdate.FINISH else RaceUpdate.CURRENT
    }
}

// Some finish packets omit the times. Compare the original counter from each
// packet, not the fallback lap count used for display on partial rosters.
internal fun LiveRow.finishTimes(before: LiveRow?): LiveRow {
    if (before == null || !hasLapCount || !before.hasLapCount || laps <= 0) return this
    if (laps != before.laps) return settledAfter(before)
    return copy(
        last = last ?: before.last,
        best = best ?: before.best?.takeIf { last == null || it <= last }
    )
}

internal fun LiveRow.crossedSince(previous: LiveRow, club: Club): Boolean {
    if (club != Club.PRIMO || (hasLapCount && previous.hasLapCount)) return laps > previous.laps
    return passing != null && previous.passing != null && passing > previous.passing
}

// If time has not caught up with the counter, announce only the confirmed fields.
internal fun LiveRow.settledAfter(before: LiveRow): LiveRow =
    if (last == before.last && !(publishedPrevious != null && publishedPrevious == last &&
            publishedPrevious != before.publishedPrevious))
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
