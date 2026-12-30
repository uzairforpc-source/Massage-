import Foundation

/// Atomic on-disk SMS history store in Application Support so large message histories
/// stay out of UserDefaults, keeping app startup and message saves fast and crash-safe.
/// Uses `.completeFileProtectionUntilFirstUserAuthentication` so background SMS sync
/// and notifications continue working while the iPhone screen is locked.
enum SmsLocalStore {
    private static let folderName = "SimpleCallActor"
    private static let fileName = "sms_history.json"
    private static let writeOptions: Data.WritingOptions = [
        .atomic,
        .completeFileProtectionUntilFirstUserAuthentication
    ]

    private static var storeURL: URL? {
        guard let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            return nil
        }
        let dir = base.appendingPathComponent(folderName, isDirectory: true)
        if !FileManager.default.fileExists(atPath: dir.path) {
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        }
        return dir.appendingPathComponent(fileName)
    }

    /// Loads SMS history from disk, automatically migrating once from legacy UserDefaults
    /// and removing the old blob from UserDefaults after the file write succeeds.
    static func load(legacyDefaults: UserDefaults, legacyKey: String) -> [SmsMessageEntry] {
        if let url = storeURL,
           let data = try? Data(contentsOf: url),
           let decoded = try? JSONDecoder().decode([SmsMessageEntry].self, from: data) {
            return decoded
        }

        if let legacyData = legacyDefaults.data(forKey: legacyKey),
           let decoded = try? JSONDecoder().decode([SmsMessageEntry].self, from: legacyData) {
            if saveEncoded(legacyData) {
                legacyDefaults.removeObject(forKey: legacyKey)
            }
            return decoded
        }

        return []
    }

    @discardableResult
    static func save(_ messages: [SmsMessageEntry]) -> Bool {
        guard let encoded = try? JSONEncoder().encode(messages) else { return false }
        return saveEncoded(encoded)
    }

    @discardableResult
    static func saveEncoded(_ data: Data) -> Bool {
        guard let url = storeURL else { return false }
        do {
            try data.write(to: url, options: writeOptions)
            return true
        } catch {
            return false
        }
    }

    static func clear(legacyDefaults: UserDefaults? = nil, legacyKey: String? = nil) {
        if let url = storeURL {
            try? FileManager.default.removeItem(at: url)
        }
        if let legacyDefaults, let legacyKey {
            legacyDefaults.removeObject(forKey: legacyKey)
        }
    }
}
