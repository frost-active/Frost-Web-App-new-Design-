import Foundation

/// The FROST firmware protocol, the same as the web app's `ble.ts` and the Android app's `FrostProtocol.kt`.
/// Every command is UTF-8 text written to one GATT characteristic; the reply is read back from the same characteristic.
public enum FrostProtocol {
    public static let characteristicUUID = "4AF12345-6789-ABCD-EF12-3456789ABCDE"
    static let deviceNamePrefixes = ["FROST", "ESP32_RTC"]

    static let jsonChunkSize = 40
    static let writeDelay: TimeInterval = 0.08
    static let statusDelay: TimeInterval = 0.15

    static let jsonBegin = "JSON_BEGIN"
    static let jsonChunkPrefix = "JSON_CHUNK:"
    static let jsonEnd = "JSON_END"
    static let macGet = "MAC:GET"
    static let otaInfo = "OTA:INFO"
    static let errorsGet = "ERRORS:GET"
    static let bottleStatus = "BOTTLE:STATUS"
    static let bottleLearnStart = "BOTTLE:LEARN_START"
    static let bottleLearnCancel = "BOTTLE:LEARN_CANCEL"

    static let notEncrypted = "ERROR:NOT_ENCRYPTED"
    static let linkEncrypted = "OK:ENCRYPTED"
    static let busy = "ERROR:BUSY"

    public static func isFrostName(_ name: String?) -> Bool {
        guard let name = name?.trimmingCharacters(in: .whitespaces).uppercased() else { return false }
        return deviceNamePrefixes.contains { name.hasPrefix($0) }
    }

    /// `SET 2026-12-22 14:05:09`, always in the Gregorian calendar and Latin digits, whatever the phone is set to.
    static func setTime(_ date: Date, timeZone: TimeZone = .current) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = timeZone
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return "SET " + formatter.string(from: date)
    }

    /// `DEVICE_MAC:AA:BB:CC:DD:EE:FF` → `AA:BB:CC:DD:EE:FF`
    static func parseMac(_ reply: String) throws -> String {
        let prefix = "DEVICE_MAC:"
        guard reply.hasPrefix(prefix) else {
            throw DeviceReplyError(reply, message: "Aura didn't share its details. Disconnect and connect again.")
        }
        return reply.dropFirst(prefix.count).trimmingCharacters(in: .whitespaces)
    }

    /// `OTA_INFO:version=1.2.0,busy=no` → `1.2.0`
    static func parseVersion(_ reply: String) -> String? {
        guard let match = reply.firstMatch(of: /version\s*=\s*v?(\d+(?:\.\d+){0,2})/.ignoresCase()) else { return nil }
        var parts = match.1.split(separator: ".").map(String.init)
        while parts.count < 3 { parts.append("0") }
        return parts.joined(separator: ".")
    }
}

/// An unexpected or error reply. The description is safe to show; `reply` keeps the original text for logs.
public struct DeviceReplyError: LocalizedError, Equatable {
    public let reply: String
    public let message: String
    public var errorDescription: String? { message }

    init(_ reply: String, message: String? = nil) {
        self.reply = reply
        self.message = message ?? DeviceMessages.error(reply)
    }
}

/// `BOTTLE:state=3,valid=1,empty=210.0,full=710.0,capacity=500`
public struct BottleReply: Equatable {
    static let complete = 8, cancelled = 9, failed = 10

    public let state: Int
    public let isSaved: Bool
    let values: String

    public var capacityMl: Int? {
        guard let match = values.firstMatch(of: /capacity=([\d.]+)/), let ml = Double(match.1), ml >= 1 else { return nil }
        return Int(ml)
    }

    init?(_ reply: String) {
        let text = reply.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let match = text.wholeMatch(of: /BOTTLE:state=(\d+),valid=([01]),(.*)/), let state = Int(match.1) else { return nil }
        self.state = state
        isSaved = match.2 == "1"
        values = String(match.3)
    }
}
