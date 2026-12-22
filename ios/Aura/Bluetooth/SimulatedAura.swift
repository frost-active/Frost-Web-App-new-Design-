#if DEBUG
import Foundation
import FrostCore

/// A pretend Aura for the simulator, UI tests and design work. It answers like the Frost_Spiritual firmware.
@MainActor
final class SimulatedAura: AuraTransport, FrostLink {
    var onDrop: (() -> Void)?
    private(set) var isConnected = false

    private var reply = ""
    private var pairingStarted: Date?
    private var encrypted = false
    private var bottleStarted: Date?
    private var bottleSaved = false

    func prepare() async throws {}

    func scan() -> AsyncStream<FoundAura> {
        AsyncStream { results in
            Task {
                try? await Task.sleep(for: .seconds(1))
                results.yield(FoundAura(id: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!, name: "FROST Aura", signal: -48))
                try? await Task.sleep(for: .seconds(2))
                results.finish()
            }
        }
    }

    func connect(id: UUID, waitsForever: Bool) async throws -> FrostLink {
        try await Task.sleep(for: .seconds(1))
        isConnected = true
        return self
    }

    func disconnect() { isConnected = false }

    func write(_ text: String) async throws {
        guard isConnected else { throw TransportError.connectionLost }
        reply = answer(text)
    }

    func read() async throws -> String {
        guard isConnected else { throw TransportError.connectionLost }
        if let pairingStarted, !encrypted, Date().timeIntervalSince(pairingStarted) > 2 {
            encrypted = true
            reply = "OK:ENCRYPTED"
        }
        return reply
    }

    private func answer(_ text: String) -> String {
        switch text {
        case "MAC:GET": return "DEVICE_MAC:AA:BB:CC:DD:EE:FF"
        case "OTA:INFO": return "OTA_INFO:version=1.2.0,busy=no"
        case "ERRORS:GET": return "OK:ERRORS:active=07;log="
        case "BOTTLE:STATUS": return bottle()
        default: break
        }
        guard encrypted else {
            pairingStarted = pairingStarted ?? Date()
            return "ERROR:NOT_ENCRYPTED"
        }
        if text == "BOTTLE:LEARN_START" { bottleStarted = Date() }
        if text == "BOTTLE:LEARN_CANCEL" { bottleStarted = nil }
        return "OK"
    }

    /// Two seconds for each of the seven steps, then saved.
    private func bottle() -> String {
        var state = 0
        if let bottleStarted {
            state = min(Int(Date().timeIntervalSince(bottleStarted) / 2) + 1, 8)
            if state == 8 { bottleSaved = true }
        }
        return "BOTTLE:state=\(state),valid=\(bottleSaved ? 1 : 0),empty=210.0,full=710.0,capacity=\(bottleSaved ? 500 : 0)"
    }
}
#endif
