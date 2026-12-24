import Foundation
import KartingCore

private struct Summary: Encodable {
    let id: String
    let name: String?
    let start: Double?
    let best: String?
    let position: Int?
    let winner: String?
    let winnerPersonId: String?

    init(_ race: ActivityBoxRaceSummary) {
        id = race.id
        name = race.name
        start = race.startedAt?.timeIntervalSince1970
        best = race.personalBestTime
        position = race.finishPosition
        winner = race.winnerName
        winnerPersonId = race.winnerPilotID
    }
}

private struct ProtocolInput: Decodable {
    let race: ActivityBoxRaceSummary
    let session: String?
    let history: String?
    let laps: String?

    func results() throws -> RaceReport {
        let primary = session.map { Data($0.utf8) }
        let details = history.map { Data($0.utf8) }
        let source: Data
        if let primary, ActivityBoxRaceParser.hasParticipants(primary) {
            source = primary
        } else if let details, ActivityBoxRaceParser.historyRoster(in: details, raceID: race.id) != nil {
            source = details
        } else if let primary,
                  (try? JSONDecoder().decode([ActivityBoxRaceParser.Participant].self, from: primary))?.isEmpty == true {
            return RaceReport(HeatDetails())
        } else {
            throw ArchiveError.format
        }
        let heat = try ActivityBoxRaceParser.details(race, results: source, laps: laps.map { Data($0.utf8) },
                                                      history: source == details ? nil : details)
        let personalID = race.personalDriver(in: heat)
        var report = RaceReport(heat)
        for index in report.rows.indices { report.rows[index].personal = heat.drivers[index].id == personalID }
        return report
    }
}

private struct ProtocolLinks: Decodable {
    struct Row: Decodable {
        struct Lap: Decodable { let number: Int; let milliseconds: Int; let counted: Bool }
        let name: String
        let nickname: String?
        let position: String
        let kart: String?
        let best: String?
        let publicID: Int?
        let laps: [Lap]

        func driver(track: RaceTrack) -> DriverResult {
            let profile = publicID.flatMap { TimingProfileReference(track: track, kind: .driver, id: $0) }
            let times = laps.enumerated().map { index, lap in
                LapResult(id: index, number: lap.number, time: lap.milliseconds, countsForRace: lap.counted)
            }
            return DriverResult(id: 0, position: position, name: name, kart: kart, laps: times.count, bestLap: best,
                                nickname: nickname, profile: profile, lapResults: times)
        }
    }

    let drivers: [Row]
    let rosters: [[Row]]
    let aligned: Set<Int>

    func matches(track: RaceTrack) -> [Int?] {
        let finishes = drivers.indices.reduce(into: [Int: PilotRaceMatch.Finish]()) {
            $0[$1] = PilotRaceMatch.Finish(drivers[$1].driver(track: track))
        }
        let archive = rosters.map { rows in rows.map { $0.driver(track: track) } }
        let links = PilotRaceMatch.resolve(finishes, in: archive, on: track, alignedStarts: aligned)
        return drivers.indices.map { links[$0]?.profile?.id }
    }
}

struct LiveLinks: Decodable {
    struct Board: Decodable {
        struct Row: Decodable {
            let id: String
            let name: String
            let kart: String?
            let best: Int?
            let last: Int?
            let laps: Int?
            let person: String?
        }
        let id: String
        let rows: [Row]

        var race: LiveRace {
            LiveRace(id: id, name: "", drivers: rows.map {
                LiveDriver(id: $0.id, name: $0.name, kart: $0.kart, laps: $0.laps, lastLap: $0.last, bestLap: $0.best,
                           activityBoxPersonID: $0.person)
            })
        }
    }

    let primary: Board
    let secondary: Board

    func matches(track: RaceTrack) -> [String: Int] {
        let race = primary.race
        var links = LiveBoardLinks()
        links.update(primary: race, secondary: secondary.race, track: track)
        return race.drivers.reduce(into: [:]) { result, driver in
            result[driver.id] = links.pilot(for: driver, in: race.id)?.reference.id
        }
    }
}

func decodeActivityBox(_ data: Data, kind: Input, track: RaceTrack) throws -> Data {
    guard track.usesActivityBox else { throw ArchiveError.format }
    let decoder = JSONDecoder()
    let encoder = JSONEncoder()
    switch kind {
    case .boxHistory:
        return try encoder.encode(ActivityBoxRaceSummary.decodeList(data).map(Summary.init))
    case .boxResults:
        return try encoder.encode(decoder.decode(ProtocolInput.self, from: data).results())
    case .protocolLinks:
        return try encoder.encode(decoder.decode(ProtocolLinks.self, from: data).matches(track: track))
    case .liveLinks:
        return try encoder.encode(decoder.decode(LiveLinks.self, from: data).matches(track: track))
    case .liveConfiguration:
        struct Input: Decodable { let venue: String; let settings: String }
        let input = try decoder.decode(Input.self, from: data)
        return try encoder.encode(ActivityBoxLiveConfiguration(settings: Data(input.settings.utf8), venue: input.venue))
    default:
        throw ArchiveError.format
    }
}
