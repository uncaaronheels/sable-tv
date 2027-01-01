import Foundation

enum TextNorm {
    static func normalize(_ text: String) -> String {
        let folded = text.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: .current)
        let cleaned = folded.map { $0.isLetter || $0.isNumber ? $0 : " " }
        return String(cleaned).split(separator: " ").joined(separator: " ")
    }
}

enum NasPath {
    static func components(_ path: String) -> [String] {
        path.replacingOccurrences(of: "\\", with: "/")
            .split(separator: "/")
            .map(String.init)
            .filter { !$0.isEmpty && $0 != "." }
    }

    static func normalize(_ path: String) -> String {
        let parts = components(path)
        return parts.isEmpty ? "/" : "/" + parts.joined(separator: "/")
    }

    static func join(_ base: String, _ child: String) -> String {
        normalize(normalize(base) + "/" + child)
    }

    static func parent(_ path: String) -> String {
        let parts = components(path)
        return parts.count <= 1 ? "/" : "/" + parts.dropLast().joined(separator: "/")
    }

    static func lastComponent(_ path: String) -> String {
        components(path).last ?? ""
    }
}

enum VideoFiles {
    static let videoExtensions: Set<String> = ["mkv", "mp4", "m4v", "avi", "mov", "wmv", "ts", "m2ts", "webm", "mpg", "mpeg"]
    static let ignoredFolderNames: Set<String> = [
        "$recycle.bin", "@recycle", "@eadir", ".wdmc", ".appledouble", ".trashes",
        ".spotlight-v100", ".fseventsd", ".temporaryitems", "system volume information",
        "lost+found", "#recycle", ".recycle", ".streams", "in progress",
    ]

    static func fileExtension(_ name: String) -> String {
        guard let dot = name.lastIndex(of: "."), dot > name.startIndex else { return "" }
        let ext = String(name[name.index(after: dot)...])
        return ext.contains("/") ? "" : ext.lowercased()
    }

    static func baseName(_ name: String) -> String {
        guard let dot = name.lastIndex(of: "."), dot > name.startIndex else { return name }
        return String(name[..<dot])
    }

    static func isVideo(_ name: String) -> Bool {
        !name.hasPrefix(".") && videoExtensions.contains(fileExtension(name))
    }

    static func shouldSkipFolder(_ name: String) -> Bool {
        name.hasPrefix(".") || ignoredFolderNames.contains(name.lowercased())
    }
}

enum NaturalOrder {
    static func compare(_ a: String, _ b: String) -> ComparisonResult {
        var i = a.startIndex
        var j = b.startIndex
        while i < a.endIndex && j < b.endIndex {
            let ca = a[i]
            let cb = b[j]
            if ca.isNumber && cb.isNumber {
                var ei = i
                while ei < a.endIndex && a[ei].isNumber { ei = a.index(after: ei) }
                var ej = j
                while ej < b.endIndex && b[ej].isNumber { ej = b.index(after: ej) }
                let na = String(a[i..<ei]).drop(while: { $0 == "0" })
                let nb = String(b[j..<ej]).drop(while: { $0 == "0" })
                if na.count != nb.count { return na.count < nb.count ? .orderedAscending : .orderedDescending }
                if na != nb { return na < nb ? .orderedAscending : .orderedDescending }
                i = ei
                j = ej
            } else {
                let la = ca.lowercased()
                let lb = cb.lowercased()
                if la != lb { return la < lb ? .orderedAscending : .orderedDescending }
                i = a.index(after: i)
                j = b.index(after: j)
            }
        }
        if i == a.endIndex && j == b.endIndex { return .orderedSame }
        return i == a.endIndex ? .orderedAscending : .orderedDescending
    }
}
