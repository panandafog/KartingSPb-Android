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

    func match(track: RaceTrack) throws -> Data {
        let race = primary.race
        var links = LiveBoardLinks()
        if direct, let secondary { links.update(primary: race, secondary: secondary.race, track: track) }
        var identity = PersonalTiming.Identity(person: person, archive: archive.flatMap {
            TimingProfileReference(track: track, kind: .driver, id: $0)
        })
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
        struct Match: Encodable { let id: String? }
        return try JSONEncoder().encode(Match(id: row?.id))
    }
}
