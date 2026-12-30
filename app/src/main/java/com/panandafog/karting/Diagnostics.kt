package com.panandafog.karting

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

// Only the debug manifest provides a Diagnostics implementation.
@Composable
internal fun diagnostics() = LocalContext.current.applicationContext as? Diagnostics

internal interface Diagnostics {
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

internal enum class Provider {
    ARCHIVE, ACTIVITY_BOX, KART_CHRONO, KART_CENTER, APEX, APEX_AND_CENTER, ARCHIVE_AND_BOX, SAVED_LIVE,
    PRIMO_MOBILE, PRIMO_COMBINED, SAMPLE
}

internal val Club.raceSource get() = when (this) {
    Club.PRIMO -> Provider.KART_CENTER
    Club.DRIVE -> Provider.KART_CHRONO
    else -> Provider.ARCHIVE
}
