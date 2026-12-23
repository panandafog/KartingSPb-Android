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
            return ActivityBoxFavoritePilot(track: track, id: id, name: name)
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

    enum Operation: String, Decodable { case recent, directory, candidates, filter }
    let operation: Operation
    let html: String?
    let cursor: Int?
    let rows: [Person]?
    let query: String?
    let facts: [Fact]?
    let records, history: String?
    let raceRecords: [String]?
    let owner: Person?
    let selected: Person?
    let signedIn: Bool?
    let start: Double?
    let title: String?
    let wide: Bool?
    let heats: [Heat]?

    func run(track: RaceTrack) throws -> Data {
        let encoder = JSONEncoder()
        switch operation {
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
        case .filter:
            let matches = (rows ?? []).enumerated().compactMap { offset, row in
                PilotIdentity(archive: row.pilot(track), activityBox: row.member(track)).matches(query ?? "") ? offset : nil
            }
            return try encoder.encode(matches)
        case .directory:
            return try encoder.encode(directory(track))
        }
    }

    private func directory(_ track: RaceTrack) -> [Person] {
        let seeds = rows ?? []
        let ranked = ([records].compactMap { $0 } + (raceRecords ?? [])).flatMap {
            (try? JSONDecoder().decode([ActivityBoxPilotRanking].self, from: Data($0.utf8))) ?? []
        }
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
        var index = ArchivePilotIndex()
        index.seed(seeds.compactMap { $0.pilot(track) })
        let drivers = index.matches("", includeAll: true).map(\.pilot)
        var pairs = seeds.compactMap { seed -> PilotLink? in
            guard let pilot = seed.pilot(track), let member = seed.member(track) else { return nil }
            return PilotLink(archive: pilot, activityBox: member)
        }
        var results = PilotResultIndex()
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
        _ = results.add(evidence, records: ranked, on: track)
        pairs += results.candidates(on: track)
        if let me = owner?.member(track) {
            for pilot in drivers {
                guard let history = historyByPilot[pilot.reference.id],
                      PilotRaceMatch.confirmsIdentity(personal: personal, archive: history) else { continue }
                pairs.append(.init(archive: pilot, activityBox: me))
            }
        }
        let linked = PilotLink.confirmed(pairs, on: track)
        let mine = PilotIdentity.ownArchive(on: track, signedIn: signedIn == true, personID: owner?.person,
                                            selected: selected?.pilot(track), links: linked)
        let favorites = seeds.filter { $0.favorite == true }
        let saved = Set(PilotIdentity.unified(on: track, archive: favorites.compactMap { $0.pilot(track) },
                                               members: favorites.compactMap { $0.member(track) }, links: linked).map(\.id))
        return PilotIdentity.unified(on: track, archive: drivers, members: members, links: linked).map { identity in
            let person = identity.activityBox?.id
            let own = (mine != nil && mine?.reference == identity.archive?.reference) ||
                (person != nil && person == owner?.person)
            return Person(id: identity.archive?.reference.id, person: person,
                          name: identity.archive?.name ?? identity.activityBox?.name ?? "",
                          alias: identity.activityBox?.name ?? identity.archive?.nickname, best: person.flatMap { times[$0] },
                          wins: person.flatMap { wins[$0] }, me: own, favorite: saved.contains(identity.id))
        }
    }
}
