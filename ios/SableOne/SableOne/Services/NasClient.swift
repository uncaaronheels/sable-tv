import AMSMB2
import Foundation

enum NasClient {
    static func scan(source: NasSource, password: String?) async throws -> [LibraryItem] {
        let client = try manager(source: source, password: password)
        try await client.connectShare(name: source.share)
        var items: [LibraryItem] = []
        for folder in source.folders where folder.role != .ignore {
            try await walk(client: client, source: source, path: folder.path, root: folder, into: &items)
        }
        return items
    }

    static func playbackURL(source: NasSource, password: String?, path: String) async throws -> URL {
        let client = try manager(source: source, password: password)
        try await client.connectShare(name: source.share)
        let data = try await client.contents(atPath: path)
        let ext = VideoFiles.fileExtension(NasPath.lastComponent(path))
        let dest = FileManager.default.temporaryDirectory.appendingPathComponent("sable-\(UUID().uuidString).\(ext.isEmpty ? "mp4" : ext)")
        try data.write(to: dest)
        return dest
    }

    private static func manager(source: NasSource, password: String?) throws -> SMB2Manager {
        guard let url = URL(string: "smb://\(source.host)") else { throw URLError(.badURL) }
        let credential = URLCredential(user: source.username.isEmpty ? "guest" : source.username, password: password ?? "", persistence: .forSession)
        guard let client = SMB2Manager(url: url, credential: credential) else {
            throw NSError(domain: "NAS", code: 1, userInfo: [NSLocalizedDescriptionKey: "Could not open the NAS address."])
        }
        return client
    }

    private static func walk(client: SMB2Manager, source: NasSource, path: String, root: LibraryFolder, into items: inout [LibraryItem]) async throws {
        let entries = try await client.contentsOfDirectory(atPath: path)
        for entry in entries {
            guard let name = entry[.nameKey] as? String else { continue }
            let child = NasPath.join(path, name)
            let type = entry[.fileResourceTypeKey] as? URLFileResourceType
            if type == .directory {
                if VideoFiles.shouldSkipFolder(name) { continue }
                try await walk(client: client, source: source, path: child, root: root, into: &items)
            } else if VideoFiles.isVideo(name) {
                let size = (entry[.fileSizeKey] as? NSNumber)?.int64Value ?? (entry[.fileSizeKey] as? Int64) ?? 0
                let modified = (entry[.contentModificationDateKey] as? Date)?.timeIntervalSince1970 ?? 0
                var item = LibraryItem(sourceId: source.id, path: child, size: size, modified: modified, role: root.role, rootFolder: root.path)
                item.role = resolve(role: root.role, item: item)
                if item.role != .ignore { items.append(item) }
            }
        }
    }

    private static func resolve(role: FolderRole, item: LibraryItem) -> FolderRole {
        if role != .auto { return role }
        if TitleCleaner.clean(item.fileName).episode != nil { return .tv }
        if NasPath.parent(item.path).range(of: #"season\s*\d+"#, options: [.regularExpression, .caseInsensitive]) != nil { return .tv }
        return .movies
    }
}
