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
        struct Interval: Encodable { let start, end: Double }
        let start, end, previous, next: Double?
        let intervals: [Interval]
        let indices: [Int]?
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
        // Include untimed finishes in the list and counts, even when they have no point on the chart.
        let indices = selected == .all ? nil : runs.indices.filter { filter.includes(runs[$0].start, in: interval) }
        let entries = indices?.map { runs[$0] } ?? runs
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
                      previous: adjacent(-1), next: adjacent(1),
                      intervals: intervals.map { .init(start: $0.start.timeIntervalSince1970, end: $0.end.timeIntervalSince1970) },
                      indices: indices, races: entries.count, days: stats.dates.count,
                      best: stats.best, mean: stats.laps?.mean, wins: stats.wins, podiums: stats.podiums, position: stats.average,
                      points: points)
    }
}

// Reduce each archive page before returning it to the JVM. Keep the winning run per heat
// for the card, but retain all confirmed drivers for KartingCore's pace comparison.
struct KartSample: Codable {
    struct Heat: Codable {
        let archive, saved: Int?
        let title: String
        let date: Double?
        let label, driver: String?
        var ms: Int
        var driverID: Int?
    }

    let track: RaceTrack
    let id: Int
    let heats: [Heat]
    let runs: [KartPaceAdjustment.ArchiveRun]

    init(html: String, track: RaceTrack, id: Int) throws {
        guard let reference = TimingProfileReference(track: track, kind: .kart, id: id) else { throw ArchiveError.format }
        let profile = try TimingProfileParser.parse(html, reference: reference)
        let sample = KartLapSample(results: profile.results)
        self.track = track
        self.id = id
        heats = sample.results.map { result in
            Heat(archive: result.heat.id, saved: nil, title: result.heat.name,
                 date: result.date?.timeIntervalSince1970, label: result.when, driver: result.counterpartName, ms: result.lapTime,
                 driverID: result.counterpart?.kind == .driver ? result.counterpart?.id : nil)
        }
        runs = sample.driverResults.compactMap(KartPaceAdjustment.ArchiveRun.init)
    }

    static func number(_ raw: String?) -> String? {
        guard let label = raw?.trimmingCharacters(in: .whitespacesAndNewlines) else { return nil }
        let digits = label.dropFirst(label.hasPrefix("#") ? 1 : 0)
        let number = digits.dropFirst(digits.hasPrefix("№") ? 1 : 0)
        guard let kart = ActivityBoxKartRecord.kartNumber(String(number)), kart != "–", kart != "—" else { return nil }
        if let n = Int(kart) { return n > 0 ? String(n) : nil }
        return kart
    }

    struct Score: Encodable {
        let id: String
        let heats: [Heat]
        let trend: KartPaceAdjustment.Trend?
        let insights: [KartInsight]?
        let matches: [KartPaceAdjustment.HeadToHead]
        let best, average, group, comparisons, drivers: Int?
        let percent: Double?
    }

    private struct Input: Decodable {
        struct Finish: Decodable {
            struct Lap: Decodable {
                let kart, person, driver: String?
                let ms: Int
            }
            let start: Double?
            let seen, end: Double
            let title: String
            let laps: [Lap]

            func overlaps(_ date: Double?) -> Bool {
                guard let date else { return true }
                if let start { return abs(date - start) < 60 }
                return seen - 1800 <= date && date <= end
            }
        }
        let trends: Bool?
        let insights: Bool?
        let method: String?
        let samples: [KartSample]
        let finishes: [Finish]
        let now: Double
    }

    static func scores(_ data: Data, track: RaceTrack, days: Int) throws -> [Score] {
        let input = try JSONDecoder().decode(Input.self, from: data)
        guard let period = TimingPeriod.allCases.first(where: { $0.days == days }),
              input.samples.allSatisfy({ $0.track == track }),
              input.finishes.isEmpty || track.usesActivityBox else { throw ArchiveError.format }
        let end = Date(timeIntervalSince1970: input.now)
        let dates = end.addingTimeInterval(-Double(days * 86400))...end
        var heats: [String: [Heat]] = [:]
        var best: [String: Int] = [:]
        var evidence: [KartPaceAdjustment.Sample] = []
        for sample in input.samples {
            let number = String(sample.id)
            guard heats[number] == nil else { continue }
            // The archive URL is already scoped to the period. Some legacy rows have no date.
            let rows = sample.heats.filter { heat in
                heat.ms > 0 && (heat.date.map { dates.contains(Date(timeIntervalSince1970: $0)) } ?? true)
            }
            heats[number] = rows
            best[number] = rows.map(\.ms).min()
            evidence += sample.runs.compactMap {
                $0.sample(kart: number, track: track, dates: dates, source: .publicArchive)
            }
        }
        for (index, race) in input.finishes.enumerated() {
            let timestamp = race.start ?? race.seen
            let date = Date(timeIntervalSince1970: timestamp)
            guard dates.contains(date), race.end <= input.now else { continue }
            let groups = Dictionary(grouping: race.laps.filter { $0.ms > 0 }) { number($0.kart) }
            for (key, laps) in groups {
                guard let kart = key, let fastest = laps.min(by: { $0.ms < $1.ms }) else { continue }
                best[kart] = min(best[kart] ?? fastest.ms, fastest.ms)
                var rows = heats[kart] ?? []
                let matches = rows.indices.filter { rows[$0].archive != nil && race.overlaps(rows[$0].date) }
                if !matches.isEmpty {
                    // An uncertain overlap must not add another heat to the average.
                    if matches.count == 1, let i = matches.first, rows[i].date != nil,
                       race.start != nil, fastest.ms < rows[i].ms {
                        rows[i] = Heat(archive: rows[i].archive, saved: index, title: rows[i].title, date: rows[i].date,
                                       label: nil, driver: fastest.driver, ms: fastest.ms)
                        heats[kart] = rows
                    }
                    continue
                }
                if let i = rows.firstIndex(where: { row in
                    guard let prior = row.saved else { return false }
                    let other = input.finishes[prior]
                    if let start = race.start, let previous = other.start { return start == previous }
                    return row.ms == fastest.ms && row.title == race.title && abs(race.end - other.end) < 60
                }) {
                    if rows[i].ms <= fastest.ms { continue }
                    rows.remove(at: i)
                }
                rows.append(Heat(archive: nil, saved: index, title: race.title, date: timestamp,
                                 label: nil, driver: fastest.driver, ms: fastest.ms))
                heats[kart] = rows
            }
        }
        // Only retained live heats count towards the adjusted score, never standalone records.
        for (kart, rows) in heats {
            for row in rows {
                guard row.archive == nil, let index = row.saved, let timestamp = row.date else { continue }
                let race = input.finishes[index]
                for lap in race.laps where lap.ms > 0 && number(lap.kart) == kart {
                    guard let person = ActivityBoxPilotIdentity.id(lap.person) else { continue }
                    evidence.append(.init(kart: kart, driver: .activityBox(person), source: .activityBoxSaved,
                                          date: Date(timeIntervalSince1970: timestamp), configuration: nil,
                                          heatID: String(index), time: lap.ms))
                }
            }
        }
        guard let method = KartPaceAdjustment.Method(rawValue: input.method ?? "classic") else { throw ArchiveError.format }
        let trends = input.trends == true ? KartPaceAdjustment.trends(samples: evidence, period: period, now: end) : [:]
        let insights = input.insights == true ? KartPaceAdjustment.insights(samples: evidence) : [:]
        let matches = KartPaceAdjustment.headToHead(samples: evidence)
        let scores = KartPaceAdjustment.scores(samples: evidence, method: method)
        return heats.keys.sorted().map { id in
            let rows = (heats[id] ?? []).sorted { ($0.date ?? 0) > ($1.date ?? 0) }
            let average = rows.isEmpty ? nil : Int((rows.reduce(0.0) { $0 + Double($1.ms) } / Double(rows.count)).rounded())
            let score = scores[id]
            return Score(id: id, heats: rows, trend: trends[id], insights: insights[id]?.map(KartInsight.init),
                         matches: matches[id] ?? [], best: best[id], average: average, group: score?.group,
                         comparisons: score?.comparisons, drivers: score?.drivers, percent: score?.percent)
        }
    }
}
