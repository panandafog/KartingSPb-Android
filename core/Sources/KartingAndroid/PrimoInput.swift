import Foundation
import KartingCore

struct PrimoInput: Decodable {
    enum Operation: String, Decodable { case sources, results, records, kartPage, liveRequest, liveDetails }
    let operation: Operation
    let heat: Int?
    let html: String?
    let replay: String?
    let widget: String?
    let start: Double?
    let cursor: Int?
    let samples: [Sample]?
    let raceID: String?
    let driverID: String?
    let limit: Int?
    let laps: String?
    let info: String?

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
        case .liveRequest, .liveDetails:
            guard let driverID, let ref = PrimoLiveDriverReference(raceID: raceID, driverID: driverID),
                  !ref.raceID.isEmpty else { throw ArchiveError.format }
            if operation == .liveRequest {
                guard let limit else { throw ArchiveError.format }
                return try encoder.encode(PrimoLiveDetailsRequest(reference: ref, lapLimit: limit))
            }
            return try liveDetails(ref)
        case .sources:
            var sources = ["widget": PrimoRecordsParser.widget, "archive": PrimoArchiveParser.url]
            if let heat, heat > 0 { sources["replay"] = PrimoArchiveParser.replayURL(heat) }
            return try encoder.encode(sources)
        case .results:
            guard let heat, heat > 0, let html else { throw ArchiveError.format }
            let details = try PrimoPublicArchive(html).results(id: heat, replay: replay)
            return try encoder.encode(RaceReport(details))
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

    private func liveDetails(_ ref: PrimoLiveDriverReference) throws -> Data {
        struct Output: Encodable {
            let rows: [Driver]
            let pits: [PrimoLiveDriverDetails.PitStop]
            let member: String?
            let lapsAvailable: Bool
            let infoAvailable: Bool
        }
        let lapText = laps.flatMap { try? PrimoLiveDetailsRequest.response($0) }
        let infoText = info.flatMap { try? PrimoLiveDetailsRequest.response($0) }
        guard lapText != nil || infoText != nil else { throw ArchiveError.format }
        let data = PrimoLiveDriverDetails.parse(laps: lapText ?? "", info: infoText, reference: ref)
        let best = data.laps.compactMap(\.time).min().map(ArchiveTime.formatted)
        let result = DriverResult(id: 0, position: nil, name: "", kart: nil, laps: data.laps.count,
                                  bestLap: best, lapResults: data.laps)
        return try JSONEncoder().encode(Output(rows: resultsForDisplay([result]), pits: data.pits,
                                               member: data.memberID, lapsAvailable: lapText != nil,
                                               infoAvailable: data.infoAvailable))
    }

    private func kartPage() throws -> Data {
        struct Kart: Encodable { let number, count, best, average: Int }
        struct Run: Encodable {
            let kart, heat, time: Int
            let name, date, clock: String
            let pilot, configuration: String?
        }
        struct Page: Encodable {
            let next: Int?
            let url: URL?
            let samples: [Sample]
            let rows: [Kart]
            let runs: [Run]
        }
        guard let start, start > 0 else { throw ArchiveError.format }
        let date = Date(timeIntervalSince1970: start)
        let page = try html.map { try PrimoArchiveParser.sessions(PrimoPublicArchive($0).html, before: cursor, from: date) } ?? []
        let next = page.last.map { Int($0.start.timeIntervalSince1970) }
        let url = html == nil || next != nil ? PrimoArchiveParser.historyURL(before: next, from: date) : nil
        var accumulated = samples ?? []
        // Pass race descriptions to Kotlin once. Only numeric samples travel back with the next cursor.
        var runs: [Run] = []
        for kart in PrimoArchiveParser.kartRankings(page) {
            for result in kart.sample?.results ?? [] {
                let heat = result.heat
                accumulated.append(Sample(kart: kart.id.id, heat: heat.id, time: result.lapTime))
                runs.append(Run(kart: kart.id.id, heat: heat.id, time: result.lapTime, name: heat.name,
                                date: heat.date, clock: heat.time, pilot: PrimoPublicArchive.pilot(result.counterpartName),
                                configuration: heat.configuration))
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
        return try JSONEncoder().encode(Page(next: next, url: url, samples: accumulated, rows: rows, runs: runs))
    }
}
