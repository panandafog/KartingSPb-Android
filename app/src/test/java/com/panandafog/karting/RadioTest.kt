package com.panandafog.karting

import org.junit.Test

class RadioTest {
    @Test fun languageCanDifferFromInterfaceAndResetsOnlyTheVoice() {
        val russian = java.util.Locale.forLanguageTag("ru-RU")
        val english = java.util.Locale.US
        check(VoiceOptions().locale(russian) == russian)
        check(VoiceOptions().locale(java.util.Locale.FRANCE) == english)
        val options = VoiceOptions("en", "selected", 120)
        check(options.locale(russian) == english && options.changeLanguage("en") == options)
        val changed = options.changeLanguage("ru")
        check(changed.voice.isEmpty() && changed.speed == 120 && changed.locale(english) == russian)
    }

    private val driver = LiveRow("12", "A", "3", 1, 2, 33000, 33025, person = "101")
    private val board = Board("Heat", listOf(driver), null, phase = BoxPhase.RUNNING, raceID = "7", received = 1000)
    private val options = RadioOptions()
    private val target = DisplayTarget(Club.PREMIUM, board, driver)

    @Test fun threeHoursOfValidFramesRenewOnlyFiniteLeasesAndStillFinish() {
        val tracker = RaceTracker(target)
        val lease = RaceCpuLease()
        var expires = 0L
        repeat(3 * 3600) { second ->
            val now = second * 1000L + board.received
            if (lease.shouldAcquire(expires > now, now)) {
                if (second > 0) check(expires > now)
                expires = now + lease.duration
            }
            if (second % 30 == 0) {
                val next = driver.copy(laps = driver.laps + second / 30)
                check(tracker.update(board.copy(rows = listOf(next), received = now), now) == RaceUpdate.CURRENT)
            }
        }
        check(expires - 3 * 3600_000L in 1..lease.duration)
        check(lease.shouldAcquire(held = false, now = 3 * 3600_000L + 1))
        val finish = tracker.board.copy(received = 3 * 3600_000L + 2, state = BoxPhase.FINISHED, phase = BoxPhase.FINISHED)
        check(tracker.update(finish, finish.received) == RaceUpdate.FINISH)
    }

    @Test fun aReusedHeatNumberDoesNotKeepTheOldDisplayOrBannerDismissal() {
        val first = board.copy(actualStart = 1000)
        val second = board.copy(actualStart = 2000)
        val old = target.copy(initial = first)
        check(old.resolve(board) == driver && old.resolve(second) == null)
        val feed = ClubFeed()
        feed.board = second
        feed.mine = target.copy(initial = second)
        feed.dismissed = old
        check(feed.offersBanner(second.received))
    }

    @Test fun noComparisonsOrPersonalBestAnnouncementsByDefault() {
        check(options.position && options.time && !options.delta && !options.records)
        val radio = LapRadio(Club.PREMIUM)
        check(radio.step(board, driver, options) == null)
        val next = driver.copy(laps = 3, last = 32700, best = 32700)
        check(radio.step(board.copy(received = 34000), next, options)?.record == false)
    }

    @Test fun afterAMissedLapUseOnlyThePreviousTimePublishedByTheBoard() {
        val custom = options.copy(delta = true)
        val current = driver.copy(laps = 4, last = 32000, best = 32000)
        fun missed(previous: Int?): RadioCue {
            val radio = LapRadio(Club.PREMIUM)
            check(radio.step(board, driver, custom) == null)
            return checkNotNull(radio.step(board.copy(received = 66000), current.copy(publishedPrevious = previous), custom))
        }
        val cue = missed(32500)
        check(cue.previous == 32500)
        check("Faster by 0 point 5" in EngineerPhrases(custom, false).message(current, cue))
        check(missed(null).previous == null && missed(0).previous == null)
    }

    @Test fun automaticStartRequiresActualProgressOnASnapshot() {
        val policy = RaceVoicePolicy()
        val active = board.copy(state = BoxPhase.SNAPSHOT, phase = BoxPhase.SNAPSHOT,
            rows = listOf(driver.copy(currentLapTime = 2600)), supportsLapProgress = true)
        fun starts(input: Board, headphones: Boolean = true) = policy.mode(
            VoiceMode.OFF, options, Club.PREMIUM, input, 1500) { headphones } == VoiceMode.AUTOMATIC
        check(active.canSelectVoice(1500) && starts(active))
        check(!starts(active, headphones = false))
        check(!starts(active.copy(supportsLapProgress = false)))
        check(!starts(active.copy(state = BoxPhase.PAUSED)))
        check(!starts(active.copy(disconnected = true)))
        check(!starts(active.copy(expiresAt = 1400)))
    }

    @Test fun changesUseTheLastAnnouncedPositionAndOnlyFreshPublishedGaps() {
        val radio = LapRadio(Club.PREMIUM)
        val custom = options.copy(frequency = 2, positionChange = true, ahead = true, behind = true)
        fun update(stamp: Long, lap: Int, place: Int) = radio.step(board.copy(received = stamp),
            driver.copy(laps = lap, position = place, ahead = 450, behind = 380), custom)
        check(update(1_000, 1, 6) == null)
        check(update(33_000, 2, 5) == null)
        val call = checkNotNull(update(66_000, 3, 4))
        check(call.oldPosition == 6 && call.ahead == 450 && call.behind == 380)
        check(update(156_000, 6, 2) == null)
        check(update(188_000, 7, 3) == null)
        check(update(220_000, 8, 4)?.oldPosition == 2)
    }

    @Test fun manualSelectionChecksTheFreshRowAndRejectsChangedRaces() {
        val updated = driver.copy(laps = 3, last = 32123)
        val next = board.copy(rows = listOf(updated), received = 31000)
        val picked = checkNotNull(target.refreshed(next, 31000, voice = true))
        check(picked.driver == updated && picked.initial == next)
        check(target.refreshed(next.copy(raceID = "8"), 31000, true) == null)
        check(target.refreshed(next.copy(rows = listOf(updated.copy(kart = "4"))), 31000, true) == null)
        check(target.refreshed(next.copy(rows = listOf(updated.copy(name = "B"))), 31000, true) == null)
        check(target.refreshed(next.copy(rows = listOf(updated, updated)), 31000, true) == null)
        check(target.refreshed(next.copy(disconnected = true), 31000, true) == null)
        check(target.refreshed(next, 130000, true) == null)
        val finish = next.copy(state = BoxPhase.FINISHED)
        check(target.refreshed(finish, 31000, true) == null)
        check(target.refreshed(finish, 31000, false)?.driver == updated)
        check(!next.copy(state = BoxPhase.WAITING).canSelectVoice(31000))
        check(!next.copy(state = BoxPhase.PAUSED).canSelectVoice(31000))
        check(next.copy(state = BoxPhase.SNAPSHOT, lastPassing = 30000).canSelectVoice(31000))
    }

    @Test fun disablingAnnouncementsBlocksBothStartModes() {
        check(options.voiceEnabled)
        for (mode in VoiceMode.entries) {
            check(RaceVoicePolicy().mode(mode, options.copy(voiceEnabled = false), Club.PREMIUM,
                board, 1000) { true } == VoiceMode.OFF)
        }
    }

    @Test fun briefRosterGapRetainsOnlyTheSameDriverForTenSeconds() {
        val missing = board.copy(rows = emptyList())
        val tracker = RaceTracker(target)
        check(tracker.update(missing, 2000) == RaceUpdate.LOST)
        check(tracker.update(missing, 5000) == RaceUpdate.LOST)
        check(!tracker.missingExpired(11999))
        check(tracker.update(board, 11999) == RaceUpdate.CURRENT)
        check(!tracker.missingExpired(12000))
        check(tracker.update(missing, 13000) == RaceUpdate.LOST)
        check(tracker.update(board, 23000) == RaceUpdate.END)
        val changed = listOf(missing.copy(raceID = "8"), missing.copy(state = BoxPhase.STOPPED),
            missing.copy(state = BoxPhase.WAITING), board.copy(rows = listOf(driver, driver)),
            board.copy(rows = listOf(driver.copy(id = "99", person = "102"))))
        for (next in changed) check(RaceTracker(target).update(next, 2000) == RaceUpdate.END)
    }

    @Test fun aStartPublishedAfterJoiningCannotBeReplacedAfterAPartialFrame() {
        val tracker = RaceTracker(target)
        check(tracker.update(board.copy(actualStart = 100), 2000) == RaceUpdate.CURRENT)
        check(tracker.update(board, 2100) == RaceUpdate.CURRENT)
        check(tracker.update(board.copy(actualStart = 200), 2200) == RaceUpdate.END)
    }

    @Test fun delayedFramesCannotEndTheSessionOrRewindTheCounter() {
        val tracker = RaceTracker(target)
        val latest = board.copy(received = 2000, rows = listOf(driver.copy(laps = 3)))
        check(tracker.update(latest, 2000) == RaceUpdate.CURRENT)
        check(tracker.update(board.copy(state = BoxPhase.FINISHED), 2100) == RaceUpdate.IGNORED)
        check(tracker.board === latest && !tracker.lost)
        check(tracker.update(board.copy(rows = emptyList()), 2200) == RaceUpdate.IGNORED)
        check(!tracker.lost && !tracker.missingExpired(14000))
        check(tracker.update(latest.copy(state = BoxPhase.FINISHED), 2400) == RaceUpdate.FINISH)
    }

    @Test fun missingLapCountDoesNotLookLikeARestart() {
        val tracker = RaceTracker(target)
        val partial = board.copy(rows = listOf(driver.copy(laps = 0, hasLapCount = false)))
        check(tracker.update(partial, 2000) == RaceUpdate.CURRENT)
        check(tracker.driver.laps == driver.laps)
        check(tracker.update(board.copy(rows = listOf(driver.copy(laps = 0))), 2100) == RaceUpdate.END)
    }

    @Test fun aLateFinishCannotOverrideANewerPartialRoster() {
        val tracker = RaceTracker(target)
        check(tracker.update(board.copy(rows = emptyList(), received = 3000), 3000) == RaceUpdate.LOST)
        check(tracker.update(board.copy(state = BoxPhase.FINISHED, received = 2000), 3500) == RaceUpdate.IGNORED)
        check(tracker.lost && tracker.board === board)
        check(tracker.update(board.copy(received = 4000), 4000) == RaceUpdate.CURRENT)
    }

    @Test fun timingAndCounterInSeparateFramesDoNotOverrideTheLastSettledLap() {
        fun frame(count: Int, time: Int) = """{"S":1,"T":1,"D":[{"D":12,"P":1,"K":"3","T":$time,"L":$count}]}"""
        for (timeFirst in listOf(false, true)) {
            TimingStream("premium", direct = true).use { stream ->
                val radio = LapRadio(Club.PREMIUM)
                val first = checkNotNull(stream.apply(frame(2, 33025)))
                val before = first.rows.single()
                check(radio.step(first, before, options) == null)
                val partial = checkNotNull(stream.apply(if (timeFirst) frame(2, 32000) else frame(3, 33025)))
                val row = partial.rows.single()
                if (timeFirst) check(!row.crossedSince(before, Club.PREMIUM))
                else check(row.settledAfter(before).last == null)
                val full = checkNotNull(stream.apply(frame(3, 32000)))
                val settled = full.rows.single().settledAfter(before)
                check(settled.last == 32000 && settled.publishedPrevious == null)
                check(radio.step(full, settled, options)?.previous == 33025)
            }
        }
        check(driver.copy(laps = 3, publishedPrevious = driver.last).settledAfter(driver).last == driver.last)
    }

    @Test fun splitFramesNeverReadBackTheOldTime() {
        val count = driver.copy(laps = 3)
        val time = count.copy(last = 32220, position = 2)
        for (club in listOf(Club.PREMIUM, Club.PRIMO)) {
            check(count.crossedSince(driver, club))
            check(count.settledAfter(driver).last == null)
            check(!time.crossedSince(count, club))
            check(time.settledAfter(driver) == time)
        }
        val apex = driver.copy(hasLapCount = false, passing = 100L)
        check(apex.copy(passing = 200L).crossedSince(apex, Club.PRIMO))
        check(!apex.copy(last = 30000).crossedSince(apex, Club.PRIMO))
    }

    @Test fun debugWaitDoesNotJoinTheCurrentHeatOnReconnect() {
        check(!board.isNextHeat(board, 1000))
        check(!board.isNextHeat(board.copy(disconnected = true), 1000))
        check(!board.copy(raceID = "8", disconnected = true).isNextHeat(board, 1000))
        check(board.copy(raceID = "8").isNextHeat(board, 1000))
        check(board.copy(actualStart = 200).isNextHeat(board.copy(actualStart = 100), 1000))
    }

    @Test fun noReplayOrDuplicateFinish() {
        val withRecords = options.copy(records = true)
        val radio = LapRadio(Club.PREMIUM)
        check(radio.step(board, driver, withRecords) == null)
        val next = driver.copy(laps = 3, last = 32700, best = 32700)
        val lap = board.copy(remaining = 1, received = 34000)
        check(radio.step(lap, next, withRecords) == RadioCue(false, true, 33025, 1))
        check(radio.step(lap, next, withRecords) == null)
        val finish = lap.copy(state = BoxPhase.FINISHED)
        check(radio.step(finish, next, withRecords)?.finish == true)
        check(radio.step(finish, next, withRecords) == null)
    }

    @Test fun defaultsWaitForHeadphonesAndKeepTheSessionOnUnplug() {
        val policy = RaceVoicePolicy()
        check(options.automaticStart && options.headphones && options.background)
        fun mode(current: VoiceMode, connected: Boolean) =
            policy.mode(current, options, Club.PREMIUM, board, 1000) { connected }
        check(mode(VoiceMode.OFF, false) == VoiceMode.OFF)
        check(mode(VoiceMode.OFF, true) == VoiceMode.AUTOMATIC)
        check(mode(VoiceMode.AUTOMATIC, false) == VoiceMode.AUTOMATIC)
        check(policy.mode(VoiceMode.OFF, options.copy(headphones = false), Club.PREMIUM, board, 1000) { false } == VoiceMode.AUTOMATIC)
    }

    @Test fun manualVoiceIsIndependentOfAutomaticStart() {
        val manual = options.copy(automaticStart = false, background = false)
        check(!manual.requiresHeadphones && manual.headphones)
        check(manual.copy(automaticStart = true).requiresHeadphones)
        val policy = RaceVoicePolicy()
        fun mode(current: VoiceMode) = policy.mode(current, manual, Club.PREMIUM, board, 1000) { true }
        check(mode(VoiceMode.OFF) == VoiceMode.OFF)
        check(mode(VoiceMode.AUTOMATIC) == VoiceMode.OFF)
        check(mode(VoiceMode.MANUAL) == VoiceMode.MANUAL)
        val radio = LapRadio(Club.PREMIUM)
        check(radio.step(board, driver, manual) == null)
        check(radio.step(board.copy(received = 34000), driver.copy(laps = 3), manual) != null)
    }

    @Test fun stoppingVoiceBlocksOnlyThisHeatAndClub() {
        val policy = RaceVoicePolicy()
        policy.stop(target)
        fun mode(next: Board, club: Club = Club.PREMIUM) =
            policy.mode(VoiceMode.OFF, options, club, next, next.received) { true }
        check(mode(board.copy(rows = listOf(driver.copy(laps = 4)))) == VoiceMode.OFF)
        check(mode(board, Club.REVO) == VoiceMode.AUTOMATIC)
        check(mode(board.copy(raceID = "8")) == VoiceMode.AUTOMATIC)
        policy.resume(Club.PREMIUM)
        check(mode(board) == VoiceMode.AUTOMATIC)
        check(mode(board.copy(disconnected = true)) == VoiceMode.OFF)
        check(mode(board.copy(state = BoxPhase.FINISHED)) == VoiceMode.OFF)
    }

    @Test fun silenceWhenPausedOrReconnected() {
        val radio = LapRadio(Club.PREMIUM)
        check(radio.step(board, driver, options) == null)
        check(radio.step(board.copy(state = BoxPhase.PAUSED), driver.copy(laps = 3), options) == null)
        check(radio.step(board.copy(received = 92000), driver.copy(laps = 4), options) == null)
        check(radio.step(board.copy(received = 93000), driver.copy(laps = 5), options.copy(frequency = 2)) == null)
    }

    @Test fun disconnectAndScopeChanges() {
        val tracker = RaceTracker(target)
        check(board.trackable(1001) && !board.copy(state = BoxPhase.FINISHED).trackable(1001))
        check(tracker.update(board.copy(disconnected = true), 1010) == RaceUpdate.LOST)
        check(tracker.update(board, 92000) == RaceUpdate.LOST)
        check(tracker.update(board, 2000) == RaceUpdate.CURRENT)
        check(tracker.update(board.copy(raceID = "9"), 2001) == RaceUpdate.END)
        check(tracker.update(board.copy(rows = listOf(driver.copy(kart = "8"))), 2002) == RaceUpdate.END)
        check(tracker.update(board.copy(rows = listOf(driver.copy(person = "102"))), 2002) == RaceUpdate.END)
        check(tracker.update(board.copy(state = BoxPhase.FINISHED), 2003) == RaceUpdate.FINISH)
    }
}
