import Foundation
import FrostCore

struct FoundAura: Identifiable, Equatable {
    let id: UUID
    let name: String
    /// Signal strength in dBm; closer to zero is nearer.
    let signal: Int
}

/// iOS hides Bluetooth addresses; this identifier is how this iPhone recognises the same Aura later.
struct SavedAura: Codable, Equatable {
    let id: UUID
    let name: String
}

enum TransportError: LocalizedError {
    case notSupported, notAllowed, turnedOff, notFound, connectFailed, notAura, connectionLost, pairingLost, noAnswer

    var errorDescription: String? {
        switch self {
        case .notSupported: "This device doesn't support Bluetooth."
        case .notAllowed: "Aura needs Bluetooth. Allow it in Settings > Apps > FROST Aura."
        case .turnedOff: "Turn Bluetooth on to find your Aura."
        case .notFound: "Your Aura wasn't found. Tap Find device to look for it."
        case .connectFailed: "Couldn't connect to Aura. Move closer and try again."
        case .notAura: "This device doesn't look like a FROST Aura. Choose your Aura from the list."
        case .connectionLost: "Aura disconnected. Keep it close and switched on, then connect again."
        case .pairingLost: DeviceMessages.pairingFailed
        case .noAnswer: DeviceMessages.noAnswer
        }
    }
}

/// Finds and connects Aura: real Bluetooth, or the simulated one.
@MainActor
protocol AuraTransport: AnyObject {
    /// Called when a finished connection drops without `disconnect()`.
    var onDrop: (() -> Void)? { get set }
    /// Returns once Bluetooth is allowed and on.
    func prepare() async throws
    func scan() -> AsyncStream<FoundAura>
    func connect(id: UUID, waitsForever: Bool) async throws -> FrostLink
    func disconnect()
}
