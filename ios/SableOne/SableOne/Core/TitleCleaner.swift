import Foundation

enum TitleCleaner {
    static let strongJunk: Set<String> = [
        "480p", "576p", "720p", "1080p", "1080i", "2160p", "4320p", "4k", "8k", "uhd", "fhd",
        "bluray", "blu-ray", "bdrip", "brrip", "bdremux", "remux", "dvdrip", "dvdscr", "dvd5", "dvd9",
        "webrip", "web-dl", "webdl", "hdtv", "hdrip", "pdtv", "tvrip", "hdcam", "telesync",
        "x264", "x265", "h264", "h265", "hevc", "avc", "xvid", "divx", "av1", "vp9", "mpeg2",
        "hdr", "hdr10", "hdr10+", "dovi", "sdr", "10bit", "8bit", "12bit",
        "aac", "aac2", "ac3", "eac3", "dd5", "ddp5", "ddp", "dts", "dts-hd", "truehd", "atmos", "flac",
        "yify", "yts", "rarbg", "etrg", "fgt", "sparks", "amzn", "dsnp", "hmax", "atvp",
    ]
    static let weakJunk: Set<String> = [
        "hd", "sd", "bd", "dd", "dv", "ts", "cam", "web", "dvd", "dual", "complete", "limited", "internal",
        "multi", "multisubs", "subbed", "dubbed", "evo", "nf", "hulu", "mp3", "opus", "5.1", "7.1", "2.0",
        "proper", "repack", "rerip", "extended", "unrated", "uncut", "remastered", "imax", "criterion",
        "directors", "director's", "theatrical",
    ]
    static let roman: Set<String> = ["ii", "iii", "iv", "vi", "vii", "viii", "ix", "xi", "xii", "xiii"]

    static func clean(_ fileName: String) -> CleanedTitle {
        var name = fileName
        if VideoFiles.isVideo(fileName) { name = VideoFiles.baseName(fileName) }
        name = name.replacingOccurrences(of: #"\[((?:19|20)\d{2})\]"#, with: " $1 ", options: .regularExpression)
        name = name.replacingOccurrences(of: #"\[[^\]]*\]|\{[^}]*\}"#, with: " ", options: .regularExpression)
        name = name.replacingOccurrences(of: "_", with: " ")
        if name.contains(" ") {
            name = name.replacingOccurrences(of: #"\.(?! )"#, with: " ", options: .regularExpression)
        } else {
            name = name.replacingOccurrences(of: ".", with: " ")
        }
        name = name.replacingOccurrences(of: "[()]", with: " ", options: .regularExpression)
        var tokens = name.split(whereSeparator: { $0 == " " || $0 == "\t" }).map(String.init)

        var episode: String?
        if let epIdx = tokens.firstIndex(where: { episodeMarker($0) != nil }), epIdx > 0 {
            episode = episodeMarker(tokens[epIdx])
            tokens = Array(tokens.prefix(epIdx))
        }

        let lastStrong = tokens.indices.last(where: { isJunk(tokens[$0]) }) ?? -1
        if let cut = tokens.indices.dropFirst().first(where: { isJunk(tokens[$0]) || (isWeakJunk(tokens[$0]) && lastStrong > $0) }) {
            tokens = Array(tokens.prefix(cut))
        }

        var year: Int?
        if let yIdx = tokens.indices.dropFirst().last(where: { yearValue(tokens[$0]) != nil }) {
            year = yearValue(tokens[yIdx])
            tokens = Array(tokens.prefix(yIdx))
        }

        while let last = tokens.last, last == "-" || last == "–" || last.allSatisfy({ !$0.isLetter && !$0.isNumber }) {
            tokens.removeLast()
        }
        if let last = tokens.last, let dash = last.lastIndex(of: "-"), dash > last.startIndex {
            let suffix = String(last[last.index(after: dash)...]).lowercased()
            if isJunk(suffix) || isWeakJunk(suffix) {
                tokens[tokens.count - 1] = String(last[..<dash])
            }
        }
        while let first = tokens.first, first == "-" || first == "–" {
            tokens.removeFirst()
        }

        var title = tokens.joined(separator: " ").trimmingCharacters(in: .whitespaces)
        if title.isEmpty { title = VideoFiles.baseName(fileName) }
        if title == title.lowercased() { title = capitalise(title) }
        return CleanedTitle(title: title, year: year, episode: episode)
    }

    static func isJunk(_ token: String) -> Bool {
        let t = token.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "-,;:"))
        if strongJunk.contains(t) { return true }
        if let dash = t.firstIndex(of: "-"), dash > t.startIndex {
            return strongJunk.contains(String(t[..<dash]))
        }
        return false
    }

    static func isWeakJunk(_ token: String) -> Bool {
        weakJunk.contains(token.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "-,;:")))
    }

    static func yearValue(_ token: String) -> Int? {
        guard token.count == 4, let v = Int(token), (1900...2099).contains(v) else { return nil }
        return v
    }

    static func episodeMarker(_ token: String) -> String? {
        let t = token.uppercased()
        if let match = t.range(of: #"^S(\d{1,2})E(\d{1,3})"#, options: .regularExpression) {
            let body = String(t[match])
            let nums = body.dropFirst().split(separator: "E")
            if nums.count == 2, let s = Int(nums[0]), let e = Int(nums[1]) {
                return String(format: "S%02dE%02d", s, e)
            }
        }
        if let match = t.range(of: #"^(\d{1,2})X(\d{2})$"#, options: .regularExpression) {
            let parts = String(t[match]).split(separator: "X")
            if parts.count == 2, let s = Int(parts[0]), let e = Int(parts[1]) {
                return String(format: "S%02dE%02d", s, e)
            }
        }
        return nil
    }

    static func capitalise(_ text: String) -> String {
        text.split(separator: " ").map { word -> String in
            let w = String(word)
            if roman.contains(w) { return w.uppercased() }
            guard let first = w.first else { return w }
            return String(first).uppercased() + w.dropFirst()
        }.joined(separator: " ")
    }

    static func seasonEpisode(_ marker: String?) -> (Int, Int)? {
        guard let marker, let match = marker.range(of: #"S(\d+)E(\d+)"#, options: .regularExpression) else { return nil }
        let body = String(marker[match]).dropFirst()
        let parts = body.split(separator: "E")
        guard parts.count == 2, let s = Int(parts[0]), let e = Int(parts[1]) else { return nil }
        return (s, e)
    }
}

enum Library {
    private static let generic: Set<String> = ["movie", "video", "film", "main", "feature", "title", "title t00"]

    static func bestTitle(path: String, role: FolderRole) -> CleanedTitle {
        let fileName = NasPath.lastComponent(path)
        if role == .recordings {
            let parsed = RecordingNames.parse(fileName)
            return CleanedTitle(title: parsed.title, year: nil, episode: parsed.episode)
        }
        let fromFile = TitleCleaner.clean(fileName)
        let folderName = NasPath.lastComponent(NasPath.parent(path))
        if folderName.isEmpty { return fromFile }
        let base = VideoFiles.baseName(fileName).lowercased()
        let looksGeneric = generic.contains(base) || base.count <= 2
        if looksGeneric {
            var cleaned = TitleCleaner.clean(folderName)
            cleaned.episode = fromFile.episode
            return cleaned
        }
        if fromFile.year == nil {
            let folder = TitleCleaner.clean(folderName)
            if folder.year != nil && TextNorm.normalize(folder.title) == TextNorm.normalize(fromFile.title) {
                var copy = fromFile
                copy.year = folder.year
                return copy
            }
        }
        return fromFile
    }

    static func sortKey(_ title: String) -> String {
        let lower = title.lowercased()
        for article in ["the ", "a ", "an "] where lower.hasPrefix(article) && lower.count > article.count {
            return String(title.dropFirst(article.count))
        }
        return title
    }

    static func groupShows(_ items: [LibraryItem]) -> [TvShow] {
        var byShow: [String: [TvEpisode]] = [:]
        var names: [String: String] = [:]
        var sources: [String: String] = [:]
        let seasonFolder = try! NSRegularExpression(pattern: #"^(season|series|staffel|saison|s)\s*0*(\d{1,3})$"#, options: .caseInsensitive)

        for item in items where item.role == .tv {
            let rel = Array(NasPath.components(item.path).dropFirst(NasPath.components(item.rootFolder).count))
            let cleaned = TitleCleaner.clean(item.fileName)
            let showName = rel.count >= 2 ? TitleCleaner.clean(rel[0]).title : cleaned.title
            let se = TitleCleaner.seasonEpisode(cleaned.episode)
            let folderSeason = rel.dropLast().dropFirst().compactMap { folder -> Int? in
                let range = NSRange(folder.startIndex..., in: folder)
                guard let match = seasonFolder.firstMatch(in: folder, range: range), match.numberOfRanges > 2,
                      let r = Range(match.range(at: 2), in: folder) else { return nil }
                return Int(folder[r])
            }.first
            let season = se?.0 ?? folderSeason ?? 1
            let epTitle = episodeTitle(item.fileName) ?? cleaned.displayTitle
            let key = item.sourceId + "|" + TextNorm.normalize(showName)
            names[key] = names[key] ?? showName
            sources[key] = item.sourceId
            byShow[key, default: []].append(TvEpisode(item: item, season: season, episode: se?.1, title: epTitle))
        }

        return byShow.map { key, eps in
            let seasons = Dictionary(grouping: eps, by: \.season).mapValues { list in
                list.sorted {
                    let l = $0.episode ?? Int.max
                    let r = $1.episode ?? Int.max
                    if l != r { return l < r }
                    return NaturalOrder.compare($0.item.fileName, $1.item.fileName) == .orderedAscending
                }
            }
            return TvShow(name: names[key] ?? "Show", seasons: seasons, sourceId: sources[key] ?? "")
        }.sorted { NaturalOrder.compare(sortKey($0.name), sortKey($1.name)) == .orderedAscending }
    }

    static func episodeTitle(_ fileName: String) -> String? {
        let base = VideoFiles.baseName(fileName).replacingOccurrences(of: "_", with: " ").replacingOccurrences(of: ".", with: " ")
        guard let match = base.range(of: #"\bS\d{1,2}E\d{1,3}\b[\s\-]*(.*)$"#, options: [.regularExpression, .caseInsensitive]) else { return nil }
        let rest = String(base[match]).replacingOccurrences(of: #"^.*?E\d{1,3}\b[\s\-]*"#, with: "", options: [.regularExpression, .caseInsensitive]).trimmingCharacters(in: .whitespaces)
        if rest.isEmpty { return nil }
        let tokens = rest.split(separator: " ").map(String.init)
        let cut = tokens.firstIndex { TitleCleaner.isJunk($0) || TitleCleaner.yearValue($0) != nil }
        let kept = (cut.map { Array(tokens.prefix($0)) } ?? tokens).joined(separator: " ").trimmingCharacters(in: CharacterSet(charactersIn: " -"))
        return kept.isEmpty ? nil : kept
    }
}

enum RecordingNames {
    struct Parsed {
        var title: String
        var episode: String?
        var subtitle: String?
    }

    static func parse(_ fileName: String) -> Parsed {
        var s = VideoFiles.baseName(fileName).replacingOccurrences(of: "_", with: " ")
        if let match = s.range(of: #"(?<!\d)(\d{4})[-_. ](\d{2})[-_. ](\d{2})(?:[ _\-T.]{1,3}(\d{2})[-_.:h ]?(\d{2})(?:[-_.: ]?(\d{2}))?)?(?!\d)"#, options: .regularExpression)
            ?? s.range(of: #"(?<!\d)(20\d{2})(\d{2})(\d{2})(?:[ _\-T]?(\d{2})(\d{2})(\d{2})?)?(?!\d)"#, options: .regularExpression) {
            s.removeSubrange(match)
        }
        var episode: String?
        var subtitle: String?
        if let match = s.range(of: #"\bS(\d{1,2})\s?E(\d{1,3})\b"#, options: [.regularExpression, .caseInsensitive]) {
            let marker = String(s[match]).uppercased().replacingOccurrences(of: " ", with: "")
            if let se = TitleCleaner.seasonEpisode(marker) {
                episode = String(format: "S%02dE%02d", se.0, se.1)
            }
            let after = String(s[match.upperBound...]).trimmingCharacters(in: CharacterSet(charactersIn: " -."))
            if !after.isEmpty { subtitle = after }
            s = String(s[..<match.lowerBound])
        }
        s = s.replacingOccurrences(of: #"\s*[\[(][^\])]*[\])]\s*"#, with: " ", options: .regularExpression)
        let parts = s.components(separatedBy: " - ").map { $0.trimmingCharacters(in: CharacterSet(charactersIn: " -.,")) }.filter { !$0.isEmpty }
        var title = parts.first ?? VideoFiles.baseName(fileName)
        if subtitle == nil && parts.count > 1 { subtitle = parts.dropFirst().joined(separator: " - ") }
        title = title.replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
        if !title.isEmpty && title == title.lowercased() { title = TitleCleaner.capitalise(title) }
        return Parsed(title: title.isEmpty ? "Recording" : title, episode: episode, subtitle: subtitle)
    }
}
