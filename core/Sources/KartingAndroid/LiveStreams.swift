import Foundation
import KartingCore

private struct Board: Encodable {
    struct Row: Encodable {
        let id: String
        let position: Int?
        let name: String?
        let kart: String?
        let laps: Int?
        let best: Int?
        let last: Int?
        let gap: String?
        let publicID: Int?
        let person: String?
    }

    let raceID: String?
    let title: String
    let phase: String?
    let lastPassing: Double?
    let expiresAt: Double?
    let rows: [Row]

    init(race: LiveRace, track: RaceTrack, direct: Bool) {
        raceID = race.id
        title = race.name
        phase = direct ? race.flag?.rawValue.uppercased() : nil
        expiresAt = race.timingExpiresAt.map { $0.timeIntervalSince1970 * 1000 }
        lastPassing = (race.lastPassingAt ?? race.lastNewLap).map { $0.timeIntervalSince1970 * 1000 }
        rows = race.drivers.map { driver in
            let gap: String? = switch driver.leaderGap {
            case .milliseconds(let ms): "+" + liveLapTime(ms)
            case .laps(let laps): "+\(laps) кр."
            default: nil
            }
            return Row(id: driver.id, position: driver.position, name: driver.name, kart: driver.kart, laps: driver.laps,
                       best: driver.bestLap, last: driver.lastLap, gap: gap,
                       publicID: direct ? nil : driver.archiveReference(on: track)?.id,
                       person: direct ? ActivityBoxPilotIdentity.id(driver.activityBoxPersonID) : nil)
        }
    }
}

// One state per socket. The JVM sends opaque subscription numbers, never native pointers.
final class LiveStreams: @unchecked Sendable {
    static let shared = LiveStreams()
    private let lock = NSLock()
    private var archive: [Int: TimingLiveState] = [:]
    private var directRaces: [Int: LiveRace] = [:]

    func apply(_ text: String, stream: Int, track: RaceTrack, direct: Bool) throws -> Data {
        guard stream > 0 else { throw ArchiveError.format }
        let race: LiveRace = try lock.withLock {
            if direct {
                guard track.usesActivityBox, let snapshot = ActivityBoxLiveSnapshot.decode(Data(text.utf8)) else {
                    throw ArchiveError.format
                }
                let race = snapshot.race(at: Date(), previous: directRaces[stream])
                directRaces[stream] = race
                return race
            }
            guard let race = archive[stream, default: TimingLiveState(track: track)].apply(text, now: Date()) else {
                throw ArchiveError.format
            }
            return race
        }
        return try JSONEncoder().encode(Board(race: race, track: track, direct: direct))
    }

    func close(_ stream: Int) {
        lock.withLock {
            archive[stream] = nil
            directRaces[stream] = nil
        }
    }
}

@_cdecl("karting_close_stream")
public func closeStream(_ id: Int64) {
    LiveStreams.shared.close(Int(id))
}
