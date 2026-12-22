import Foundation

/// Everything the app says about Aura, in plain words (FR-APP-02). Aura answers with short codes such as `ERROR:BUSY`;
/// none of those may reach the screen. Same texts as the web's `deviceMessages.ts` and Android's `DeviceMessages.kt`.
public enum DeviceMessages {
    public static let connected = "Successfully connected"
    public static let bottleSaved = "Bottle saved"
    public static let needsAttention = "Aura needs attention"
    public static let notConnected = "Connect your FROST Aura first."
    public static let noAnswer = "Aura didn't answer in time. Keep it close and try again."
    public static let pairingFailed = "Aura isn't paired with this iPhone yet. Open Settings > Bluetooth, forget Aura if it is listed, then connect again and tap Pair."

    private static let errors = [
        "ERROR:NOT_ENCRYPTED": pairingFailed,
        "ERROR:BUSY": "Aura is busy right now. Try again in a moment.",
        "ERROR:JSON_WORKER_BUSY": "Aura is still saving your last changes. Try again in a moment.",
        "ERROR:JSON_PARSE_FAILED": "Aura couldn't use these habits. Check your habits and sync again.",
        "ERROR:SET time failed": "Aura's clock couldn't be set. Reconnect to try again.",
        "ERROR:RTC_READ_FAILED": "Aura's clock couldn't be read. Restart Aura and try again.",
        "ERROR:BOTTLE_LEARN_ALREADY_QUEUED": "Bottle setup is already starting. Follow the steps on Aura.",
        "ERROR:UNKNOWN_COMMAND": "This Aura doesn't support that yet. Update Aura and try again.",
    ]

    /// Plain words for a reply that means something went wrong.
    static func error(_ reply: String) -> String {
        let code = reply.trimmingCharacters(in: .whitespacesAndNewlines)
        if let text = errors[code] { return text }
        if ["ERROR:JSON", "ERROR:EMPTY_JSON", "ERROR:NO_JSON"].contains(where: code.hasPrefix) {
            return "Aura couldn't save your habits. Try again."
        }
        return "Aura couldn't do that. Try again."
    }

    /// Problems that last until someone acts, most important first. Left out on purpose: passing notices, developer-only
    /// codes, 6 (time not set: connecting sets it) and 30 (no bottle yet: the bottle card already asks for it).
    private static let problems: [(code: Int, text: String)] = [
        (1, "The scale is not working. Restart Aura; if it happens again, contact support."),
        (2, "The clock is not working. Restart Aura; if it happens again, contact support."),
        (3, "The speaker is not answering. Restart Aura; if it happens again, contact support."),
        (4, "Wi-Fi is not working. Restart Aura; if it happens again, contact support."),
        (5, "Bluetooth is not working properly. Restart Aura; if it happens again, contact support."),
        (7, "The clock battery is empty. Replace Aura's coin cell."),
        (8, "The sound card cannot be read. Take the SD card out and put it back."),
        (10, "The dock sensor is blocked. Clean the small window on the dock."),
        (11, "Aura has a memory fault. Contact support."),
        (13, "The power supply is unsteady. Try another USB cable or charger."),
        (15, "The speaker is stuck. Restart Aura; if it happens again, contact support."),
        (21, "Aura keeps restarting. Update it, or contact support."),
        (22, "Aura is low on memory. It will restart by itself when idle."),
        (24, "Aura lost its settings. Sync your habits again."),
        (26, "Aura can't save its history. If it happens again, contact support."),
        (34, "Something is on the dock. Clear it and put your bottle back."),
        (35, "The scale has drifted. Set up your bottle again."),
    ]

    /// Active problem numbers from the reply to `ERRORS:GET`, for example `OK:ERRORS:active=03,30;log=…`.
    static func activeProblems(_ reply: String) -> [Int] {
        guard let match = reply.firstMatch(of: /^OK:ERRORS:active=([\d,]*)/) else { return [] }
        return match.1.split(separator: ",").compactMap { Int($0) }
    }

    /// What the user should do about the most important active problem, or nil when there is nothing to do.
    static func attention(_ codes: [Int]) -> String? {
        problems.first { codes.contains($0.code) }?.text
    }

    /// What the user should do at each step of bottle setup.
    static func bottleStep(_ state: Int) -> String {
        switch state {
        case 1: "Take your bottle off Aura."
        case 2: "Keep Aura clear for a moment…"
        case 3: "Put your empty bottle on Aura."
        case 4: "Weighing the empty bottle. Keep it still…"
        case 5: "Take the bottle off and fill it."
        case 6: "Put the full bottle back on Aura."
        case 7: "Weighing the full bottle. Keep it still…"
        default: "Getting ready…"
        }
    }
}
