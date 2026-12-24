import Foundation
import KartingCore

struct PrimoPersonalInput: Decodable {
    enum Action: String, Decodable {
        case routes, history, standings, roster, requests, laps, progress
        case shortlist, members, lookup, confirm
    }

    let action: Action
    let memberID: String?
    let login: String?
    let start: Int?
    let count: Int?
    let session: String?
    let driver: PrimoPersonalLapDriver?
    let profile: PrimoMemberProfile?
    let responseText: String?
    let heats: [PrimoArchiveIdentity]?
    let points: [PrimoProgressSeries.Point]?
    let standings: [PrimoPersonalStanding]?
    let page: PrimoCabinet.Page?
    let row: PrimoArchiveIdentity.Row?
    let times: [Int]?
    let nickname: String?

    private struct Routes: Encodable {
        let history = PrimoCabinet.profileEndpoint
        let login = PrimoCabinet.mobileLogin
        let post = PrimoCabinet.mobileLoginEndpoint
        let progress = PrimoCabinet.mobileProgress
        let results = PrimoCabinet.mobileHistoryEndpoint
        let referer = PrimoCabinet.mobileHistoryPage
        let fields: [String: String]
    }

    func response() throws -> Data {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        switch action {
        case .shortlist:
            guard let heats, let nickname, let points else { throw ArchiveError.format }
            return try encoder.encode(PrimoArchiveIdentity.candidates(heats: heats, nickname: nickname, progress: points))
        case .members:
            guard let heat = heats?.first, let standings, let memberID else { throw ArchiveError.format }
            return try encoder.encode(heat.members(owner: memberID, standings: standings))
        case .lookup:
            guard let page, let nickname else { throw ArchiveError.format }
            return try encoder.encode(["member": page.uniqueMember(named: nickname)])
        case .confirm:
            guard let row, let profile else { throw ArchiveError.format }
            return try encoder.encode(["confirmed": row.confirmed(by: profile, laps: times ?? [])])
        case .routes:
            return try encoder.encode(Routes(fields: PrimoCabinet.mobileLoginFields(login: login ?? "")))
        case .history:
            guard let memberID, let start, start >= 1, let count, (1...100).contains(count) else { throw ArchiveError.format }
            guard let responseText else {
                return try encoder.encode(PrimoCabinet.historyFields(memberID: memberID, start: start, count: count))
            }
            struct History: Encodable { let page: PrimoPersonalRacePage; let latest: String? }
            let page = try PrimoCabinet.parseMemberHistory(responseText)
            let latest = start == 1 ? profile?.latestRace(in: page.races)?.id : nil
            return try encoder.encode(History(page: page, latest: latest))
        case .standings:
            guard let memberID, let session else { throw ArchiveError.format }
            guard let responseText else { return try encoder.encode(PrimoCabinet.standingsFields(sessionID: session)) }
            return try encoder.encode(["rows": PrimoCabinet.parseMemberStandings(responseText, memberID: memberID)])
        case .roster:
            guard let session else { throw ArchiveError.format }
            guard let responseText else { return try encoder.encode(PrimoCabinet.rosterFields(sessionID: session)) }
            return try encoder.encode(["rows": PrimoCabinet.parsePersonalLapDrivers(responseText)])
        case .requests:
            guard let session, let driver else { throw ArchiveError.format }
            return try encoder.encode(["forms": PrimoCabinet.lapRequests(sessionID: session, driver: driver)])
        case .laps:
            guard let driver, let responseText else { throw ArchiveError.format }
            let laps = try PrimoCabinet.parsePersonalLaps(responseText)
            let best = driver.bestLap ?? laps.compactMap(\.time).min().map(ArchiveTime.formatted)
            let completed = laps.filter { $0.time != nil && $0.countsForRace }
            var result = DriverResult(id: driver.id, position: driver.rank, name: driver.name, kart: nil,
                                      laps: completed.count, bestLap: best, lapResults: laps)
            if let time = ArchiveTime.milliseconds(best) {
                result.bestLapNumber = completed.first { $0.time == time }?.number
            }
            return try encoder.encode(["rows": resultsForDisplay([result])])
        case .progress:
            guard let responseText else { throw ArchiveError.format }
            return try encoder.encode(["series": PrimoCabinet.parseMobileProgress(responseText)])
        }
    }
}
