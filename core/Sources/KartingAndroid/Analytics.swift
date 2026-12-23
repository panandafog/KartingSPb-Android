import Foundation
import KartingCore

struct ProgressRequest: Decodable {
    struct Run: Decodable {
        let id: String
        let date: Double?
        let time: String?
        let position: Int?
        var start: Date? { date.map(Date.init(timeIntervalSince1970:)) }
        var lap: Int? { ArchiveTime.milliseconds(time) }
    }

    struct Output: Encodable {
        struct Point: Encodable { let id: String; let ms: Int }
        let start, end, previous, next: Double?
        let races, days: Int
        let best, mean: Int?
        let wins, podiums: Int
        let position: Double?
        let points: [Point]
    }

    let period: String
    let start: Double?
    let runs: [Run]

    func result(preserveOrder: Bool = false) throws -> Output {
        let selected: ProgressPeriod = switch period {
        case "day": .day
        case "week": .week
        case "month": .month
        case "year": .year
        case "all": .all
        default: throw ArchiveError.format
        }
        let filter = ProgressFilter(period: selected, start: start.map(Date.init(timeIntervalSince1970:)))
        let intervals = selected.intervals(for: runs.compactMap(\.start))
        let interval = filter.interval(in: intervals)
        let index = interval.flatMap { intervals.firstIndex(of: $0) }
        let entries = runs.filter { filter.includes($0.start, in: interval) }
        let stats = PersonalRaceStats(positions: entries.compactMap(\.position), times: entries.compactMap(\.lap),
                                      dates: entries.compactMap(\.start))
        let trend = LapTrend(points: entries.compactMap { run in
            guard let date = run.start, let ms = run.lap, ms > 0 else { return nil }
            return LapTrendPoint(id: run.id, title: "", date: date, milliseconds: ms)
        })
        let points: [Output.Point]
        if preserveOrder {
            // The Primo series already has a display order. Keep undated points for the all-time chart.
            points = entries.compactMap { run in
                guard let ms = run.lap, ms > 0 else { return nil }
                return Output.Point(id: run.id, ms: ms)
            }
        } else {
            points = trend.points.map { .init(id: $0.id, ms: $0.milliseconds) }
        }
        func adjacent(_ delta: Int) -> Double? {
            guard let index, intervals.indices.contains(index + delta) else { return nil }
            return intervals[index + delta].start.timeIntervalSince1970
        }
        return Output(start: interval?.start.timeIntervalSince1970, end: interval?.end.timeIntervalSince1970,
                      previous: adjacent(-1), next: adjacent(1), races: entries.count, days: stats.dates.count,
                      best: stats.best, mean: stats.laps?.mean, wins: stats.wins, podiums: stats.podiums, position: stats.average,
                      points: points)
    }
}

// Reduce each HTML response before passing it back to the JVM. Keep only the evidence needed for a fleet comparison.
struct KartSample: Codable {
    let track: RaceTrack
    let id: Int
    let average: Int?
    let count: Int
    let runs: [KartPaceAdjustment.ArchiveRun]

    init(html: String, track: RaceTrack, id: Int) throws {
        guard let reference = TimingProfileReference(track: track, kind: .kart, id: id) else { throw ArchiveError.format }
        let profile = try TimingProfileParser.parse(html, reference: reference)
        let sample = KartLapSample(results: profile.results)
        self.track = track
        self.id = id
        average = sample.averageLap
        count = sample.heatCount
        runs = sample.driverResults.compactMap(KartPaceAdjustment.ArchiveRun.init)
    }

    struct Score: Encodable {
        let id, count: Int
        let average, group, comparisons: Int?
        let percent: Double?
    }

    static func scores(_ data: Data, track: RaceTrack, days: Int, now: Date = .now) throws -> [Score] {
        guard TimingPeriod.allCases.contains(where: { $0.days == days }) else { throw ArchiveError.format }
        let samples = try JSONDecoder().decode([KartSample].self, from: data)
        guard samples.allSatisfy({ $0.track == track }) else { throw ArchiveError.format }
        let dates = now.addingTimeInterval(-Double(days * 86400))...now
        let evidence = samples.flatMap { sample in
            sample.runs.compactMap {
                $0.sample(kart: String(sample.id), track: track, dates: dates, source: .publicArchive)
            }
        }
        let scores = KartPaceAdjustment.scores(samples: evidence)
        return samples.map { sample in
            let score = scores[String(sample.id)]
            return Score(id: sample.id, count: sample.count, average: sample.average, group: score?.group,
                         comparisons: score?.comparisons, percent: score?.percent)
        }
    }
}
