import Foundation

struct XtreamCategory {
    var id: String
    var name: String?
}

struct XtreamStream {
    var num: Int?
    var name: String?
    var streamType: String?
    var streamID: String?
    var icon: String?
    var epgChannelID: String?
    var categoryID: String?
    var categoryIDs: [String]
    var categoryName: String?
    var directSource: String?
}

struct XtreamAuthInfo {
    var auth: Int?
    var status: String?
    var expDate: Int?
    var maxConnections: Int?
    var allowedOutputFormats: [String]?

    var isActive: Bool { (status ?? "Active").lowercased() == "active" }
}

enum XtreamParsing {
    static func auth(_ json: String) throws -> XtreamAuthInfo {
        guard let root = try JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any] else {
            throw URLError(.cannotParseResponse)
        }
        let user = root["user_info"] as? [String: Any] ?? [:]
        let formats = (user["allowed_output_formats"] as? [Any])?.compactMap(Lenient.str)
        return XtreamAuthInfo(
            auth: Lenient.int(user["auth"]),
            status: Lenient.str(user["status"]),
            expDate: Lenient.int(user["exp_date"]),
            maxConnections: Lenient.int(user["max_connections"]),
            allowedOutputFormats: formats
        )
    }

    static func categories(_ json: String) -> [XtreamCategory] {
        guard let data = json.data(using: .utf8), let root = try? JSONSerialization.jsonObject(with: data) else { return [] }
        let list: [Any]
        if let array = root as? [Any] {
            list = array
        } else if let object = root as? [String: Any] {
            list = (object["categories"] as? [Any]) ?? (object["data"] as? [Any]) ?? []
        } else {
            list = []
        }
        return list.compactMap { item in
            guard let object = item as? [String: Any] else { return nil }
            guard let id = (Lenient.str(object["category_id"]) ?? Lenient.str(object["id"]))?.trimmingCharacters(in: .whitespaces), !id.isEmpty else { return nil }
            let name = (Lenient.str(object["category_name"]) ?? Lenient.str(object["name"]))?.trimmingCharacters(in: .whitespaces)
            return XtreamCategory(id: id, name: name?.isEmpty == true ? nil : name)
        }
    }

    static func streams(_ json: String) throws -> [XtreamStream] {
        guard let array = try JSONSerialization.jsonObject(with: Data(json.utf8)) as? [Any] else {
            throw URLError(.cannotParseResponse)
        }
        return array.compactMap { item in
            guard let object = item as? [String: Any] else { return nil }
            let categoryIDs = (object["category_ids"] as? [Any])?.compactMap(Lenient.str) ?? []
            let categoryName = [object["category_name"], object["group_title"], object["group"]].compactMap(Lenient.str).map { $0.trimmingCharacters(in: .whitespaces) }.first { !$0.isEmpty }
            return XtreamStream(
                num: Lenient.int(object["num"]),
                name: Lenient.str(object["name"]),
                streamType: Lenient.str(object["stream_type"]),
                streamID: Lenient.str(object["stream_id"]),
                icon: Lenient.str(object["stream_icon"]),
                epgChannelID: Lenient.str(object["epg_channel_id"]),
                categoryID: Lenient.str(object["category_id"]),
                categoryIDs: categoryIDs,
                categoryName: categoryName,
                directSource: Lenient.str(object["direct_source"])
            )
        }
    }

    static func channels(account: XtreamAccount, playlistID: String, categories: [XtreamCategory], streams: [XtreamStream], allowedFormats: [String]? = nil) -> [LiveChannel] {
        let groups = Dictionary(categories.map { ($0.id, $0.name) }, uniquingKeysWith: { first, _ in first })
        let formats = allowedFormats ?? ["ts", "m3u8"]
        let hlsOK = formats.isEmpty || formats.contains("m3u8")
        var used = Set<String>()
        return streams.enumerated().compactMap { index, stream in
            guard let id = stream.streamID, !id.isEmpty else { return nil }
            if let type = stream.streamType, type != "live", type != "created_live", type != "radio_streams" { return nil }
            let name = (stream.name ?? "Channel \(id)").trimmingCharacters(in: .whitespaces)
            var key = "\(playlistID)|xt\(id)"
            if used.contains(key) { key += "#\(index)" }
            used.insert(key)
            let categoryIds = ([stream.categoryID].compactMap { $0 } + stream.categoryIDs)
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty && $0 != "0" }
            let group = categoryIds.compactMap { groups[$0] ?? nil }.first
                ?? stream.categoryName
                ?? categoryIds.first.map { "Category \($0)" }
            let direct = stream.directSource?.isEmpty == false ? stream.directSource : nil
            let hls = (direct == nil && hlsOK) ? account.streamURL(streamID: id, ext: "m3u8") : nil
            let ts = direct ?? account.streamURL(streamID: id, ext: "ts")
            return LiveChannel(
                key: key,
                playlistID: playlistID,
                name: name,
                tvgID: stream.epgChannelID?.isEmpty == false ? stream.epgChannelID : nil,
                tvgName: name,
                logo: stream.icon,
                group: group,
                number: stream.num,
                streamURL: hls ?? ts,
                hlsURL: hls,
                userAgent: nil,
                referrer: nil,
                sortIndex: index
            )
        }
    }

    static func movies(_ json: String, playlistId: String) -> [VodMovie] {
        guard let array = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [Any] else { return [] }
        return array.compactMap { item in
            guard let object = item as? [String: Any], let id = Lenient.str(object["stream_id"]) else { return nil }
            return VodMovie(
                playlistId: playlistId,
                streamId: id,
                name: (Lenient.str(object["name"]) ?? "Movie \(id)").trimmingCharacters(in: .whitespaces),
                icon: Lenient.str(object["stream_icon"]),
                rating: Lenient.str(object["rating"]).flatMap(Double.init),
                categoryId: Lenient.str(object["category_id"]),
                ext: Lenient.str(object["container_extension"]) ?? "mp4",
                added: Lenient.int(object["added"])
            )
        }
    }

    static func series(_ json: String, playlistId: String) -> [VodSeries] {
        guard let array = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [Any] else { return [] }
        return array.compactMap { item in
            guard let object = item as? [String: Any], let id = Lenient.str(object["series_id"]) else { return nil }
            return VodSeries(
                playlistId: playlistId,
                seriesId: id,
                name: (Lenient.str(object["name"]) ?? "Series \(id)").trimmingCharacters(in: .whitespaces),
                cover: Lenient.str(object["cover"]),
                plot: Lenient.str(object["plot"]),
                rating: Lenient.str(object["rating"]).flatMap(Double.init),
                categoryId: Lenient.str(object["category_id"])
            )
        }
    }

    static func episodes(_ json: String) -> [VodEpisode] {
        guard let root = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any] else { return [] }
        let episodes = root["episodes"]
        var lists: [[Any]] = []
        if let object = episodes as? [String: Any] {
            lists = object.values.compactMap { $0 as? [Any] }
        } else if let array = episodes as? [Any] {
            lists = array.compactMap { $0 as? [Any] }
            if lists.isEmpty { lists = [array] }
        }
        return lists.flatMap { $0 }.compactMap { item in
            guard let object = item as? [String: Any], let id = Lenient.str(object["id"]) else { return nil }
            let info = object["info"] as? [String: Any]
            return VodEpisode(
                id: id,
                season: Lenient.int(object["season"]) ?? 1,
                episode: Lenient.int(object["episode_num"]) ?? 0,
                title: Lenient.str(object["title"]) ?? "Episode",
                ext: Lenient.str(object["container_extension"]) ?? "mp4",
                plot: info.flatMap { Lenient.str($0["plot"]) },
                image: info.flatMap { Lenient.str($0["movie_image"]) }
            )
        }.sorted {
            if $0.season != $1.season { return $0.season < $1.season }
            return $0.episode < $1.episode
        }
    }

    static func shortEpg(_ json: String, channelID: String) -> [EpgProgramme] {
        guard let root = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any],
              let list = root["epg_listings"] as? [Any] else { return [] }
        return list.compactMap { item in
            guard let object = item as? [String: Any], let start = Lenient.int(object["start_timestamp"]) else { return nil }
            let stop = Lenient.int(object["stop_timestamp"])
            return EpgProgramme(
                channelID: channelID,
                start: Date(timeIntervalSince1970: TimeInterval(start)),
                stop: stop.map { Date(timeIntervalSince1970: TimeInterval($0)) },
                title: decode64(Lenient.str(object["title"])) ?? "Untitled",
                subtitle: nil,
                desc: decode64(Lenient.str(object["description"])),
                categories: [],
                season: nil,
                episode: nil,
                episodeLabel: nil,
                isNew: false,
                previouslyShown: false,
                icon: nil
            )
        }
    }

    private static func decode64(_ value: String?) -> String? {
        guard let value, let data = Data(base64Encoded: value.trimmingCharacters(in: .whitespaces)) else { return value }
        return String(data: data, encoding: .utf8) ?? value
    }
}

enum Lenient {
    static func str(_ value: Any?) -> String? {
        switch value {
        case let string as String:
            return string == "null" ? nil : string
        case let number as NSNumber:
            return number.stringValue
        default:
            return nil
        }
    }

    static func int(_ value: Any?) -> Int? {
        if let number = value as? NSNumber { return number.intValue }
        guard let string = str(value) else { return nil }
        if let i = Int(string) { return i }
        if let d = Double(string) { return Int(d) }
        if string == "true" { return 1 }
        if string == "false" { return 0 }
        return nil
    }
}
