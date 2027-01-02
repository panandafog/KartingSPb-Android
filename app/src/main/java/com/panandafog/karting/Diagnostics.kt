package com.panandafog.karting

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

// The version row is the only control that can reach diagnostics while locked.
@Composable
internal fun diagnostics() = (LocalContext.current.applicationContext as? Diagnostics)?.takeIf { it.available }

internal interface Diagnostics {
    val available: Boolean
    fun unlock()
    val sources: Boolean
    val enabled: Boolean
    val banner: Club?
    fun dismiss()
    // Keep arguments explicit. Default masks on composable overrides can break JVM dispatch.
    @Composable fun Settings(club: Club, close: () -> Unit)
    @Composable fun Loading(count: Int, chart: Boolean, modifier: Modifier)
    @Composable fun Source(source: Provider)
    @Composable fun Account(club: Club, signedIn: Boolean, loaded: Boolean, license: Boolean?)
    @Composable fun PrimoCabinet(account: PrimoAccount)
    @Composable fun EngineerTools(club: Club)
    @Composable fun Pilot(row: PilotRow)
    @Composable fun DriverCheck(race: PersonalRace, driver: Driver)
    @Composable fun Results(club: Club, source: Provider, drivers: List<Driver>)
    @Composable fun Live(club: Club, board: Board?, display: Boolean)
}

internal class VersionTaps {
    private var count = 0
    private var last = 0L
    private var pendingTouch = false

    fun reset() {
        count = 0
        pendingTouch = false
    }

    // The settings sheet sees a down before the child handles the click. A different
    // row, a drag or a cancelled press interrupts the sequence without consuming input.
    fun touchDown() {
        if (pendingTouch) count = 0
        pendingTouch = true
    }

    fun register(now: Long): Boolean {
        pendingTouch = false
        if (now < last || now - last > 1_000L) count = 0
        last = now
        if (++count < 10) return false
        count = 0
        return true
    }
}

internal enum class Provider {
    ARCHIVE, ACTIVITY_BOX, KART_CHRONO, KART_CENTER, APEX, APEX_AND_CENTER, ARCHIVE_AND_BOX, SAVED_LIVE,
    PRIMO_MOBILE, PRIMO_COMBINED, SAMPLE
}

internal val Club.raceSource get() = when (this) {
    Club.PRIMO -> Provider.KART_CENTER
    Club.DRIVE -> Provider.KART_CHRONO
    else -> Provider.ARCHIVE
}
