package com.panandafog.karting

// Reports are constructed from counts and enums. Never serialize a domain object or response.
internal class DebugReport(private val sdk: Int) {
    private fun header(club: Club) =
        "Karting SPb debug report · " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")" +
            "\nAndroid API " + sdk + " · " + club.key

    fun live(club: Club, board: Board?, now: Long, display: Boolean, identified: Boolean) = buildString {
        appendLine(header(club))
        appendLine(if (display) "Driver Display" else "Live")
        if (board == null) {
            append("Waiting for first frame")
            return@buildString
        }
        appendLine("Source: " + liveSource(club, board))
        appendLine("State: " + (board.state ?: "unknown"))
        appendLine("Disconnected: " + board.disconnected + ", fresh: " + board.fresh(now))
        appendLine("Frame age (s): " + (now - board.received).coerceAtLeast(0) / 1000)
        board.latestTiming?.let { appendLine("Timing age (s): " + (now - it.at).coerceAtLeast(0) / 1000) }
        appendLine("Order: " + (board.ranking ?: "unknown") + ", layout: " + (board.configuration != null) +
            ", pit lane count: " + board.pitlaneKarts.size)
        appendLine("Race ID present: " + !board.raceID.isNullOrBlank() + ", identified: " + identified)
        appendLine("Drivers: " + board.rows.size + ", with kart: " + board.rows.count { it.kart != null })
        appendLine("With last lap: " + board.rows.count { it.last != null })
        append("With public ID: " + board.rows.count { it.publicId != null } +
            ", with provider ID: " + board.rows.count { !it.person.isNullOrBlank() })
    }

    fun results(club: Club, source: Provider, drivers: List<Driver>) = buildString {
        appendLine(header(club))
        appendLine("Results · " + source)
        appendLine("Loaded drivers: " + drivers.size + ", laps: " + drivers.sumOf { it.laps.size })
        appendLine("With public ID: " + drivers.count { it.publicId != null } +
            ", with provider ID: " + drivers.count { !it.person.isNullOrBlank() })
        appendLine("With pace: " + drivers.count { it.pace != null } + ", observed laps: " +
            drivers.sumOf { d -> d.laps.count { it.live != null } })
        append("With sector data: " + drivers.count { d -> d.laps.any { lap -> lap.sectors.any { (it ?: 0) > 0 } } ||
            d.details.facts.any { it.label in sectorLabels && displayedLap(it.value) != null } })
    }

    private val sectorLabels = (1..5).map { "S$it" }.toSet()

    fun account(club: Club, signedIn: Boolean, loaded: Boolean, license: Boolean?) = buildString {
        appendLine(header(club))
        append("Signed in: " + signedIn + ", profile loaded: " + loaded)
        if (license != null) append(", license available: " + license)
    }

    fun pilot(club: Club, pilot: PilotRow, directory: List<PilotRow>) = buildString {
        appendLine(header(club))
        appendLine("Pilot · public ID present: " + (pilot.id != null) + ", provider ID present: " + (pilot.person != null))
        appendLine("Directory size: " + directory.size)
        append("Linked profiles: " + directory.count { it.id != null && it.person != null })
    }

    fun catalogue(club: Club, session: BoxSession?) = buildString {
        appendLine(header(club))
        append("Activity Box · guest catalogue")
        if (session == null) append("\nUnavailable")
        else for (route in listOf("activity-history.list", "racestatistics.session", "racestatistics.laps",
            "ranking.recordsV2", "livetiming.settings", "orders.listV2", "orders.downloadReceipt")) {
            append("\n" + route + ": " + session.has(route))
        }
    }
}

internal fun liveSource(club: Club, board: Board) = when {
    club == Club.PRIMO -> Provider.APEX
    board.phase != null -> Provider.ACTIVITY_BOX
    else -> Provider.ARCHIVE
}
