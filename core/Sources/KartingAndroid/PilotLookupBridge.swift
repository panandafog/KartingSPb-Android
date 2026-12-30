import Foundation
import KartingCore

// Wire types only. One request belongs to one club and contains no credentials.
struct PilotLookupBridge: Decodable {
    struct Result: Decodable {
        let id: Int
        let date: Double
        let best: Int?
        let kart: String?

        func result(_ track: RaceTrack) -> TimingProfileResult {
            let ref = kart.flatMap(Int.init).flatMap { TimingProfileReference(track: track, kind: .kart, id: $0) }
            return TimingProfileResult(id: id, heat: HeatSummary(id: id, name: "", date: "", time: "", driverCount: nil),
                                       lapTime: best ?? 0, date: Date(timeIntervalSince1970: date), when: "",
                                       counterpart: ref, counterpartName: kart)
        }
    }

    struct Profile: Decodable {
        let id: Int
        let days: [Double]
        let results: [Result]
    }

    struct Row: Decodable {
        let id: Int?
        let name: String
        let alias, kart, best, person: String?
    }

    struct Proof: Decodable {
        let id: Int
        let date: Double
        let rows: [Row]?

        func details(_ track: RaceTrack) -> HeatDetails? {
            guard let rows else { return nil }
            let drivers = rows.enumerated().map { index, row in
                DriverResult(id: index, position: nil, name: row.name, kart: row.kart,
                             laps: nil, bestLap: row.best, nickname: row.alias,
                             profile: row.id.flatMap { TimingProfileReference(track: track, kind: .driver, id: $0) },
                             activityBoxPersonID: row.person)
            }
            return HeatDetails(startedAt: Date(timeIntervalSince1970: date), drivers: drivers)
        }
    }

    struct Output: Encodable {
        struct Day: Encodable { let date: Int; let drivers: [Int] }
        let budget: Int
        var related: [String]?
        var targets: [Int]?
        var days: [Day]?
        var heat: Int?
        var date: Int?
        var links: [DirectoryInput.Person]?
    }

    let scope: PilotLookup.Scope
    let race: String?
    let profiles: [Profile]?
    let proofs: [Proof]?
    let requested: [Double]?

    func run(_ input: DirectoryInput, track: RaceTrack) throws -> Output {
        guard track.usesActivityBox else { throw ArchiveError.format }
        let lookup = PilotLookup(track: track, start: input.start.map(Date.init(timeIntervalSince1970:)), scope: scope)
        let pilots = (input.rows ?? []).compactMap { $0.pilot(track) }
        var output = Output(budget: scope.archiveReads)
        if let history = input.history {
            let races = try ActivityBoxRaceSummary.decodeList(Data(history.utf8))
            output.related = lookup.relatedRaces(races, targets: pilots, excluding: race).map(\.id)
            return output
        }
        let records = input.rankings
        guard let profiles else {
            output.targets = lookup.targets(pilots, records: records).map { $0.reference.id }
            return output
        }
        var inputs = PilotLookup.Profiles()
        for profile in profiles {
            guard let ref = TimingProfileReference(track: track, kind: .driver, id: profile.id) else { continue }
            inputs[ref] = TimingProfile(name: "", lapCount: nil, heatCount: nil, results: profile.results.map { $0.result(track) },
                                        activityDays: profile.days.map(Date.init(timeIntervalSince1970:)))
        }
        guard let proofs else {
            output.days = lookup.calendar(inputs, pilots: pilots, records: records).prefix(scope.calendarDays).map { day, refs in
                Output.Day(date: Int(day.timeIntervalSince1970), drivers: refs.map(\.id).sorted())
            }
            return output
        }
        var loaded: [Int: HeatDetails] = [:]
        for proof in proofs { loaded[proof.id] = proof.details(track) }
        let visits = lookup.visits(inputs, records: records)
        let step = lookup.next(for: pilots, visits: visits, proofs: loaded, records: records, attempted: Set(proofs.map(\.id)),
                               requested: Set((requested ?? []).map(Date.init(timeIntervalSince1970:))))
        switch step {
        case .protocolPage(let visit):
            output.heat = visit.heat.id
            output.date = Int(visit.date.timeIntervalSince1970)
        case .ranking(let date):
            output.date = Int(date.timeIntervalSince1970)
        case .finished(let links):
            output.links = links.map {
                .init(id: $0.archive.reference.id, person: $0.activityBox.id, name: $0.archive.name ?? $0.activityBox.name,
                      alias: $0.activityBox.name)
            }
        }
        return output
    }
}
