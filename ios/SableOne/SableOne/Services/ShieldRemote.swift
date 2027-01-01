import Foundation

enum ShieldRemote {
    static func pair(address: String, code: String) async throws -> String {
        let json = try await post(address: address, token: nil, body: ["op": "pair", "code": code])
        if let error = json["error"] as? String { throw ShieldError(error) }
        guard let token = json["token"] as? String else { throw ShieldError("The Shield did not return a pairing token.") }
        return token
    }

    static func status(pairing: ShieldPairing) async throws -> (channels: Int, destination: String, jobs: [ShieldJob]) {
        let json = try await post(address: pairing.address, token: pairing.token, body: ["op": "status"])
        if let error = json["error"] as? String { throw ShieldError(error) }
        let jobs = (json["jobs"] as? [[String: Any]] ?? []).map { row in
            ShieldJob(
                title: row["title"] as? String ?? "Recording",
                channel: row["channel"] as? String ?? "",
                start: Date(timeIntervalSince1970: ((row["start"] as? NSNumber)?.doubleValue ?? 0) / 1000),
                end: Date(timeIntervalSince1970: ((row["end"] as? NSNumber)?.doubleValue ?? 0) / 1000),
                status: row["status"] as? String ?? "",
                conflict: row["conflict"] as? Bool ?? false
            )
        }
        return (json["channels"] as? Int ?? 0, json["destination"] as? String ?? "Shield", jobs)
    }

    static func search(pairing: ShieldPairing, query: String) async throws -> [ShieldSearchRow] {
        let json = try await post(address: pairing.address, token: pairing.token, body: ["op": "search", "q": query])
        if let error = json["error"] as? String { throw ShieldError(error) }
        return (json["rows"] as? [[String: Any]] ?? []).map { row in
            ShieldSearchRow(
                id: row["id"] as? String ?? UUID().uuidString,
                channel: row["channel"] as? String ?? "",
                title: row["title"] as? String,
                detail: row["detail"] as? String,
                start: (row["start"] as? NSNumber).map { Date(timeIntervalSince1970: $0.doubleValue / 1000) },
                end: (row["end"] as? NSNumber).map { Date(timeIntervalSince1970: $0.doubleValue / 1000) },
                replay: row["replay"] as? Bool ?? false
            )
        }
    }

    static func record(pairing: ShieldPairing, id: String, minutes: Int?, extra: Bool) async throws -> String {
        var body: [String: Any] = ["op": "record", "id": id, "extra": extra]
        if let minutes { body["minutes"] = minutes }
        let json = try await post(address: pairing.address, token: pairing.token, body: body)
        if let error = json["error"] as? String { throw ShieldError(error) }
        return json["title"] as? String ?? "Recording"
    }

    static func forget(pairing: ShieldPairing) async throws {
        _ = try await post(address: pairing.address, token: pairing.token, body: ["op": "forget"])
    }

    private static func post(address: String, token: String?, body: [String: Any]) async throws -> [String: Any] {
        let trimmed = address.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "http://", with: "")
            .replacingOccurrences(of: "https://", with: "")
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let host = trimmed.contains(":") ? trimmed : "\(trimmed):8765"
        guard let url = URL(string: "http://\(host)/remote") else { throw ShieldError("Enter the Shield Tailscale address.") }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("1", forHTTPHeaderField: "X-Sable")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await URLSession.shared.data(for: request)
        if let http = response as? HTTPURLResponse, http.statusCode == 401 {
            throw ShieldError("Enter a fresh pairing code from your Shield.")
        }
        return (try JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
    }
}

struct ShieldError: LocalizedError {
    var message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}
