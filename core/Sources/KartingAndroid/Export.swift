import Foundation
import KartingCore

private struct Race: Encodable {
    let id: Int
    let name, date, time: String
    let count: Int?
    let configuration: String?
    var primo: PrimoPublicArchive.Identity?
}

struct DisplayFact: Encodable {
    let label, value: String
    let comparison: String?

    init(_ fact: ResultFact) {
        label = fact.label
        value = fact.value
        comparison = fact.comparison
    }
}

struct RaceReport: Encodable {
    struct Pit: Encodable {
        let lap: Int
        let driverID: Int?
        let time, driver, change, pitlane: String?
    }
    let metadata, highlights: [DisplayFact]
    let pits: [Pit]
    let unavailable: Bool
    let started: Double?
    let source: String?
    var rows: [Driver]

    init(_ details: HeatDetails) {
        metadata = details.metadata.map(DisplayFact.init)
        highlights = details.highlights.map(DisplayFact.init)
        pits = details.pits.map {
            Pit(lap: $0.lap, driverID: $0.driverID, time: $0.time, driver: $0.driver, change: $0.change, pitlane: $0.pitlane)
        }
        unavailable = details.lapDataUnavailable
        started = details.startedAt?.timeIntervalSince1970
        source = details.sourceURL?.scheme == "https" ? details.sourceURL?.absoluteString : nil
        rows = resultsForDisplay(details.drivers)
    }
}

struct Driver: Encodable {
    struct Stint: Encodable {
        let number: Int
        let facts: [DisplayFact]
    }
    let rowID: Int
    let crew: String?
    let bestNumber: Int?
    let facts: [DisplayFact]
    let stints: [Stint]
    let bestKart: String?
    let nickname: String?
    var personal = false
    var pace: RacePace?
    var paceGap: Int?
    var paceOrder: Int?
    let person: String?
    let publicID: Int?
    let position: String?
    let name: String
    let kart: String?
    let best: String?
    let count: Int?
    let gap: String?
    let average: String?
    var laps: [Lap]
}

struct Lap: Encodable {
    let number: Int
    let milliseconds: Int
    let position: String?
    let time: String
    let counted: Bool
    let pace: Bool
    let average: String?
    let sectors: [Int?]
    let gap, interval: String?
    let raceLap, stint: Int?
    let recorded: Double?
    let labels: [String]
    let start, sectorOnly: Bool
}

func resultsForDisplay(_ drivers: [DriverResult]) -> [Driver] {
    var rows = drivers.map(result)
    for (order, entry) in RacePace.comparison(drivers).enumerated() {
        rows[entry.index].pace = entry.pace
        rows[entry.index].paceGap = entry.gap
        rows[entry.index].paceOrder = order
    }
    return rows
}

private func result(_ driver: DriverResult) -> Driver {
    // Preserve the decoder's lap order even when a protocol omits timestamps.
    let points = driver.lapResults.enumerated().compactMap { index, lap -> LapTrendPoint? in
        guard lap.isPaceLap, lap.countsForRace, let time = lap.time, time > 0 else { return nil }
        return LapTrendPoint(id: String(lap.id), title: "", date: Date(timeIntervalSince1970: Double(index)), milliseconds: time)
    }
    let averages = LapTrend(points: points).runningAverages
    let byID = Dictionary(averages.map { ($0.id, $0.milliseconds) }, uniquingKeysWith: min)
    let laps = driver.lapResults.compactMap { lap -> Lap? in
        let ms = lap.time ?? 0
        let split = ms <= 0 && lap.sectors.contains { ($0 ?? 0) > 0 }
        guard ms > 0 || split || lap.position != nil || !lap.labels.isEmpty else { return nil }
        return Lap(number: lap.number ?? 0, milliseconds: ms, position: lap.position,
                   time: ms > 0 ? ArchiveTime.formatted(ms) : "–",
                   counted: lap.countsForRace && !split, pace: lap.isPaceLap && lap.countsForRace && ms > 0,
                   average: byID[String(lap.id)].map(ArchiveTime.formatted), sectors: lap.sectors,
                   gap: lap.gap, interval: lap.interval, raceLap: lap.raceLap, stint: lap.stint,
                   recorded: lap.recordedAt?.timeIntervalSince1970, labels: lap.labels,
                   start: lap.labels.contains("Старт"), sectorOnly: split && lap.countsForRace)
    }
    let stints = driver.stints.map { Driver.Stint(number: $0.number, facts: $0.facts.map(DisplayFact.init)) }
    return Driver(rowID: driver.id, crew: driver.crew, bestNumber: driver.bestLapNumber,
                  facts: driver.facts.map(DisplayFact.init), stints: stints,
                  bestKart: driver.kartForBestLap, nickname: driver.nickname,
                  person: ActivityBoxPilotIdentity.id(driver.activityBoxPersonID), publicID: driver.profile?.id,
                  position: driver.position, name: PrimoPublicArchive.pilot(driver.name) ?? "", kart: driver.kart, best: driver.bestLap,
                  count: driver.laps, gap: driver.leaderGap,
                  average: (averages.last ?? points.first).map { ArchiveTime.formatted($0.milliseconds) }, laps: laps)
}

private struct History: Encodable {
    let races: [Race]
    let next: Int?
}

private func parse(_ html: String, track: RaceTrack, id: Int, cursor: Int?, kartChrono: Bool) throws -> Data {
    if id == 0 {
        let page: ArchivePage
        if track == .primo {
            let sessions = try PrimoArchiveParser.sessions(PrimoPublicArchive(html).html, before: cursor)
            page = PrimoArchiveParser.history(sessions: sessions, before: cursor)
            let races = sessions.map { session in
                let heat = session.heat
                return Race(id: heat.id, name: heat.name, date: heat.date, time: heat.time,
                            count: heat.driverCount, configuration: heat.configuration, primo: PrimoPublicArchive.Identity(session))
            }
            return try JSONEncoder().encode(History(races: races, next: page.nextCursor))
        } else if kartChrono {
            page = try ArchivePage(days: KartChronoParser.parseHistory(html))
        } else {
            page = try TimingArchiveParser.parseHistory(html, track: track, before: cursor)
        }
        let races = page.days.flatMap(\.heats).map {
            Race(id: $0.id, name: $0.name, date: $0.date, time: $0.time, count: $0.driverCount, configuration: $0.configuration)
        }
        return try JSONEncoder().encode(History(races: races, next: page.nextCursor))
    }
    let details: HeatDetails
    if track == .primo {
        details = try PrimoPublicArchive(html).results(id: id, replay: nil)
    } else if kartChrono {
        let heat = HeatSummary(id: id, name: "", date: "", time: "", driverCount: nil, configuration: nil, source: .kartChronoArchive)
        let url = TimingRoutes.kartChronoResults(id)
        details = try KartChronoParser.parseResults(html, heat: heat, url: url)
    } else {
        let url = TimingRoutes.results(on: track, id: id)
        if let page = try? TimingArchiveParser.parsePage(html, url: url) {
            details = page
        } else {
            details = try TimingArchiveParser.parseResults(Data(html.utf8), url: url)
        }
    }
    return try JSONEncoder().encode(RaceReport(details))
}

enum Input: Int32 {
    case archive = 0, kartChrono = 1, profile = 2, drivers = 3, karts = 4
    case boxHistory = 5, boxResults = 6, protocolLinks = 7, liveLinks = 8, liveConfiguration = 9
    case publicFrame = 10, boxFrame = 11, account = 12, license = 13, provider = 14, directory = 15
    case progress = 16, kartSample = 17, kartScores = 18, personal = 19, radio = 20, primo = 21, apexPolling = 22, primoCabinet = 23
    case observedPace = 24, driveCaution = 25
}

private struct Record: Encodable {
    let id: Int
    let name: String
    let milliseconds: Int
}

private struct Profile: Encodable {
    struct Heat: Encodable {
        let id: Int
        let name: String
        let date: String
        let kart: String?
        let kartID: Int?
        let milliseconds: Int
        let timestamp: Double?
    }
    let name: String
    let races: Int?
    let laps: Int?
    let heats: [Heat]
    let activityDays: [Int]

    init(_ profile: TimingProfile) {
        name = profile.name
        activityDays = profile.activityDays.map { Int($0.timeIntervalSince1970) }
        races = profile.heatCount
        laps = profile.lapCount
        heats = profile.results.map { result in
            let heat = result.heat
            let date = heat.time.isEmpty ? result.when : heat.date + "  " + heat.time
            return Heat(id: heat.id, name: heat.name, date: date,
                        kart: result.counterpartName, kartID: result.counterpart?.kind == .kart ? result.counterpart?.id : nil,
                        milliseconds: result.lapTime, timestamp: result.date?.timeIntervalSince1970)
        }
    }
}

private func decode(_ html: String, kind: Input, track: RaceTrack, id: Int, cursor: Int?) throws -> Data {
    switch kind {
    case .observedPace:
        struct ObservedPace: Encodable {
            let index: Int
            let paceOrder: Int
            let paceGap: Int
            let pace: RacePace
        }
        let times = try JSONDecoder().decode([[Int]].self, from: Data(html.utf8))
        let drivers = times.enumerated().map { index, times in
            DriverResult(id: index, position: nil, name: "", kart: nil, laps: nil, bestLap: nil,
                         lapResults: times.enumerated().map { LapResult(id: $0.offset, number: nil, time: $0.element) })
        }
        return try JSONEncoder().encode(RacePace.comparison(drivers).enumerated().map { order, entry in
            ObservedPace(index: entry.index, paceOrder: order, paceGap: entry.gap, pace: entry.pace)
        })
    case .progress:
        return try JSONEncoder().encode(JSONDecoder().decode(ProgressRequest.self, from: Data(html.utf8)).result(preserveOrder: track == .primo))
    case .kartSample:
        return try JSONEncoder().encode(KartSample(html: html, track: track, id: id))
    case .kartScores:
        return try JSONEncoder().encode(KartSample.scores(Data(html.utf8), track: track, days: id))
    case .primo:
        guard track == .primo else { throw ArchiveError.format }
        return try JSONDecoder().decode(PrimoInput.self, from: Data(html.utf8)).response()
    case .primoCabinet:
        guard track == .primo else { throw ArchiveError.format }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        return try decoder.decode(PrimoCabinetInput.self, from: Data(html.utf8)).response()
    case .apexPolling:
        guard track == .primo, id > 0 else { throw ArchiveError.format }
        return try LiveStreams.shared.poll(html, stream: id)
    case .driveCaution:
        guard track == .drive, id > 0 else { throw ArchiveError.format }
        return try DriveCaution.decode(Data(html.utf8), stream: id)
    case .radio:
        return try JSONDecoder().decode(RadioInput.self, from: Data(html.utf8)).response()
    case .personal:
        return try JSONDecoder().decode(PersonalInput.self, from: Data(html.utf8)).match(track: track)
    case .directory:
        return try JSONDecoder().decode(DirectoryInput.self, from: Data(html.utf8)).run(track: track)
    case .provider:
        return try JSONDecoder().decode(ProviderRequest.self, from: Data(html.utf8)).response(for: track)
    case .account:
        guard track.usesActivityBox else { throw ArchiveError.format }
        return try accountStep(Data(html.utf8))
    case .license:
        guard track.usesActivityBox, let scan = LicenseScan(html) else { throw ArchiveError.format }
        return try JSONEncoder().encode(scan)
    case .boxHistory, .boxResults, .protocolLinks, .liveLinks, .liveConfiguration:
        return try decodeActivityBox(Data(html.utf8), kind: kind, track: track)
    case .publicFrame, .boxFrame:
        return try LiveStreams.shared.apply(html, stream: id, track: track, direct: kind == .boxFrame)
    case .archive, .kartChrono:
        return try parse(html, track: track, id: id, cursor: cursor, kartChrono: kind == .kartChrono)
    case .profile:
        guard let pilot = TimingProfileReference(track: track, kind: .driver, id: id) else { throw ArchiveError.format }
        let profile = try TimingProfileParser.parse(html, reference: pilot)
        return try JSONEncoder().encode(Profile(profile))
    case .drivers, .karts:
        let url = TimingArchiveParser.baseURL.appending(path: track.rawValue)
            .appending(path: kind == .karts ? "karts" : "drivers")
        let records: [Record]
        if kind == .karts {
            records = try TimingProfileParser.parseKartRankings(html, url: url).map {
                Record(id: $0.id.id, name: String($0.id.id), milliseconds: $0.bestLap)
            }
        } else {
            records = try TimingProfileParser.parsePilotRankings(html, url: url).map {
                Record(id: $0.id.id, name: $0.pilot.name ?? "–", milliseconds: $0.bestLap)
            }
        }
        return try JSONEncoder().encode(records)
    }
}

@_cdecl("karting_parse")
public func kartingParse(_ input: UnsafePointer<UInt8>, _ count: Int32, _ id: Int64,
                         _ key: UnsafePointer<CChar>, _ cursor: Int64, _ inputKind: Int32, _ length: UnsafeMutablePointer<Int32>) -> UnsafeMutablePointer<UInt8>? {
    guard count > 0, id >= 0, let kind = Input(rawValue: inputKind), let track = RaceTrack(rawValue: String(cString: key)),
          let html = String(bytes: UnsafeBufferPointer(start: input, count: Int(count)), encoding: .utf8),
          !html.contains("\0") || (kind != .license && kind != .account),
          let data = try? decode(html.replacingOccurrences(of: "\0", with: ""), kind: kind, track: track,
                                 id: Int(id), cursor: cursor > 0 ? Int(cursor) : nil),
          let size = Int32(exactly: data.count) else { return nil }
    let bytes = UnsafeMutablePointer<UInt8>.allocate(capacity: data.count)
    data.copyBytes(to: bytes, count: data.count)
    length.pointee = size
    return bytes
}

@_cdecl("karting_release")
public func kartingRelease(_ bytes: UnsafeMutablePointer<UInt8>) {
    bytes.deallocate()
}
