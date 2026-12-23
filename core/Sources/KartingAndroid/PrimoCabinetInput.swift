import Foundation
import KartingCore

// The Android client owns passwords, cookies and HTTP. This bridge only
// builds website routes/filters and decodes the resulting pages.
struct PrimoCabinetInput: Decodable {
    enum Operation: String, Decodable {
        case routes, checkLogin, ranking, fields, page, member, profile, card, personal
    }
    let operation: Operation
    let html: String?
    let ranking: PrimoCabinet.Ranking?
    let selection: PrimoCabinet.Selection?
    let start: Int?
    let login: String?
    let memberID: String?
    let own: Bool?
    let searched: Bool?
    let personal: PrimoPersonalInput?

    private struct Routes: Encodable {
        let login = PrimoCabinet.loginURL
        let post = PrimoCabinet.loginEndpoint
        let results = PrimoCabinet.resultsURL
        let page = PrimoCabinet.resultsEndpoint
        let dashboard = PrimoCabinet.dashboard
        let fields: [String: String]
    }

    func response() throws -> Data {
        let encoder = JSONEncoder()
        do {
            switch operation {
            case .personal:
                guard let personal else { throw ArchiveError.format }
                return try personal.response()
            case .routes:
                return try encoder.encode(Routes(fields: PrimoCabinet.loginFields(login: login ?? "")))
            case .checkLogin:
                try PrimoCabinet.checkLogin(html ?? "")
                return Data("{}".utf8)
            case .ranking:
                return try encoder.encode(PrimoCabinet.parseRanking(html ?? ""))
            case .fields:
                guard let ranking, let selection, let start, start > 0 else { throw ArchiveError.format }
                return try encoder.encode(PrimoCabinet.fields(selection, start: start, config: ranking))
            case .page:
                return try encoder.encode(PrimoCabinet.parsePage(Data((html ?? "").utf8), searched: searched == true))
            case .member, .profile:
                guard let memberID, !memberID.isEmpty, let own else { throw ArchiveError.format }
                if operation == .member {
                    return try encoder.encode(["url": PrimoCabinet.memberURL(memberID, own: own)])
                }
                return try encoder.encode(PrimoCabinet.parseMemberProfile(html ?? "", memberID: memberID, own: own))
            case .card:
                return try encoder.encode(PrimoCabinet.parseMemberCard(html ?? ""))
            }
        } catch PrimoCabinetError.expired {
            return try encoder.encode(["error": "expired"])
        } catch PrimoCabinetError.credentials {
            return try encoder.encode(["error": "credentials"])
        }
    }
}
