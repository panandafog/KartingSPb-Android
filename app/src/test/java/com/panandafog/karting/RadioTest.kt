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
