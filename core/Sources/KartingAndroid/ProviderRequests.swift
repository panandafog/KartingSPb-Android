import Foundation
import KartingCore

/// Only transport metadata crosses this boundary. Do not send session data here.
struct ProviderRequest: Decodable {
    enum Operation: String, Decodable {
        case location, configuration, history, heat, profile, ranking, failure
    }

    let operation: Operation
    let id: Int?
    let cursor: Int?
    let preferActivityBox: Bool?
    let publicCatalog: Bool?
    let days: Int?
    let karts: Bool?
    let status: Int?
    let authenticated: Bool?
    let malformed: Bool?
    let transient: Bool?

    func response(for track: RaceTrack) throws -> Data {
        let encoder = JSONEncoder()
        switch operation {
        case .location:
            return try encoder.encode(["website": track.clubWebsite.absoluteString, "hours": track.regularHours,
                                       "google": track.googleDirections.absoluteString,
                                       "yandex": track.yandexDirections.absoluteString,
                                       "twoGIS": track.twoGISDirections.absoluteString])
        case .configuration:
            let plan = LiveFeedPlan(track: track, preferActivityBox: preferActivityBox ?? true,
                                    supportsKartChronoLive: false)
            return try encoder.encode(Configuration(
                usesBox: track.usesActivityBox,
                directLive: plan.primary == .activityBox,
                publicFallback: plan.fallback == .publicBoard,
                timeoutMillis: LiveFeedPlan.firstSnapshotTimeout * 1000,
                socket: plan.primary == .apex ? ApexLiveState.socket : TimingRoutes.publicSocket,
                origin: plan.primary == .apex ? ApexLiveState.origin : TimingRoutes.publicOrigin,
                subscription: plan.primary == .apex ? "" : TimingRoutes.subscription(for: track)
            ))
        case .history, .heat:
            let archive = publicCatalog == true ? track.catalogArchive : track.historyArchive
            let direct = archive == .kartChrono
            let url: URL
            if operation == .history {
                guard cursor == nil || (!direct && (cursor ?? 0) > 0) else { throw ArchiveError.format }
                switch archive {
                case .kartChrono: url = TimingRoutes.kartChronoArchive
                case .kartCenter: url = PrimoArchiveParser.historyURL(before: cursor)
                case .timing: url = TimingArchiveParser.historyURL(for: track, before: cursor)
                }
            } else {
                guard let id, id > 0 else { throw ArchiveError.format }
                switch archive {
                case .kartChrono: url = TimingRoutes.kartChronoResults(id)
                case .kartCenter: url = PrimoArchiveParser.url.appending(path: String(id))
                case .timing: url = TimingRoutes.results(on: track, id: id)
                }
            }
            return try encoder.encode(Route(url: url, kartChrono: direct))
        case .profile:
            guard track != .primo else { throw ArchiveError.format }
            guard let id, let reference = TimingProfileReference(track: track, kind: karts == true ? .kart : .driver, id: id) else {
                throw ArchiveError.format
            }
            if karts == true {
                guard let period = TimingPeriod.allCases.first(where: { $0.days == days }) else { throw ArchiveError.format }
                return try encoder.encode(Route(url: TimingProfileParser.url(for: reference, period: period)))
            }
            return try encoder.encode(Route(url: reference.url))
        case .ranking:
            guard track != .primo else { throw ArchiveError.format }
            guard let period = TimingPeriod.allCases.first(where: { $0.days == days }) else { throw ArchiveError.format }
            let scope = TimingRankingScope(track: track, period: period)
            return try encoder.encode(Route(url: TimingProfileParser.rankingURL(for: scope, kind: karts == true ? .kart : .driver)))
        case .failure:
            let action = ReadPolicy.action(status: status, authenticated: authenticated == true,
                                           transientNetworkFailure: transient == true)
            return try encoder.encode(Decision(
                renew: action == .renewSession,
                retryMillis: action == .retry ? ReadPolicy.retryDelaySeconds * 1000 : nil,
                alternate: ReadPolicy.canSwitchFormat(status: status, malformed: malformed == true)
            ))
        }
    }

    private struct Configuration: Encodable {
        let usesBox, directLive, publicFallback: Bool
        let timeoutMillis: Int
        let socket: URL
        let origin, subscription: String
    }

    private struct Route: Encodable {
        let url: URL
        var kartChrono = false
    }

    private struct Decision: Encodable {
        let renew: Bool
        let retryMillis: Int?
        let alternate: Bool
    }
}
