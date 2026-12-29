import Foundation
import KartingCore

// Drive keeps its public board for timing and identity. The secondary connection
// can confirm a heat and a marked passing, never supply a public driver ID.
final class DriveCaution: @unchecked Sendable {
    private struct Input: Decodable {
        let frame: String?
        let packet: Data?
        let board: LiveLinks.Board?
    }

    private struct Passing: Encodable {
        let heat: String
        let passing: Int64
        let yellow: Bool
        let matched: Bool
    }

    private struct State {
        var id: String?
        var generation = 0
        var ended = false
        var drivers: [String: LiveDriver] = [:]
        var links = LiveBoardLinks()

        var heat: String? {
            id.map { generation == 0 ? $0 : "\($0)#\(generation)" }
        }

        // Kart Chrono sends incremental result changes. Only the fields used
        // by LiveBoardLinks are relevant to the auxiliary stream.
        mutating func apply(_ frame: [String: Any]) {
            let clear = frame["command"] as? String == "clear"
            let incoming = frame["111"] as? String
            if clear || (incoming != nil && incoming != id) {
                if clear && id != nil { generation += 1 }
                id = nil
                ended = false
                drivers.removeAll()
                links = LiveBoardLinks()
            }
            if let incoming, !incoming.isEmpty { id = incoming }
            if let flag = frame["106"] as? Int { ended = flag == 2 || flag == 3 }

            var removed = frame["removeCompetitors"] as? [Int] ?? []
            if let replacements = frame["replaceCompetitors"] as? [[String: Any]] {
                removed += replacements.compactMap { $0["oldCompetitorId"] as? Int }
            }
            if !removed.isEmpty { links = LiveBoardLinks() }
            for key in removed { drivers.removeValue(forKey: String(key)) }
            for (key, fields) in frame["results"] as? [String: [String: Any]] ?? [:] {
                var row = drivers[key] ?? LiveDriver(id: key)
                if let kart = fields["3"] {
                    if let number = kart as? Int { row.kart = number > 0 ? String(number) : nil }
                    else { row.kart = kart as? String }
                }
                if let name = fields["4"] as? String { row.name = ArchiveHTML.plainText(name) }
                if let best = fields["6"] as? Int { row.bestLap = best > 0 ? best : nil }
                if let last = fields["10"] as? Int { row.lastLap = last > 0 ? last : nil }
                if let laps = fields["13"] as? Int { row.laps = laps >= 0 ? laps : nil }
                drivers[key] = row
            }
        }

        mutating func matches(_ board: LiveLinks.Board?) -> Bool {
            guard !ended, let board, let heat else {
                links = LiveBoardLinks()
                return false
            }
            let race = LiveRace(id: heat, name: "", drivers: Array(drivers.values))
            links.update(primary: race, secondary: board.race, track: .drive)
            return links.heatID == board.id && links.count > 0
        }
    }

    private static let shared = DriveCaution()
    private let lock = NSLock()
    private var streams: [Int: State] = [:]

    static func close(_ stream: Int) {
        shared.lock.withLock { shared.streams[stream] = nil }
    }

    static func decode(_ data: Data, stream: Int) throws -> Data {
        let input = try JSONDecoder().decode(Input.self, from: data)
        if let text = input.frame {
            guard input.packet == nil,
                  let frame = try JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any] else {
                throw ArchiveError.format
            }
            shared.lock.withLock { shared.streams[stream, default: State()].apply(frame) }
            return Data("{}".utf8)
        }
        let header = Data("BINLAPS:".utf8)
        guard let packet = input.packet, packet.starts(with: header),
              let latest = KartChronoParser.latestPassing(packet.dropFirst(header.count)),
              let stamp = Int64(exactly: (latest.date.timeIntervalSince1970 * 1000).rounded()) else {
            return Data("{}".utf8)
        }
        let value: Passing? = shared.lock.withLock {
            guard let heat = shared.streams[stream]?.heat else { return nil }
            let matched = shared.streams[stream]?.matches(input.board) == true
            return Passing(heat: heat, passing: stamp, yellow: latest.underYellow, matched: matched)
        }
        guard let value else { return Data("{}".utf8) }
        return try JSONEncoder().encode(value)
    }
}
