import Foundation

/// The raw link to Aura's characteristic. `FrostSession` adds the pacing the firmware needs.
@MainActor
public protocol FrostLink: AnyObject {
    var isConnected: Bool { get }
    /// Writes without response.
    func write(_ text: String) async throws
    func read() async throws -> String
}

public struct BottleSetupError: LocalizedError, Equatable {
    public let message: String
    public var errorDescription: String? { message }
}

/// Everything the app can ask Aura, using the same sequences as the web and Android apps.
@MainActor
public final class FrostSession {
    public typealias Sleep = @Sendable (TimeInterval) async throws -> Void

    /// Called when Aura asks to be paired, so the app can tell the user what is happening.
    public var onPairing: (() -> Void)?

    private let link: FrostLink
    private let sleep: Sleep
    private var lastExchange: Task<Void, Never>?

    public init(link: FrostLink, sleep: @escaping Sleep = { try await Task.sleep(for: .seconds($0)) }) {
        self.link = link
        self.sleep = sleep
    }

    // MARK: Reading

    public func readMac() async throws -> String { try FrostProtocol.parseMac(await send(FrostProtocol.macGet)) }

    public func readVersion() async throws -> String? { FrostProtocol.parseVersion(try await send(FrostProtocol.otaInfo)) }

    /// What the user has to do on Aura, or nil when all is well (or the firmware can't tell).
    public func readAttention() async throws -> String? {
        DeviceMessages.attention(DeviceMessages.activeProblems(try await send(FrostProtocol.errorsGet)))
    }

    public func readBottle() async throws -> BottleReply? { BottleReply(try await command(FrostProtocol.bottleStatus)) }

    // MARK: Changing

    /// Setting the clock is the first change after connecting, so that is where a new iPhone gets paired.
    public func syncTime(_ date: Date = Date()) async throws { _ = try await command(FrostProtocol.setTime(date)) }

    /// Sends a whole configuration and returns once Aura is really using it.
    public func sendConfiguration(json: String) async throws {
        try await exclusive { [self] in
            let begin = try await ask(FrostProtocol.jsonBegin)
            guard begin == "OK:JSON_BEGIN" || begin == "OK" else { throw DeviceReplyError(begin) }
            // Split between Unicode scalars, so that a chunk is always valid UTF-8 on its own.
            let scalars = Array(json.unicodeScalars)
            for start in stride(from: 0, to: scalars.count, by: FrostProtocol.jsonChunkSize) {
                var chunk = String.UnicodeScalarView()
                chunk.append(contentsOf: scalars[start..<min(start + FrostProtocol.jsonChunkSize, scalars.count)])
                try await write(FrostProtocol.jsonChunkPrefix + String(chunk))
            }
            try await write(FrostProtocol.jsonEnd)
            try await waitUntilApplied()
        }
    }

    /// Starts bottle setup and follows it to the end. Returns only when Aura has really saved the bottle.
    public func setUpBottle(onStep: (String) -> Void) async throws {
        let before = try await readBottle()
        _ = try await command(FrostProtocol.bottleLearnStart)
        var started = false
        var idleReads = 0
        // About 15 minutes: Aura gives up on a step after 3 minutes and there are 4 steps to wait for.
        for _ in 0..<720 {
            try await sleep(1)
            guard let bottle = try await readBottle() else { continue }
            switch bottle.state {
            case BottleReply.complete: return
            case BottleReply.cancelled: throw BottleSetupError(message: "Bottle setup was cancelled. Your bottle was not changed.")
            case BottleReply.failed: throw BottleSetupError(message: "Bottle setup didn't finish. Place Aura on a level surface and try again.")
            case 0:
                // Back to idle between two reads: the saved values tell whether it finished. Before it starts, allow a few reads.
                if started, bottle.isSaved, bottle.values != before?.values { return }
                idleReads += 1
                if started || idleReads >= 5 { throw BottleSetupError(message: "Bottle setup didn't finish. Try again.") }
            default:
                started = true
                onStep(DeviceMessages.bottleStep(bottle.state))
            }
        }
        throw BottleSetupError(message: "Bottle setup didn't finish. Try again.")
    }

    /// A running `setUpBottle` then ends with a "cancelled" error.
    public func cancelBottleSetup() async throws { _ = try await command(FrostProtocol.bottleLearnCancel) }

    // MARK: Exchanges

    private func command(_ text: String) async throws -> String {
        let reply = try await send(text)
        if reply.hasPrefix("ERROR:") { throw DeviceReplyError(reply) }
        return reply
    }

    private func send(_ text: String) async throws -> String {
        try await exclusive { [self] in try await ask(text) }
    }

    /// Runs one exchange at a time: Aura has a single reply slot, so two overlapping commands would read each other's reply.
    private func exclusive<T: Sendable>(_ exchange: @escaping @MainActor () async throws -> T) async throws -> T {
        let previous = lastExchange
        let task = Task { @MainActor in
            await previous?.value
            try Task.checkCancellation()
            return try await exchange()
        }
        lastExchange = Task { _ = try? await task.value }
        return try await withTaskCancellationHandler { try await task.value } onCancel: { task.cancel() }
    }

    private func write(_ text: String) async throws {
        try await link.write(text)
        try await sleep(FrostProtocol.writeDelay)
    }

    private func read() async throws -> String {
        try await sleep(FrostProtocol.statusDelay)
        return try await link.read()
    }

    private func ask(_ text: String) async throws -> String {
        try await write(text)
        var reply = try await read()
        if reply == FrostProtocol.notEncrypted { reply = try await pairAndResend(text) }
        for _ in 0..<3 where reply == FrostProtocol.busy {
            try await sleep(0.4)
            try await write(text)
            reply = try await read()
        }
        return reply
    }

    /// iOS has no call to start pairing. Aura asks for it when it refuses a change, and iOS then shows its own request.
    /// Resending is safe: Aura did not run the refused command, and each resend makes it ask again. Waits about 45 seconds.
    private func pairAndResend(_ text: String) async throws -> String {
        onPairing?()
        for _ in 0..<10 {
            for _ in 0..<6 {
                try await sleep(0.5)
                if try await readWhilePairing() == FrostProtocol.linkEncrypted { break }
            }
            try await write(text)
            if let reply = try await readWhilePairing(), reply != FrostProtocol.notEncrypted, reply != FrostProtocol.linkEncrypted {
                return reply
            }
        }
        throw DeviceReplyError(FrostProtocol.notEncrypted)
    }

    /// A read may fail while iOS is pairing; a lost link or a cancelled task is final.
    private func readWhilePairing() async throws -> String? {
        do { return try await read() } catch {
            if !link.isConnected || error is CancellationError { throw error }
            return nil
        }
    }

    /// Newer firmware first answers `OK:JSON_QUEUED` and reports the result once the configuration is really in use.
    private func waitUntilApplied() async throws {
        var reply = ""
        for _ in 0..<40 {
            reply = try await read()
            if reply == "OK:JSON_APPLIED" { return }
            if reply.hasPrefix("ERROR:") { throw DeviceReplyError(reply) }
            try await sleep(0.25)
        }
        throw DeviceReplyError(reply, message: DeviceMessages.noAnswer)
    }
}
