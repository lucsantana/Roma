// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation

enum RadioArchive {
    static func erase(defaults: UserDefaults) throws {
        for key in defaults.dictionaryRepresentation().keys where key.hasPrefix("roma.mesh.") {
            defaults.removeObject(forKey: key)
        }
        guard defaults.synchronize() else { throw CocoaError(.fileWriteUnknown) }
    }
}
