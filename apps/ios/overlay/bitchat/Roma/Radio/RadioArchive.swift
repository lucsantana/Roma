// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation

enum RadioArchive {
    // shortcut: whole JSON history is loaded; migrate to paged storage before large archives.
    static func load(key: String, defaults: UserDefaults) throws -> [RadioMessage] {
        guard let data = defaults.data(forKey: key) else { return [] }
        return try JSONDecoder().decode([RadioMessage].self, from: data)
    }
    static func store(_ messages: [RadioMessage], key: String, defaults: UserDefaults) throws {
        defaults.set(try JSONEncoder().encode(messages), forKey: key)
        guard defaults.synchronize() else { throw CocoaError(.fileWriteUnknown) }
    }
    static func erase(defaults: UserDefaults) throws {
        for key in defaults.dictionaryRepresentation().keys where key.hasPrefix("roma.mesh.") {
            defaults.removeObject(forKey: key)
        }
        guard defaults.synchronize() else { throw CocoaError(.fileWriteUnknown) }
    }
}
