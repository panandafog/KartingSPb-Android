import Foundation
import KartingCore

// KartingCore 0.20.1 requires a nonempty driver cell and a replay name. Some
// public Primo heats now publish only the kart number. Keep the compatibility
// token inside the bridge and never use it for pilot searches or attribution.
struct PrimoPublicArchive {
    private static let missing = UUID().uuidString
    let html: String
    private let eligible: Set<String>

    init(_ raw: String) {
        let output = NSMutableString(string: raw)
        var unnamed = Set<String>()
        var seen = Set<String>()
        var duplicates = Set<String>()
        for table in ArchiveHTML.matches(#"(?is)<table\b[^>]*>.*?</table>"#, in: raw).reversed() {
            guard let body = ArchiveHTML.group(0, of: table, in: raw) else { continue }
            let columns = PrimoHTML.cells("th", in: body)
            guard let driver = columns.firstIndex(of: "Driver"), let kart = columns.firstIndex(of: "Kart"),
                  columns.contains("Best lap") else { continue }
            for tr in ArchiveHTML.matches(#"(?is)<tr\b[^>]*>.*?</tr>"#, in: body).reversed() {
                guard let row = ArchiveHTML.group(0, of: tr, in: body) else { continue }
                let cells = ArchiveHTML.matches(#"(?is)<td\b[^>]*>(.*?)</td>"#, in: row)
                guard cells.count == columns.count, let identity = ArchiveHTML.group(1, of: cells[driver], in: row),
                      let kartCell = ArchiveHTML.group(1, of: cells[kart], in: row) else { continue }
                let number = ArchiveHTML.plainText(kartCell)
                guard let id = Int(number), id > 0 else { continue }
                if !seen.insert(number).inserted { duplicates.insert(number) }
                guard PrimoHTML.value(ArchiveHTML.plainText(identity)) == nil else { continue }
                unnamed.insert(number)
                var range = cells[driver].range(at: 1)
                range.location += table.range.location + tr.range.location
                output.replaceCharacters(in: range, with: Self.missing)
            }
        }
        html = output as String
        eligible = unnamed.subtracting(duplicates)
    }

    static func pilot(_ name: String?) -> String? { name == missing ? nil : name }

    struct Identity: Encodable {
        let id, start: Int
        let rows: [PrimoArchiveIdentity.Row]

        init(_ session: PrimoArchiveParser.Session) {
            let identity = PrimoArchiveIdentity(session)
            id = identity.id
            start = identity.start
            rows = identity.rows.filter { pilot($0.name) != nil }
        }
    }

    func results(id: Int, replay: String?) throws -> HeatDetails {
        try PrimoArchiveParser.results(html, id: id, replay: replay.map { normalize(Data($0.utf8)) })
    }

    private func normalize(_ data: Data) -> Data {
        guard !eligible.isEmpty, var root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              var frames = root["frames"] as? [[String: Any]] else { return data }
        // Only a unique kart within this heat can carry anonymous timing.
        // A named occupant or two simultaneous rows make that number ambiguous.
        var candidates = eligible
        var previous: [String: (number: Int, time: String?)] = [:]
        for frame in frames {
            guard let rows = frame["rows"] as? [[String: Any]] else { return data }
            var seen = Set<String>()
            for row in rows {
                guard let number = row["kart_no"] as? String, candidates.contains(number) else { continue }
                let name = (row["driver"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                if !seen.insert(number).inserted || PrimoHTML.value(name) != nil { candidates.remove(number) }
                guard let lap = row["laps"] as? Int else { continue }
                let time = row["last_lap"] as? String
                if let old = previous[number], lap < old.number ||
                    (lap == old.number && old.time != nil && time != nil && old.time != time) {
                    candidates.remove(number)
                }
                previous[number] = (lap, time)
            }
        }
        guard !candidates.isEmpty else { return data }
        for index in frames.indices {
            guard var rows = frames[index]["rows"] as? [[String: Any]] else { return data }
            for i in rows.indices {
                if let number = rows[i]["kart_no"] as? String, candidates.contains(number) {
                    rows[i]["driver"] = Self.missing
                }
            }
            frames[index]["rows"] = rows
        }
        root["frames"] = frames
        return (try? JSONSerialization.data(withJSONObject: root)) ?? data
    }
}
