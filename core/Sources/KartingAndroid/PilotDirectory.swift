import Foundation
import KartingCore

struct DirectoryInput: Decodable {
    struct Person: Codable {
        let id: Int?
        let person: String?
        let name: String
        var alias: String?
        var best: Int?
        var wins: Int?
        var me: Bool?
        var favorite: Bool?

        func pilot(_ track: RaceTrack) -> Pilot? {
            guard let id, let reference = TimingProfileReference(track: track, kind: .driver, id: id) else { return nil }
            return Pilot(reference: reference, name: name, nickname: alias)
        }

        func member(_ track: RaceTrack) -> ActivityBoxFavoritePilot? {
            guard track.usesActivityBox, let id = ActivityBoxPilotIdentity.id(person) else { return nil }
            // A persisted link stores the public display name and the separate Activity Box alias.
            return ActivityBoxFavoritePilot(track: track, id: id, name: self.id == nil ? name : alias ?? name)
        }
    }

    struct Fact: Decodable {
        let id: Int
        let heat: Int
        let name: String
        let kart: String?
        let best: String
        let time: Double
    }

    struct Heat: Decodable {
        let id: Int
        let date, time, name: String
    }

    struct Standing: Decodable {
        let name: String
        let nickname: String?
        let kart: String?
        let best, position: Int?
    }

    enum Operation: String, Decodable { case recent, pilotDay, directory, candidates, filter, portraits, leaderboard, lookup }
    let lookup: PilotLookupBridge?
    let standings: [Standing]?
    let operation: Operation
    let html: String?
    let cursor: Int?
    let rows: [Person]?
    let manual: [Person]?
    let blocked: Set<String>?
    let cachedIndex: String?
    let persistIndex: Bool?
    let query: String?
    let facts: [Fact]?
    let records, history: String?
    let raceRecords: [String]?
    let owner: Person?
    let selected: Person?
    let signedIn: Bool?
    let start: Double?
    let end: Double?
    let title: String?
    let wide: Bool?
    let heats: [Heat]?

    func run(track: RaceTrack) throws -> Data {
        let encoder = JSONEncoder()
        switch operation {
        case .lookup:
            guard let lookup else { throw ArchiveError.format }
            return try encoder.encode(lookup.run(self, track: track))
        case .pilotDay:
            struct ListedHeat: Encodable {
                let id: Int
                let name: String
                let timestamp: Int
            }
            struct ListedPage: Encodable { let heats: [ListedHeat]; let next: Int? }
            guard let html, let start, let cursor, let pilot = rows?.first?.pilot(track),
                  let range = ArchiveTime.day(containing: Date(timeIntervalSince1970: start))
            else { throw ArchiveError.format }
            let url = TimingArchiveParser.historyURL(for: track, before: cursor)
            let page = try TimingArchiveParser.parseHistory(html, track: track, before: cursor)
            let roster = TimingArchiveParser.listedDrivers(on: track, in: html, url: url)
            let results = page.days.flatMap(\.heats).compactMap { heat -> ListedHeat? in
                guard roster[heat.id]?.contains(pilot.reference) == true,
                      let date = ArchiveTime.date("\(heat.date) \(heat.time)", format: "dd.MM.yyyy HH:mm"),
                      date >= range.lowerBound, date < range.upperBound else { return nil }
                return ListedHeat(id: heat.id, name: heat.name, timestamp: Int(date.timeIntervalSince1970))
            }
            return try encoder.encode(ListedPage(heats: results, next: page.nextCursor))
        case .recent:
            struct Page: Encodable { let rows: [Person]; let next: Int? }
            guard let html else { throw ArchiveError.format }
            let url = TimingArchiveParser.historyURL(for: track, before: cursor)
            let page = try TimingArchiveParser.parseHistory(html, track: track, before: cursor)
            let pilots = TimingProfileParser.parseRecentPilots(html, url: url)
            return try encoder.encode(Page(rows: pilots.map {
                Person(id: $0.reference.id, person: nil, name: $0.name ?? "", alias: $0.nickname)
            }, next: page.nextCursor))
        case .candidates:
            struct Match: Encodable { let id: Int; let aligned: Bool }
            struct Plan: Encodable { let cursor: Int; let matches: [Match] }
            guard let start, start > 0, start < 1e11 else { throw ArchiveError.format }
            let plan = PilotHeatSearch(track: track, start: Date(timeIntervalSince1970: start), name: title, hasLapSequence: wide == true)
            let candidates = plan.candidates(in: (heats ?? []).map {
                HeatSummary(id: $0.id, name: $0.name, date: $0.date, time: $0.time, driverCount: nil)
            })
            return try encoder.encode(Plan(cursor: plan.cursor, matches: candidates.map { Match(id: $0.heat.id, aligned: $0.aligned) }))
        case .leaderboard:
            struct Rank: Encodable {
                let position, ms: Int
                let name, person, kart: String?
                let date: Double?
            }
            guard track.usesActivityBox, let records else { throw ArchiveError.format }
            let ranking = try JSONDecoder().decode([ActivityBoxPilotRanking].self, from: Data(records.utf8))
            let entries = ranking.compactMap { row -> Rank? in
                guard let ms = row.lapTime, ms > 0 else { return nil }
                return Rank(position: row.position, ms: ms, name: row.participant,
                            person: ActivityBoxPilotIdentity.id(row.pilotID), kart: KartSample.number(row.kart),
                            date: row.recordedAt?.timeIntervalSince1970)
            }
            return try encoder.encode(entries)
        case .portraits:
            guard track.usesActivityBox, let start, start > 0, start < 1e11, let standings else { throw ArchiveError.format }
            let date = Date(timeIntervalSince1970: start)
            let windows = ActivityBoxRankingTime.raceWindows(start: date, end: Date(timeIntervalSince1970: end ?? start))
            let finishes = standings.compactMap {
                PilotRaceMatch.Finish(name: $0.name, position: $0.position, bestLap: $0.best, kart: $0.kart)
            }
            let portraits = ActivityBoxRacePortraits(track: track, startedAt: date, records: rankings,
                windows: windows, finishes: finishes)
            return try encoder.encode(standings.map { row -> String? in
                portraits.pilot(name: row.name, nickname: row.nickname, kart: row.kart, bestLap: row.best)?.id
            })
        case .filter:
            let matches = (rows ?? []).enumerated().compactMap { offset, row in
                PilotIdentity(archive: row.pilot(track), activityBox: row.member(track)).matches(query ?? "") ? offset : nil
            }
            return try encoder.encode(matches)
        case .directory:
            return try directory(track)
        }
    }

    var rankings: [ActivityBoxPilotRanking] {
        ([records].compactMap { $0 } + (raceRecords ?? [])).flatMap {
            (try? JSONDecoder().decode([ActivityBoxPilotRanking].self, from: Data($0.utf8))) ?? []
        }
    }

    private func directory(_ track: RaceTrack) throws -> Data {
        let seeds = (rows ?? []) + (manual ?? [])
        let ranked = rankings
        let personal = history.flatMap { try? ActivityBoxRaceSummary.decodeList(Data($0.utf8)) } ?? []
        var members = ranked.compactMap { record -> ActivityBoxFavoritePilot? in
            guard let id = record.pilotID else { return nil }
            return .init(track: track, id: id, name: record.displayName)
        }
        let winners = personal.compactMap { race -> ActivityBoxFavoritePilot? in
            guard let id = race.winnerPilotID, let name = race.winnerName else { return nil }
            return .init(track: track, id: id, name: name)
        }
        let wins = Dictionary(grouping: winners, by: \.id).mapValues(\.count)
        let times = Dictionary(grouping: ranked, by: \.pilotID).compactMapValues { $0.compactMap(\.lapTime).min() }
        members += winners + seeds.compactMap { $0.member(track) }
        if let me = owner?.member(track) { members.insert(me, at: 0) }
        func pair(_ seed: Person) -> PilotLink? {
            guard let pilot = seed.pilot(track), let member = seed.member(track) else { return nil }
            return PilotLink(archive: pilot, activityBox: member)
        }
        let explicit = PilotLink.confirmed((manual ?? []).compactMap(pair), on: track)
        var pairs = seeds.compactMap(pair)
        var results = cachedIndex.flatMap { try? JSONDecoder().decode(PilotResultIndex.self, from: Data($0.utf8)) }
            ?? PilotResultIndex()
        var historyByPilot: [Int: [TimingProfileResult]] = [:]
        let evidence = (facts ?? []).compactMap { fact -> PilotResultIndex.Result? in
            guard let reference = TimingProfileReference(track: track, kind: .driver, id: fact.id),
                  let lap = ArchiveTime.milliseconds(fact.best) else { return nil }
            let date = Date(timeIntervalSince1970: fact.time)
            let heat = HeatSummary(id: fact.heat, name: "", date: "", time: "", driverCount: nil)
            historyByPilot[fact.id, default: []].append(.init(id: fact.heat, heat: heat, lapTime: lap, date: date,
                                                              when: "", counterpart: nil, counterpartName: fact.kart))
            return .init(name: fact.name, date: date, kart: fact.kart, lap: lap, reference: reference)
        }
        let changed = results.add(evidence, records: ranked, on: track)
        let encoder = JSONEncoder()
        var cache: String?
        if persistIndex == true && changed {
            var data = try encoder.encode(results)
            while data.count > 512 * 1024 {
                results.discardOldestQuarter()
                data = try encoder.encode(results)
            }
            cache = String(decoding: data, as: UTF8.self)
        }
        pairs += results.candidates(on: track)
        var index = ArchivePilotIndex()
        index.seed(seeds.compactMap { $0.pilot(track) })
        let known = Set(seeds.compactMap(\.id))
        index.seed(pairs.map(\.archive).filter { !known.contains($0.reference.id) })
        members += pairs.map(\.activityBox)
        let drivers = index.matches("", includeAll: true).map(\.pilot)
        if let me = owner?.member(track) {
            for pilot in drivers {
                guard let history = historyByPilot[pilot.reference.id],
                      PilotRaceMatch.confirmsIdentity(personal: personal, archive: history) else { continue }
                pairs.append(.init(archive: pilot, activityBox: me))
            }
        }
        // Never allow inferred identities to override a manual choice or undo an unlink.
        let automatic = pairs.filter { blocked?.contains($0.activityBox.id) != true }
        let linked = explicit + PilotLink.confirmed(automatic, on: track, excluding: explicit)
        let mine = PilotIdentity.ownArchive(on: track, signedIn: signedIn == true, personID: owner?.person,
                                            selected: selected?.pilot(track), links: linked)
        let favorites = seeds.filter { $0.favorite == true }
        let saved = Set(PilotIdentity.unified(on: track, archive: favorites.compactMap { $0.pilot(track) },
                                               members: favorites.compactMap { $0.member(track) }, links: linked).map(\.id))
        let people = PilotIdentity.unified(on: track, archive: drivers, members: members, links: linked).map { identity in
            let person = identity.activityBox?.id
            let own = (mine != nil && mine?.reference == identity.archive?.reference) ||
                (person != nil && person == owner?.person)
            return Person(id: identity.archive?.reference.id, person: person,
                          name: identity.archive?.name ?? identity.activityBox?.name ?? "",
                          alias: identity.activityBox?.name ?? identity.archive?.nickname, best: person.flatMap { times[$0] },
                          wins: person.flatMap { wins[$0] }, me: own, favorite: saved.contains(identity.id))
        }
        if persistIndex == true {
            struct Result: Encodable { let rows: [Person]; let index: String? }
            return try encoder.encode(Result(rows: people, index: cache))
        }
        return try encoder.encode(people)
    }
}
