import KartingCore

/// Keep JNI payloads limited to visible aggregates. Use Unix seconds throughout.
struct KartInsight: Encodable {
    struct DailyBest: Encodable {
        let day: Double
        let timeMS: Int
    }

    struct Swap: Encodable {
        let firstStart, lastStart: Double
        let opponent: String
        let kartFirstMS, opponentFirstMS, gapMS: Double
        let agree: Bool
    }

    struct Rotation: Encodable {
        struct Entry: Encodable {
            let kart: String
            let deltaMS: Double
            let bestRank, worstRank: Int
        }
        let firstStart, lastStart, meanMS: Double
        let entries: [Entry]
    }

    let saved: Bool
    let configuration: String?
    let drivers, fastestMS: Int
    let secondDriverMS, threeDriverMS: Int?
    let medianDailyBestMS: Double?
    let dailyBests: [DailyBest]
    let swaps: [Swap]
    let rotations: [Rotation]

    init(_ group: KartPaceAdjustment.Insight) {
        let row = group.benchmark
        saved = row.source == .activityBoxSaved
        configuration = row.configuration
        drivers = row.drivers
        fastestMS = row.fastestMS
        secondDriverMS = row.secondDriverMS
        threeDriverMS = row.threeDriverMS
        medianDailyBestMS = row.medianDailyBestMS
        dailyBests = row.dailyBests.map { DailyBest(day: $0.day.timeIntervalSince1970, timeMS: $0.timeMS) }
        swaps = group.swaps.map {
            Swap(firstStart: $0.firstStart.timeIntervalSince1970, lastStart: $0.lastStart.timeIntervalSince1970,
                 opponent: $0.opponent, kartFirstMS: $0.kartFirstMS, opponentFirstMS: $0.opponentFirstMS,
                 gapMS: $0.gapMS, agree: $0.agree)
        }
        rotations = group.rotations.map {
            Rotation(firstStart: $0.firstStart.timeIntervalSince1970, lastStart: $0.lastStart.timeIntervalSince1970,
                     meanMS: $0.meanMS, entries: $0.entries.map { entry in
                         .init(kart: entry.kart, deltaMS: entry.deltaMS,
                               bestRank: entry.rankRange.lowerBound, worstRank: entry.rankRange.upperBound)
                     })
        }
    }
}
