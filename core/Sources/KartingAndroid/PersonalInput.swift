import Foundation
import KartingCore

struct PersonalInput: Decodable {
    let primary: LiveLinks.Board
    let secondary: LiveLinks.Board?
    let direct: Bool
    let person: String?
    let archive: Int?
    let started: Double?
    let records: [String]?
    let primo: Primo?

    struct Primo: Decodable {
        let member: String
        let nickname: String
        let race: String?
        let driver: String?
        let published: String?
    }

    func match(track: RaceTrack) throws -> Data {
        let race = primary.race
        var links = LiveBoardLinks()
        if direct, let secondary { links.update(primary: race, secondary: secondary.race, track: track) }
        var identity = PersonalTiming.Identity(person: person, archive: archive.flatMap {
            TimingProfileReference(track: track, kind: .driver, id: $0)
        })
        var candidate: PrimoLiveCandidate?
        if track == .primo, !direct, let primo {
            candidate = PrimoLiveCandidate(race: race, nickname: primo.nickname, member: primo.member)
            if let candidate, candidate.reference.raceID == primo.race, candidate.rowID == primo.driver {
                identity.verifiedPrimo = candidate.verified(by: primo.published)
            }
        }
        if direct, let started, let records, !records.isEmpty {
            let start = Date(timeIntervalSince1970: started)
            let window = ActivityBoxRacePortraits.window(around: start)
            let ranked = records.flatMap {
                (try? JSONDecoder().decode([ActivityBoxPilotRanking].self, from: Data($0.utf8))) ?? []
            }
            identity.portraits = ActivityBoxRacePortraits(track: track, startedAt: start, records: ranked,
                                                         windows: [window, ActivityBoxRankingTime.earlier(window)])
        }
        let row = PersonalTiming.match(in: race, track: track, origin: direct ? .activityBox : .standard,
                                       links: links, identity: identity, publicBoard: !direct)
        struct Match: Encodable {
            let id: String?
            let candidate: String?
        }
        return try JSONEncoder().encode(Match(id: row?.id, candidate: candidate?.rowID))
    }
}
