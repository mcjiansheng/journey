import CryptoKit
import Foundation

/// Reuse immutable responses across decode sizes, using a separate HTTP cache for each account.
actor BoardMediaAssets {
  static let shared = BoardMediaAssets()

  private struct Key: Hashable {
    let accountID: String
    let url: URL
  }

  private var activeSession: (accountID: String, session: URLSession)?
  private var downloads: [Key: Task<Data, Error>] = [:]

  func data(from url: URL, accountID: String) async throws -> Data {
    let key = Key(accountID: accountID, url: url)
    if let download = downloads[key] { return try await download.value }

    let session = session(for: accountID)
    // The next zoom level can join a transfer that was started by a cancelled view task.
    let download = Task {
      let (data, response) = try await session.data(from: url)
      guard let response = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
      if response.statusCode == 404 { throw URLError(.fileDoesNotExist) }
      guard (200..<300).contains(response.statusCode) else { throw URLError(.badServerResponse) }
      return data
    }
    downloads[key] = download
    defer { downloads[key] = nil }
    return try await download.value
  }

  private func session(for accountID: String) -> URLSession {
    if let activeSession, activeSession.accountID == accountID { return activeSession.session }
    activeSession?.session.finishTasksAndInvalidate()
    let accountKey = SHA256.hash(data: Data(accountID.utf8)).map { String(format: "%02x", $0) }.joined()
    let directory = URL.cachesDirectory.appendingPathComponent("BoardMedia/\(accountKey)", isDirectory: true)
    let config = URLSessionConfiguration.default
    config.urlCache = URLCache(memoryCapacity: 24 * 1024 * 1024, diskCapacity: 160 * 1024 * 1024,
                               directory: directory)
    let session = URLSession(configuration: config)
    activeSession = (accountID, session)
    return session
  }
}
