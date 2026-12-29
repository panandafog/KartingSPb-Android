import Foundation
import KartingCore

struct RadioInput: Decodable {
    let state: RaceRadio?
    let phase: String
    let received: Double
    let laps: Int?
    let passing: Double?
    let last: Int?
    let best: Int?
    let previous: Int?
    let remaining: Int?
    let frequency: Int
    let records: Bool
    let warnings: Bool

    func response() throws -> Data {
        struct Output: Encodable {
            let state: RaceRadio
            let cue: RaceRadio.Cue?
        }
        guard let phase = LiveRace.Phase(rawValue: phase.lowercased()) else { throw ArchiveError.format }
        var radio = state ?? RaceRadio()
        let row = LiveDriver(id: "", laps: laps, lastLap: last, bestLap: best, previousLap: previous,
                             lapStartedAt: passing.map { Date(timeIntervalSince1970: $0 / 1000) })
        let cue = radio.next(driver: row, phase: phase, remaining: remaining,
                             at: Date(timeIntervalSince1970: received / 1000), frequency: frequency,
                             records: records, warnings: warnings)
        return try JSONEncoder().encode(Output(state: radio, cue: cue))
    }
}
