import Foundation
import KartingCore

// The bridge has no account state. Only the platform keeps sessions and performs HTTP calls.
private struct AccountInput: Decodable {
    enum Step: String, Decodable {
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
        func call(_ request: ActivityBoxCall) throws -> Data {
            struct Request: Encodable {
                let url: URL
                let headers: [String: String]
                let method: String
                let body: String?
            }
            return try encoder.encode(Request(url: request.url, headers: request.headers, method: request.method,
                                              body: request.body.map { String(decoding: $0, as: UTF8.self) }))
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
            return try save(connection().session(catalogue: Data(required(response).utf8), refreshing: session))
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
        case .ranking:
            let settings = try JSONDecoder().decode(RankingSettings.self, from: Data(required(response).utf8))
            var query = try settings.defaultQuery() + [URLQueryItem(name: "sorting", value: "0")]
            if let started {
                let window = ActivityBoxRacePortraits.window(around: Date(timeIntervalSince1970: started))
                query += RankingSettings.dateParameters(earlier == true ? ActivityBoxRankingTime.earlier(window) : window)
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
            guard ActivityBoxConnection.accountRoutes.contains(key), key != "device.token", key != "login.basicLogin" else {
                throw ArchiveError.format
            }
            let query = race.map { [URLQueryItem(name: "sessionId", value: $0)] } ?? []
            return try call(current.call(key, method: "GET", query: query))
        case .profile:
            struct Profile: Encodable {
                let personId: String
                let name: String
                let alias: String?
                let races: Int?
                let best: String?
            }
            let profile = try JSONDecoder().decode(ActivityBoxProfile.self, from: Data(required(response).utf8))
            return try encoder.encode(Profile(personId: profile.personId, name: profile.displayName,
                                              alias: profile.displayAlias, races: profile.finishedRaces, best: profile.bestTime))
        }
    }
}

func accountStep(_ data: Data) throws -> Data {
    try JSONDecoder().decode(AccountInput.self, from: data).run()
}
