import Foundation
import KartingCore

struct PrimoInput: Decodable {
    enum Operation: String, Decodable { case sources, results, records, kartPage }
    let operation: Operation
    let heat: Int?
    let html: String?
    let replay: String?
    let widget: String?
    let start: Double?
    let cursor: Int?
    let samples: [Sample]?

    struct Sample: Codable {
        let kart: Int
        let heat: Int
        let time: Int
    }

    private struct Group: Encodable {
        let archive: Bool
        let title: String?
        let subtitle: String?
        let rows: [PublicRecordGroup.Record]
    }

    func response() throws -> Data {
        let encoder = JSONEncoder()
        switch operation {
        case .sources:
            var sources = ["widget": PrimoRecordsParser.widget, "archive": PrimoArchiveParser.url]
            if let heat, heat > 0 { sources["replay"] = PrimoArchiveParser.replayURL(heat) }
            return try encoder.encode(sources)
        case .results:
            guard let heat, heat > 0, let html else { throw ArchiveError.format }
            let details = try PrimoArchiveParser.results(html, id: heat, replay: replay.map { Data($0.utf8) })
            return try encoder.encode(resultsForDisplay(details.drivers))
        case .records:
            var groups = widget.map(PrimoRecordsParser.parseWidget) ?? []
            if let html, let records = PrimoRecordsParser.parseHallOfFame(html) { groups.append(records) }
            return try encoder.encode(groups.map {
                let archive = $0.source == .kartCenterArchive
                return Group(archive: archive, title: archive ? nil : $0.title, subtitle: $0.subtitle, rows: $0.records)
            })
        case .kartPage:
            return try kartPage()
        }
    }

    private func kartPage() throws -> Data {
        struct Kart: Encodable { let number, count, best, average: Int }
        struct Page: Encodable { let next: Int?; let url: URL?; let samples: [Sample]; let rows: [Kart] }
        guard let start, start > 0 else { throw ArchiveError.format }
        let date = Date(timeIntervalSince1970: start)
        let page = try html.map { try PrimoArchiveParser.sessions($0, before: cursor, from: date) } ?? []
        let next = page.last.map { Int($0.start.timeIntervalSince1970) }
        let url = html == nil || next != nil ? PrimoArchiveParser.historyURL(before: next, from: date) : nil
        var accumulated = samples ?? []
        for kart in PrimoArchiveParser.kartRankings(page) {
            for result in kart.sample?.results ?? [] {
                accumulated.append(Sample(kart: kart.id.id, heat: result.heat.id, time: result.lapTime))
            }
        }
        let rows = Dictionary(grouping: accumulated, by: \.kart).compactMap { number, results -> Kart? in
            let sample = KartLapSample(results: results.map {
                let heat = HeatSummary(id: $0.heat, name: "", date: "", time: "", driverCount: nil, source: .kartCenterArchive)
                return TimingProfileResult(id: heat.id, heat: heat, lapTime: $0.time, date: nil, when: "",
                                           counterpart: nil, counterpartName: nil)
            })
            guard let best = sample.results.map(\.lapTime).min(), let average = sample.averageLap else { return nil }
            return Kart(number: number, count: sample.heatCount, best: best, average: average)
        }
        return try JSONEncoder().encode(Page(next: next, url: url, samples: accumulated, rows: rows))
    }
}
