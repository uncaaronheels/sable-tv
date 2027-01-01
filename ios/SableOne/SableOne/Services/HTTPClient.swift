import Foundation

enum HTTPClient {
    static let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 45
        config.timeoutIntervalForResource = 180
        config.waitsForConnectivity = true
        return URLSession(configuration: config)
    }()

    static func data(from url: String, userAgent: String? = nil) async throws -> Data {
        guard let parsed = URL(string: url) else { throw URLError(.badURL) }
        var request = URLRequest(url: parsed)
        request.setValue(userAgent ?? "SableOne/2.2.1", forHTTPHeaderField: "User-Agent")
        let (data, response) = try await session.data(for: request)
        if let http = response as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
            throw HTTPStatusError(code: http.statusCode)
        }
        return data
    }

    static func text(from url: String, userAgent: String? = nil) async throws -> String {
        let data = try await data(from: url, userAgent: userAgent)
        return String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
    }
}

struct HTTPStatusError: LocalizedError {
    var code: Int
    var errorDescription: String? {
        if code == 401 || code == 403 { return "The server refused the login (HTTP \(code)). Check the user name and password." }
        return "The server answered HTTP \(code)."
    }
}
