import Foundation
import KartingCore

// The bridge has no account state. Only the platform keeps sessions and performs HTTP calls.
private struct AccountInput: Decodable {
    enum Step: String, Decodable {
        case raceQueries, visitQueries, precedingQueries, schedule, membership, messages, update, saved, orders, receipt, license
        case connect, catalogue, routes, device, register, email, sent, login, confirm, restore, read, profile, portrait, ranking
    }
    let step: Step
    let club: ActivityBoxVenue
    let session: ActivityBoxSession?
    let previous: ActivityBoxSession?
    let guest: String?
    let response: String?
    let action: String?
    let race: String?
    let code: String?
    let email: String?
    let person: String?
    let started: Double?
    let earlier: Bool?
    let points: Bool?
    let periodEnd: Double?
    let fields: ActivityBoxProfileFields?
    let photo: Data?
    let bill: String?

    private static let clubReads: Set<String> = ["orders.listV2", "activity-history.activity-results", "person.hasPerson"]

    private func required<T>(_ value: T?) throws -> T {
        guard let value else { throw ArchiveError.format }
        return value
    }

    private func connection() throws -> ActivityBoxConnection {
        if let session {
            return try ActivityBoxConnection(host: session.host, venue: session.venue, accessToken: session.accessToken)
        }
        return try club.connection(from: Data(required(guest).utf8))
    }

    func run() throws -> Data {
        guard session == nil || session?.venue == club.venue else { throw ArchiveError.format }
        let encoder = JSONEncoder()
        struct Request: Encodable {
            let url: URL
            let headers: [String: String]
            let method: String
            let body: String?
            let upload: Data?

            init(_ request: ActivityBoxCall, binary: Bool = false) {
                url = request.url
                headers = request.headers
                method = request.method
                body = binary ? nil : request.body.map { String(decoding: $0, as: UTF8.self) }
                upload = binary ? request.body : nil
            }
        }
        func call(_ request: ActivityBoxCall, binary: Bool = false) throws -> Data {
            try encoder.encode(Request(request, binary: binary))
        }
        func save(_ value: ActivityBoxSession) throws -> Data {
            struct Output: Encodable {
                let session: ActivityBoxSession
                let license: String?
                let transfer: String?
            }
            let license = value.raceLicenseQR
            let credential = value.scannedCode ?? (value.signInAddress == nil ? nil : code)
            let transfer = license.flatMap { payload in
                credential.flatMap { LicenseScan.transferPayload(license: payload, code: $0) }
            }
            return try encoder.encode(Output(session: value, license: license, transfer: transfer))
        }
        switch step {
        case .connect:
            return try call(club.connectionCall())
        case .catalogue:
            return try call(connection().catalogueCall())
        case .routes:
            return try save(connection().session(catalogue: Data(required(response).utf8),
                                                 additionalRoutes: Self.clubReads.union(["orders.downloadReceipt"]),
                                                 refreshing: session))
        case .device:
            return try call(required(session).deviceCall(.phone, platform: .android))
        case .register:
            return try save(required(session).registering(device: .phone, response: Data(required(response).utf8)))
        case .email:
            return try call(required(session).loginCall(.email(required(email))))
        case .sent:
            try ActivityBoxSession.verifyCodeRequest(Data(required(response).utf8))
            return Data("{}".utf8)
        case .portrait:
            let query = try ActivityBoxPilotIdentity.portraitQuery(for: required(person))
            return try call(required(session).call("person.picture", method: "GET", query: query, accept: "image/*"))
        case .raceQueries, .visitQueries, .precedingQueries:
            let current = try required(session)
            let settings = try JSONDecoder().decode(RankingSettings.self, from: Data(required(response).utf8))
            let start = Date(timeIntervalSince1970: try required(started))
            let end = step != .raceQueries ? start : Date(timeIntervalSince1970: try required(periodEnd))
            guard (0...1800).contains(end.timeIntervalSince(start)), let day = ArchiveTime.day(containing: start),
                  let queries = settings.resource(matching: action)?.rankingQueries,
                  queries.count <= 8 else { throw ArchiveError.format }
            // Short slots avoid losing a driver to the daily leaderboard cutoff.
            let windows: [ClosedRange<Date>]
            switch step {
            case .visitQueries: windows = PilotLookup.visitWindows(start)
            case .precedingQueries: windows = PilotLookup.precedingSlots(start)
            default: windows = ActivityBoxRankingTime.raceWindows(start: start, end: end) + [day]
            }
            let orders = ["0", "1"]
            var calls: [Request] = []
            for group in queries {
                for window in windows {
                    for order in orders {
                        let query = group + [URLQueryItem(name: "sorting", value: order)] + RankingSettings.dateParameters(window)
                        calls.append(Request(try current.call("ranking.recordsV2", method: "GET", query: query)))
                    }
                }
            }
            return try encoder.encode(["calls": calls])
        case .ranking:
            let settings = try JSONDecoder().decode(RankingSettings.self, from: Data(required(response).utf8))
            var query = try settings.defaultQuery() + [URLQueryItem(name: "sorting", value: points == true ? "1" : "0")]
            if let started {
                let start = Date(timeIntervalSince1970: started)
                if let periodEnd {
                    // The directory also reads the 14–30, 30–90 and 90–365 day windows.
                    guard (1.0...(275 * 86_400.0)).contains(periodEnd - started) else { throw ArchiveError.format }
                    query += RankingSettings.dateParameters(start...Date(timeIntervalSince1970: periodEnd))
                } else {
                    let window = ActivityBoxRacePortraits.window(around: start)
                    query += RankingSettings.dateParameters(earlier == true ? ActivityBoxRankingTime.earlier(window) : window)
                }
            }
            return try call(required(session).call("ranking.recordsV2", method: "GET", query: query))
        case .login:
            return try call(required(session).loginCall(.code(required(code))))
        case .confirm:
            do {
                let result = try required(session).authorized(response: Data(required(response).utf8), code: required(code),
                                                             email: email ?? previous?.signInAddress?.email, renewing: previous)
                return try save(result)
            } catch ActivityBoxAccountError.invalidCode {
                return Data(#"{"rejected":true}"#.utf8)
            }
        case .restore:
            let current = try required(session)
            guard current.deviceToken != nil else { throw ArchiveError.format }
            return try save(current)
        case .read:
            let current = try required(session)
            let key = action == "profile" ? current.profileAction : try required(action)
            guard ActivityBoxConnection.accountRoutes.contains(key) || Self.clubReads.contains(key),
                  key != "device.token", key != "login.basicLogin" else {
                throw ArchiveError.format
            }
            if key == "person.hasPerson" {
                return try call(current.call(key, method: "GET", query: current.raceLicenseQuery))
            }
            if key == "dashboard.dataV7" {
                return try call(current.call(key, method: "GET", query: [.init(name: "deviceLoginState", value: "1")]))
            }
            let query = race.map { [URLQueryItem(name: "sessionId", value: $0)] } ?? []
            return try call(current.call(key, method: "GET", query: query))
        case .license:
            var current = try required(session)
            let status = try JSONDecoder().decode(ActivityBoxSession.RaceLicenseStatus.self, from: Data(required(response).utf8))
            guard current.recoverRaceLicense(from: status, code: code) else { throw ArchiveError.format }
            return try save(current)
        case .orders:
            struct Order: Codable {
                struct Bill: Codable {
                    let id: String
                    let number: String?
                }
                let displayName, orderDate: String?
                let bills: [Bill]?
                var placed: Double?
            }
            var orders = try JSONDecoder().decode([Order].self, from: Data(required(response).utf8))
            for index in orders.indices {
                orders[index].placed = ActivityBoxDate.parse(orders[index].orderDate)?.timeIntervalSince1970
            }
            return try encoder.encode(["orders": orders])
        case .receipt:
            guard let bill, !bill.isEmpty else { throw ArchiveError.format }
            return try call(required(session).call("orders.downloadReceipt", method: "POST",
                                                  body: encoder.encode([bill]), accept: "application/pdf"))
        case .schedule:
            let items = try JSONDecoder().decode([ClubDashboardItem].self, from: Data(required(response).utf8))
            return try encoder.encode(items.compactMap(\.schedule).first ?? .init(closed: nil, days: []))
        case .membership:
            return try encoder.encode(JSONDecoder().decode(ClubMembershipStatus.self, from: Data(required(response).utf8)))
        case .messages:
            struct Message: Encodable {
                let title, text: String?
                let isRead: Bool?
                let sent: Double?
            }
            let rows = try JSONDecoder().decode([ClubMessage].self, from: Data(required(response).utf8))
            return try encoder.encode(["messages": rows.map {
                Message(title: $0.title, text: $0.text, isRead: $0.isRead,
                        sent: ActivityBoxDate.parse($0.date)?.timeIntervalSince1970)
            }])
        case .update:
            let profile = try JSONDecoder().decode(ActivityBoxProfile.self, from: Data(required(response).utf8))
            guard profile.permitsEditing(owner: try required(person)) else { throw ArchiveError.format }
            let current = try required(session)
            if let fields, photo == nil { return try call(current.profileCall(.fields(fields))) }
            if let photo, fields == nil { return try call(current.profileCall(.photo(photo)), binary: true) }
            throw ArchiveError.format
        case .saved:
            try ActivityBoxSession.validateProfileUpdate(Data(required(response).utf8))
            return Data("{}".utf8)
        case .profile:
            struct Profile: Encodable {
                let personId: String
                let name: String
                let alias: String?
                let races: Int?
                let best: String?
                let fields: ActivityBoxProfileFields
                let editable: Bool
                let first, second, third: Int?
                let since, latest: Double?
                let memberships: [Membership]
            }
            struct Membership: Encodable {
                let name: String?
                let expires: Double?
            }
            let profile = try JSONDecoder().decode(ActivityBoxProfile.self, from: Data(required(response).utf8))
            return try encoder.encode(Profile(personId: profile.personId, name: profile.displayName,
                                              alias: profile.displayAlias, races: profile.finishedRaces, best: profile.bestTime,
                                              fields: ActivityBoxProfileFields(profile), editable: profile.allowEdit == true,
                                              first: profile.firstPlaces, second: profile.secondPlaces, third: profile.thirdPlaces,
                                              since: profile.memberSinceDate?.timeIntervalSince1970,
                                              latest: profile.latestRaceDate?.timeIntervalSince1970,
                                              memberships: (profile.memberships ?? []).map {
                                                  Membership(name: $0.name, expires: $0.expiration?.timeIntervalSince1970)
                                              }))
        }
    }
}

func accountStep(_ data: Data) throws -> Data {
    try JSONDecoder().decode(AccountInput.self, from: data).run()
}
