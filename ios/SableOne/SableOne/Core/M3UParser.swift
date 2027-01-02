import Foundation

struct M3UPlaylist {
    var epgURLs: [String]
    var channels: [LiveChannel]
}

enum M3UParser {
    static func isStreamURL(_ url: String) -> Bool {
        guard let parsed = URL(string: url), let scheme = parsed.scheme?.lowercased() else { return false }
        return ["http", "https", "rtsp", "rtsps", "rtmp", "rtmps", "udp", "rtp", "mms", "srt"].contains(scheme)
    }

    static func parse(_ text: String, playlistID: String) -> M3UPlaylist {
        var epg: [String] = []
        var channels: [LiveChannel] = []
        var pending: [String: String] = [:]
        var pendingTitle: String?
        var pendingGroup: String?
        var userAgent: String?
        var referrer: String?
        var used = Set<String>()
        let body = text.hasPrefix("\u{FEFF}") ? String(text.dropFirst()) : text

        for raw in body.split(whereSeparator: \.isNewline) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty { continue }
            if line.hasPrefix("#EXTM3U") {
                let attrs = attributes(String(line.dropFirst(7)))
                for key in ["url-tvg", "x-tvg-url", "tvg-url"] {
                    attrs[key]?.split(separator: ",").forEach {
                        let u = $0.trimmingCharacters(in: .whitespaces)
                        if !u.isEmpty && !epg.contains(u) { epg.append(u) }
                    }
                }
            } else if line.hasPrefix("#EXTINF:") {
                let split = splitTitle(String(line.dropFirst(8)))
                pending = attributes(split.0)
                pendingTitle = split.1
            } else if line.hasPrefix("#EXTGRP:") {
                pendingGroup = String(line.dropFirst(8)).trimmingCharacters(in: .whitespaces)
            } else if line.hasPrefix("#EXTVLCOPT:") {
                let opt = String(line.dropFirst(11))
                if let value = optionValue(opt, "http-user-agent") { userAgent = value }
                if let value = optionValue(opt, "http-referrer") ?? optionValue(opt, "http-referer") { referrer = value }
            } else if line.hasPrefix("#") {
                continue
            } else if isStreamURL(line) {
                let tvgName = nonEmpty(pending["tvg-name"])
                let name = (nonEmpty(pendingTitle) ?? tvgName ?? fallbackName(line)).trimmingCharacters(in: .whitespaces)
                let tvgID = nonEmpty(pending["tvg-id"])
                let base = "\(playlistID)|\(tvgID ?? name)"
                var key = base
                var n = 2
                while used.contains(key) {
                    key = "\(base)#\(n)"
                    n += 1
                }
                used.insert(key)
                let number = Int((pending["tvg-chno"] ?? pending["channel-number"] ?? pending["tvg-num"] ?? "").trimmingCharacters(in: .whitespaces))
                let stream = line
                let hls = stream.lowercased().contains(".m3u8") ? stream : nil
                channels.append(
                    LiveChannel(
                        key: key,
                        playlistID: playlistID,
                        name: name,
                        tvgID: tvgID,
                        tvgName: tvgName,
                        logo: nonEmpty(pending["tvg-logo"] ?? pending["logo"]),
                        group: nonEmpty(pending["group-title"]) ?? nonEmpty(pendingGroup),
                        number: number,
                        streamURL: stream,
                        hlsURL: hls,
                        userAgent: nonEmpty(pending["user-agent"]) ?? userAgent,
                        referrer: referrer,
                        sortIndex: channels.count
                    )
                )
                pending = [:]
                pendingTitle = nil
                pendingGroup = nil
                userAgent = nil
                referrer = nil
            }
        }
        return M3UPlaylist(epgURLs: epg, channels: channels)
    }

    static func splitTitle(_ s: String) -> (String, String) {
        var quote: Character?
        var previous: Character?
        for (i, c) in s.enumerated() {
            if let q = quote {
                if c == q { quote = nil }
            } else {
                if c == "," {
                    let idx = s.index(s.startIndex, offsetBy: i)
                    return (String(s[..<idx]), String(s[s.index(after: idx)...]).trimmingCharacters(in: .whitespaces))
                }
                if (c == "\"" || c == "'") && previous == "=" { quote = c }
            }
            if !c.isWhitespace { previous = c }
        }
        return (s, "")
    }

    static func attributes(_ s: String) -> [String: String] {
        var out: [String: String] = [:]
        let chars = Array(s)
        var i = 0
        while i < chars.count {
            while i < chars.count && chars[i].isWhitespace { i += 1 }
            let ks = i
            while i < chars.count && chars[i] != "=" && !chars[i].isWhitespace { i += 1 }
            let key = String(chars[ks..<i]).lowercased()
            while i < chars.count && chars[i].isWhitespace { i += 1 }
            if i >= chars.count || chars[i] != "=" { continue }
            i += 1
            while i < chars.count && chars[i].isWhitespace { i += 1 }
            let value: String
            if i < chars.count && (chars[i] == "\"" || chars[i] == "'") {
                let q = chars[i]
                i += 1
                let vs = i
                while i < chars.count && chars[i] != q { i += 1 }
                value = String(chars[vs..<min(i, chars.count)])
                i += 1
            } else {
                let vs = i
                while i < chars.count && !chars[i].isWhitespace { i += 1 }
                value = String(chars[vs..<i])
            }
            if !key.isEmpty { out[key] = value }
        }
        return out
    }

    private static func optionValue(_ option: String, _ name: String) -> String? {
        option.lowercased().hasPrefix("\(name)=") ? String(option.dropFirst(name.count + 1)) : nil
    }

    private static func nonEmpty(_ s: String?) -> String? {
        let t = s?.trimmingCharacters(in: .whitespaces) ?? ""
        return t.isEmpty ? nil : t
    }

    private static func fallbackName(_ url: String) -> String {
        let last = url.split(separator: "?").first.map(String.init)?.trimmingCharacters(in: CharacterSet(charactersIn: "/")).split(separator: "/").last.map(String.init) ?? url
        let base = last.split(separator: ".").dropLast().joined(separator: ".")
        return base.isEmpty ? url : base
    }
}

enum ChannelNames {
    private static let quality: Set<String> = ["hd", "fhd", "uhd", "sd", "4k", "hq", "lq", "hevc", "h265", "1080p", "720p", "50fps", "60fps", "raw", "backup", "plus1"]

    static func normalize(_ name: String) -> String {
        var s = name.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current)
        if let match = s.range(of: #"^\s*(\[[a-z]{2,4}\]|[a-z]{2,4}\s*[:|])\s*"#, options: .regularExpression) {
            s.removeSubrange(match)
        }
        if let match = s.range(of: #"^\s*(?:usa|us)\s+(?!network\b)(?=[\p{L}\p{N}])"#, options: .regularExpression) {
            s.removeSubrange(match)
        }
        let tokens = s.split { !$0.isLetter && !$0.isNumber }.map(String.init)
        let kept = tokens.filter { !quality.contains($0) }
        return (kept.isEmpty ? tokens : kept).joined()
    }

    static func initials(_ name: String) -> String {
        let words = name.split { !$0.isLetter && !$0.isNumber }.map(String.init)
        if words.count >= 2 {
            let a = String(words[0].prefix(1))
            let second = words.dropFirst().first { $0.first?.isNumber == true } ?? words[1]
            return (a + String(second.prefix(1))).uppercased()
        }
        return String(name.prefix(2)).uppercased()
    }
}

final class EpgIndex {
    var ids = Set<String>()
    var byName: [String: String] = [:]
    private var ambiguous = Set<String>()

    func add(_ channel: EpgChannel) {
        let id = channel.id.lowercased()
        ids.insert(id)
        for name in channel.displayNames {
            addName(ChannelNames.normalize(name), id)
        }
        addName(ChannelNames.normalize(channel.id.replacingOccurrences(of: ".", with: " ")), id)
    }

    private func addName(_ name: String, _ id: String) {
        if name.isEmpty || ambiguous.contains(name) { return }
        if let old = byName[name], old != id {
            byName.removeValue(forKey: name)
            ambiguous.insert(name)
        } else {
            byName[name] = id
        }
    }
}

enum ChannelMapper {
    static func epgID(_ channel: LiveChannel, index: EpgIndex, smart: Bool = true) -> String? {
        if let tvg = channel.tvgID?.lowercased(), !tvg.isEmpty, index.ids.contains(tvg) { return tvg }
        if smart {
            for cand in [channel.tvgName, channel.name].compactMap({ $0 }) {
                let norm = ChannelNames.normalize(cand)
                if !norm.isEmpty, let id = index.byName[norm] { return id }
            }
        }
        if let tvg = channel.tvgID?.lowercased(), !tvg.isEmpty, index.ids.isEmpty { return tvg }
        return nil
    }
}
