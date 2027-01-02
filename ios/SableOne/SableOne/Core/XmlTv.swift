import Foundation
import zlib

enum XmlTvDate {
    static func parse(_ raw: String) -> Date? {
        let s = raw.trimmingCharacters(in: .whitespaces)
        var digits = ""
        var i = s.startIndex
        while i < s.endIndex, s[i].isNumber {
            digits.append(s[i])
            i = s.index(after: i)
        }
        guard digits.count >= 8 else { return nil }
        func num(_ start: Int, _ length: Int) -> Int {
            guard digits.count >= start + length else { return 0 }
            let a = digits.index(digits.startIndex, offsetBy: start)
            let b = digits.index(a, offsetBy: length)
            return Int(digits[a..<b]) ?? 0
        }
        let rest = String(s[i...]).trimmingCharacters(in: .whitespaces)
        var offset = 0
        if let first = rest.first, first == "+" || first == "-" {
            let od = rest.dropFirst().filter(\.isNumber)
            let sign = first == "-" ? -1 : 1
            if od.count >= 4 {
                let hours = Int(od.prefix(2)) ?? 0
                let minutes = Int(od.dropFirst(2).prefix(2)) ?? 0
                offset = (hours * 3600 + minutes * 60) * sign
            } else if !od.isEmpty {
                offset = (Int(od.prefix(2)) ?? 0) * 3600 * sign
            }
        }
        var components = DateComponents()
        components.calendar = Calendar(identifier: .gregorian)
        components.timeZone = TimeZone(secondsFromGMT: 0)
        components.year = num(0, 4)
        components.month = num(4, 2)
        components.day = num(6, 2)
        components.hour = num(8, 2)
        components.minute = num(10, 2)
        components.second = num(12, 2)
        guard let date = components.date else { return nil }
        return date.addingTimeInterval(TimeInterval(-offset))
    }
}

enum EpisodeNumber {
    struct Parsed {
        var season: Int?
        var episode: Int?
        var label: String?
    }

    static func parse(system: String?, value: String) -> Parsed {
        let v = value.trimmingCharacters(in: .whitespaces)
        if system == "xmltv_ns" {
            let parts = v.split(separator: ".").map { $0.split(separator: "/").first.map(String.init)?.trimmingCharacters(in: .whitespaces) ?? "" }
            let season = Int(parts[safe: 0] ?? "").map { $0 + 1 }
            let episode = Int(parts[safe: 1] ?? "").map { $0 + 1 }
            return Parsed(season: season, episode: episode, label: label(season, episode))
        }
        if system == nil || system == "onscreen" || system == "SxxExx" {
            if let match = v.range(of: #"[Ss](\d{1,3})\s*[Ee](\d{1,4})"#, options: .regularExpression) {
                let body = String(v[match])
                let nums = body.uppercased().replacingOccurrences(of: " ", with: "").dropFirst().split(separator: "E")
                let season = Int(nums[safe: 0] ?? "")
                let episode = Int(nums[safe: 1] ?? "")
                return Parsed(season: season, episode: episode, label: label(season, episode))
            }
            return Parsed(season: nil, episode: nil, label: v.isEmpty ? nil : v)
        }
        return Parsed(season: nil, episode: nil, label: nil)
    }

    static func label(_ season: Int?, _ episode: Int?) -> String? {
        switch (season, episode) {
        case let (s?, e?): return String(format: "S%02dE%02d", s, e)
        case let (nil, e?): return String(format: "E%02d", e)
        case let (s?, nil): return String(format: "S%02d", s)
        default: return nil
        }
    }
}

final class XmlTvParser: NSObject, XMLParserDelegate {
    var keepFrom = Date.distantPast
    var keepUntil = Date.distantFuture
    private(set) var channels: [EpgChannel] = []
    private(set) var programmes: [EpgProgramme] = []

    private var currentElement = ""
    private var text = ""
    private var channelID: String?
    private var channelNames: [String] = []
    private var channelIcon: String?
    private var inProgramme = false
    private var skip = false
    private var programmeChannel = ""
    private var programmeStart: Date?
    private var programmeStop: Date?
    private var title = ""
    private var subtitle: String?
    private var desc: String?
    private var categories: [String] = []
    private var season: Int?
    private var episode: Int?
    private var episodeLabel: String?
    private var isNew = false
    private var previouslyShown = false
    private var icon: String?
    private var episodeSystem: String?

    func parse(_ data: Data) throws {
        let xml = try Gzip.maybeGunzip(data)
        channels = []
        programmes = []
        let parser = XMLParser(data: xml)
        parser.delegate = self
        parser.shouldProcessNamespaces = false
        guard parser.parse() else {
            throw parser.parserError ?? NSError(domain: "XmlTv", code: 1, userInfo: [NSLocalizedDescriptionKey: "The guide could not be read."])
        }
    }

    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        currentElement = elementName
        text = ""
        switch elementName {
        case "channel":
            channelID = attributeDict["id"] ?? ""
            channelNames = []
            channelIcon = nil
        case "programme":
            let start = attributeDict["start"].flatMap(XmlTvDate.parse)
            let stop = attributeDict["stop"].flatMap(XmlTvDate.parse)
            let ch = attributeDict["channel"]
            inProgramme = true
            if let start, let ch {
                skip = (stop ?? start.addingTimeInterval(4 * 3600)) < keepFrom || start > keepUntil
                programmeChannel = ch
                programmeStart = start
                programmeStop = stop
            } else {
                skip = true
            }
            title = ""
            subtitle = nil
            desc = nil
            categories = []
            season = nil
            episode = nil
            episodeLabel = nil
            isNew = false
            previouslyShown = false
            icon = nil
            episodeSystem = nil
        case "icon":
            let src = attributeDict["src"]
            if inProgramme { icon = src } else if channelID != nil { channelIcon = src }
        case "episode-num":
            episodeSystem = attributeDict["system"]
        case "new":
            if inProgramme { isNew = true }
        case "previously-shown":
            if inProgramme { previouslyShown = true }
        default:
            break
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        text += string
    }

    func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !inProgramme, let channelID {
            if elementName == "display-name", !value.isEmpty { channelNames.append(value) }
            if elementName == "channel" {
                channels.append(EpgChannel(id: channelID, displayNames: channelNames, icon: channelIcon))
                self.channelID = nil
            }
        } else if inProgramme {
            switch elementName {
            case "title":
                if title.isEmpty, !value.isEmpty { title = value }
            case "sub-title":
                if subtitle == nil, !value.isEmpty { subtitle = value }
            case "desc":
                if desc == nil, !value.isEmpty { desc = value }
            case "category":
                if !value.isEmpty, !categories.contains(value) { categories.append(value) }
            case "episode-num":
                let parsed = EpisodeNumber.parse(system: episodeSystem, value: value)
                if season == nil { season = parsed.season }
                if episode == nil { episode = parsed.episode }
                if let label = parsed.label, episodeLabel == nil || (parsed.season != nil && episodeLabel?.hasPrefix("S") == false) {
                    episodeLabel = label
                }
            case "programme":
                if !skip, let programmeStart {
                    programmes.append(
                        EpgProgramme(
                            channelID: programmeChannel,
                            start: programmeStart,
                            stop: programmeStop,
                            title: title.isEmpty ? "Untitled" : title,
                            subtitle: subtitle,
                            desc: desc,
                            categories: categories,
                            season: season,
                            episode: episode,
                            episodeLabel: episodeLabel,
                            isNew: isNew,
                            previouslyShown: previouslyShown,
                            icon: icon
                        )
                    )
                }
                inProgramme = false
            default:
                break
            }
        }
        text = ""
    }
}

enum Gzip {
    static func maybeGunzip(_ data: Data) throws -> Data {
        guard data.count >= 2, data[0] == 0x1f, data[1] == 0x8b else { return data }
        return try gunzip(data)
    }

    static func gunzip(_ data: Data) throws -> Data {
        var stream = z_stream()
        var status = inflateInit2_(&stream, 15 + 32, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard status == Z_OK else { throw NSError(domain: "Gzip", code: Int(status)) }
        defer { inflateEnd(&stream) }

        var output = Data()
        let chunk = 64 * 1024
        try data.withUnsafeBytes { raw in
            guard let base = raw.bindMemory(to: Bytef.self).baseAddress else { return }
            stream.next_in = UnsafeMutablePointer(mutating: base)
            stream.avail_in = uInt(data.count)
            var buffer = [UInt8](repeating: 0, count: chunk)
            repeat {
                let written: Int = buffer.withUnsafeMutableBytes { outRaw in
                    stream.next_out = outRaw.bindMemory(to: Bytef.self).baseAddress
                    stream.avail_out = uInt(chunk)
                    status = inflate(&stream, Z_NO_FLUSH)
                    return chunk - Int(stream.avail_out)
                }
                if written > 0 { output.append(buffer, count: written) }
                if status == Z_STREAM_END { break }
                if status != Z_OK {
                    throw NSError(domain: "Gzip", code: Int(status), userInfo: [NSLocalizedDescriptionKey: "The compressed guide could not be opened."])
                }
            } while stream.avail_out == 0 || stream.avail_in > 0
        }
        return output
    }
}

enum GuideTime {
    static func floorToHalfHour(_ date: Date) -> Date {
        let seconds = Int(date.timeIntervalSince1970)
        return Date(timeIntervalSince1970: TimeInterval(seconds - (seconds % 1800)))
    }

    struct Cell {
        var programme: EpgProgramme?
        var start: Date
        var end: Date
    }

    static func cells(_ programmes: [EpgProgramme], from: Date, to: Date) -> [Cell] {
        guard from < to else { return [] }
        var out: [Cell] = []
        var cursor = from
        for programme in programmes.sorted(by: { $0.start < $1.start }) {
            let pEnd = programme.end
            if pEnd <= from || programme.start >= to { continue }
            let end = min(pEnd, to)
            if end <= cursor { continue }
            let start = max(max(programme.start, from), cursor)
            if start > cursor { out.append(Cell(programme: nil, start: cursor, end: start)) }
            out.append(Cell(programme: programme, start: start, end: end))
            cursor = end
        }
        if cursor < to { out.append(Cell(programme: nil, start: cursor, end: to)) }
        return out
    }
}

private extension Array {
    subscript(safe index: Int) -> Element? {
        indices.contains(index) ? self[index] : nil
    }
}
