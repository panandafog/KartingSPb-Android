import Foundation
import KartingCore

private struct Metrics {
    var heat: LiveHeat?
    var estimates = LiveLapEstimates()
    var laps: [String: DriverDisplayLaps] = [:]
}

private struct Board: Encodable {
    struct Row: Encodable {
        let id: String
        let position: Int?
        let name: String?
        let kart: String?
        let laps: Int?
        let best: Int?
        let last: Int?
        let gap: Int?
        let gapLaps: Int?
        let interval: Int?
        let intervalLaps: Int?
        let previous: Int?
        let pits: Int?
        let average: Int?
        let delta: Int?
        let lapStart: Double?
        let passing: Double?
        let duration: Double?
        let publicID: Int?
        let person: String?
        let kartModel: String?
        let lapBeforePrevious: Int?
        let currentLapTime: Int?
        let sessionTime: Int?
        let pitTime: Int?
        let stint: Stint?
    }

    struct Stint: Encodable {
        let number: Int?
        let laps: Int?
        let average: Int?
        let best: Int?
    }

    let raceID: String?
    let localHeatKey: String?
    let title: String
    let phase: String?
    let lastPassing: Double?
    let expiresAt: Double?
    let rows: [Row]
    let state: String
    let started: Double?
    let actualStart: Double?
    let fastest: Int?
    var remaining: Int?
    var seconds: Int?
    var elapsed: Int?

    init(race: LiveRace, track: RaceTrack, direct: Bool, metrics: inout Metrics, now: Date) {
        let heat = LiveHeat(race)
        if metrics.heat != heat { metrics = Metrics(heat: heat) }
        metrics.estimates.update(race, at: now)
        let progressing = race.supportsLapProgress(at: now)
        let ids = Set(race.drivers.map(\.id))
        metrics.laps = metrics.laps.filter { ids.contains($0.key) }
        state = race.phase(at: now).rawValue.uppercased()
        fastest = race.fastestLap
        actualStart = race.startedAt?.timeIntervalSince1970
        started = actualStart ?? race.rankingSlot?.timeIntervalSince1970
        switch race.progress(at: now) {
        case .remainingLaps(let count, _): remaining = count
        case .remainingTime(let value): seconds = value
        case .elapsed(let value): elapsed = value
        case nil: break
        }
        raceID = race.id
        // The provider may reuse "0:<title>". Keep its ID for requests, but also
        // send the session boundary already used by the shared lap estimates.
        localHeatKey = race.sessionKey == race.id ? nil : race.sessionKey
        title = race.name
        phase = direct ? race.flag?.rawValue.uppercased() : nil
        expiresAt = race.timingExpiresAt.map { $0.timeIntervalSince1970 * 1000 }
        lastPassing = (race.lastPassingAt ?? race.lastNewLap).map { $0.timeIntervalSince1970 * 1000 }
        rows = race.drivers.map { driver in
            metrics.laps[driver.id, default: DriverDisplayLaps()].update(driver, at: now)
            var gap: Int?
            var gapLaps: Int?
            var interval: Int?
            var intervalLaps: Int?
            if case .milliseconds(let value) = driver.leaderGap { gap = value }
            if case .laps(let count) = driver.leaderGap { gapLaps = count }
            if case .milliseconds(let value) = driver.interval { interval = value }
            if case .laps(let count) = driver.interval { intervalLaps = count }
            let start = driver.lapStartedAt ?? metrics.estimates.initialLapStarts[driver.id]
            let duration = driver.estimatedLapDuration ?? metrics.estimates.typicalLapDuration
            return Row(id: driver.id, position: driver.position, name: driver.name, kart: driver.kart, laps: driver.laps,
                       best: driver.bestLap, last: driver.lastLap, gap: gap, gapLaps: gapLaps, interval: interval,
                       intervalLaps: intervalLaps, previous: metrics.laps[driver.id]?.previous, pits: driver.pitCount,
                       average: driver.averageLap, delta: metrics.laps[driver.id]?.delta,
                       lapStart: progressing ? start.map { $0.timeIntervalSince1970 * 1000 } : nil,
                       passing: driver.lapStartedAt.map { $0.timeIntervalSince1970 * 1000 },
                       duration: progressing ? duration.map { $0 * 1000 } : nil,
                       publicID: direct ? nil : driver.archiveReference(on: track)?.id,
                       person: direct ? ActivityBoxPilotIdentity.id(driver.activityBoxPersonID) : nil,
                       kartModel: driver.kartModel, lapBeforePrevious: driver.lapBeforePrevious,
                       currentLapTime: driver.currentLapTime, sessionTime: driver.sessionTime, pitTime: driver.pitTime,
                       stint: driver.stint.map { Stint(number: $0.number, laps: $0.laps, average: $0.averageLap, best: $0.bestLap) })
        }
    }
}

// One state per socket. The JVM sends opaque subscription numbers, never native pointers.
final class LiveStreams: @unchecked Sendable {
    static let shared = LiveStreams()
    private let lock = NSLock()
    private var metrics: [Int: Metrics] = [:]
    private var apex: [Int: ApexLiveState] = [:]
    private var polling: [Int: ApexLivePolling] = [:]
    private var archive: [Int: TimingLiveState] = [:]
    private var directRaces: [Int: LiveRace] = [:]

    func apply(_ text: String, stream: Int, track: RaceTrack, direct: Bool) throws -> Data {
        guard stream > 0 else { throw ArchiveError.format }
        let board: Board = try lock.withLock {
            let now = Date()
            let race: LiveRace
            if direct {
                guard track.usesActivityBox, let snapshot = ActivityBoxLiveSnapshot.decode(Data(text.utf8)) else {
                    throw ArchiveError.format
                }
                race = snapshot.race(at: now, previous: directRaces[stream])
                directRaces[stream] = race
            } else if track == .primo {
                guard let frame = apex[stream, default: ApexLiveState()].apply(text, receivedAt: now) else {
                    throw ArchiveError.format
                }
                race = frame
            } else if let frame = archive[stream, default: TimingLiveState(track: track)].apply(text, now: now) {
                race = frame
            } else {
                throw ArchiveError.format
            }
            return Board(race: race, track: track, direct: direct, metrics: &metrics[stream, default: Metrics()], now: now)
        }
        return try JSONEncoder().encode(board)
    }

    func poll(_ text: String, stream: Int) throws -> Data {
        struct Input: Decodable { let response: String? }
        struct Output: Encodable { let url: URL; let payload: String? }
        let input = try JSONDecoder().decode(Input.self, from: Data(text.utf8))
        return try lock.withLock {
            var state = polling[stream] ?? ApexLivePolling()
            let payload = try input.response.flatMap { try state.payload(from: $0) }
            let url = state.nextURL(at: Date())
            polling[stream] = state
            return try JSONEncoder().encode(Output(url: url, payload: payload))
        }
    }

    func close(_ stream: Int) {
        lock.withLock {
            metrics[stream] = nil
            apex[stream] = nil
            polling[stream] = nil
            archive[stream] = nil
            directRaces[stream] = nil
        }
    }
}

@_cdecl("karting_close_stream")
public func closeStream(_ id: Int64) {
    LiveStreams.shared.close(Int(id))
}
