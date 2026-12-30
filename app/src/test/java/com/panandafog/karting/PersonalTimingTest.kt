package com.panandafog.karting

import org.junit.Test

class PersonalTimingTest {
    private val row = LiveRow("4", "A", "8", 2, 3, 30025, 30032)
    private val race = Board("Heat", listOf(row), null, phase = BoxPhase.RUNNING, raceID = "abc", received = 1000)
    private val archive = Board("", listOf(row.copy(publicId = 44)), null, raceID = "51")

    @Test fun lapFillTracksTimeAndResetsAtTheNextCrossing() {
        val lap = row.copy(lapStart = 1000, duration = 30000)
        check(row.lapFraction(1000) == null)
        check(lap.copy(duration = 0).lapFraction(1000) == null)
        check(lap.lapFraction(500) == 0f)
        check(lap.lapFraction(16000) == .5f)
        check(lap.lapFraction(16016)!! > .5f)
        check(lap.lapFraction(33000) == 1f)
        check(lap.copy(lapStart = 33000).lapFraction(33000) == 0f)
    }

    @Test fun lapClockUsesSubsecondStepsAndEndsAtTheCrossingEstimate() {
        val start = 1_798_500_000_000L
        val lap = row.copy(lapStart = start, duration = 30000)
        check(lap.lapEnd == start + 30000)
        check(lap.copy(duration = 0).lapEnd == null && lap.copy(lapStart = null).lapEnd == null)
        check(lap.copy(lapStart = Long.MAX_VALUE).lapEnd == null)
        val frames = (0..60).map { checkNotNull(lap.lapFraction(start + 10500 + it * 1000 / 60)) }
        check(frames.zipWithNext().all { (a, b) -> b > a && b - a < .0006f })
        check(lap.lapFraction(checkNotNull(lap.lapEnd)) == 1f)
        check(lap.copy(lapStart = start + 29000).lapFraction(start + 29000) == 0f)
    }

    @Test fun directDriverMetricsAndIdentification() = TimingStream("premium", direct = true).use { stream ->
        val person = "90071992547409937"
        val frame = """{"S":1,"T":1,"E":2,"L":7,"D":[
            {"D":11,"P":1,"L":2,"B":32400},
            {"D":12,"P":2,"K":"4","T":33012,"L":2,"B":33010,"A":33011,"G":"+0.612","personId":"$person"}]}"""
        val board = checkNotNull(stream.apply(frame))
        check(board.fastest == 32400 && board.remaining == 7)
        val mine = checkNotNull(PilotLinks.personal(Club.PREMIUM, board, person, null))
        check(mine.kart == "4" && mine.average == 33011 && mine.interval == 612)
        check(mine.lapStart != null && mine.duration == 33011L)
        val next = frame.replace("33012", "32512").replace("\"L\":2", "\"L\":3")
        check(stream.apply(next)!!.rows.last().delta == -500)
        val finish = stream.apply(next.replace("\"S\":1", "\"S\":4"))!!
        check(finish.state == BoxPhase.FINISHED && finish.rows.last().lapStart == null)
        check(stream.apply(frame.replace("\"T\":1", "\"T\":2"))!!.rows.last().delta == null)
    }

    @Test fun onlyVerifiedLinksBridgeTheFeeds() {
        check(PilotLinks.personal(Club.DRIVE, archive, null, 44) == archive.rows.single())
        check(PilotLinks.personal(Club.PREMIUM, race, "4", null) == null)
        check(PilotLinks.personal(Club.PREMIUM, race, null, 44, archive) == row)
        val conflicting = race.copy(rows = listOf(row.copy(person = "234")))
        check(PilotLinks.personal(Club.PREMIUM, conflicting, "123", 44, archive) == null)
        val mismatch = race.copy(rows = listOf(row.copy(kart = "5")))
        check(PilotLinks.personal(Club.PREMIUM, mismatch, null, 44, archive) == null)
    }

    @Test fun noSilentReassignment() {
        val target = DisplayTarget(Club.PREMIUM, race, row)
        check(target.resolve(race.copy(phase = BoxPhase.FINISHED)) == row)
        check(target.resolve(race.copy(raceID = "abc2")) == null)
        check(target.resolve(archive) == null)
        check(target.resolve(race.copy(rows = listOf(row, row))) == null)
        check(target.resolve(race.copy(rows = listOf(row.copy(laps = 0)))) == null)
        val kart = row.copy(id = "kart:8:1")
        val fallback = DisplayTarget(Club.PREMIUM, race, kart)
        check(fallback.resolve(race.copy(rows = listOf(kart.copy(id = "kart:8:2")))) != null)
        check(fallback.resolve(race.copy(rows = listOf(kart, row))) == null)
    }

    @Test fun staleOrDisconnectedBoardDoesNotOfferPersonalDisplay() {
        val feed = ClubFeed()
        feed.mine = DisplayTarget(Club.PREMIUM, race, row)
        feed.board = race
        check(feed.participant(2000) == row && feed.participant(92000) == null)
        check(feed.offersBanner(990))
        feed.dismissed = feed.mine
        check(!feed.offersBanner(2000) && feed.participant(2000) == row)
        feed.board = race.copy(disconnected = true)
        check(feed.participant(2000) == null)
        feed.board = race.copy(expiresAt = 2000)
        check(feed.participant(2000) == null)
    }
}
