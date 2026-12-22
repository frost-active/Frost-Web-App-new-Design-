import Foundation
import FrostCore
import Observation

struct ConnectedAura: Equatable {
    var name: String
    var mac: String
    var version: String?
    /// What the user has to do on Aura, nil when all is well.
    var attention: String?
    var bottle: BottleReply?
}

/// Owns the one connection to Aura and everything the screens show about it.
@MainActor
@Observable
final class AuraManager {
    enum Connection: Equatable {
        case idle
        case connecting(String)
        case pairing(String)
        /// The link dropped; iOS connects again by itself as soon as Aura is back in range.
        case reconnecting(String)
        case ready(ConnectedAura)
    }

    private(set) var connection = Connection.idle
    private(set) var found: [FoundAura] = []
    private(set) var isScanning = false
    /// The current step while a bottle is being set up.
    private(set) var bottleStep: String?
    private(set) var lastAura: SavedAura?
    var errorMessage: String?
    var notice: String?

    var device: ConnectedAura? {
        if case .ready(let device) = connection { return device }
        return nil
    }

    private let transport: AuraTransport
    private let defaults: UserDefaults
    private var session: FrostSession?
    private var connectTask: Task<Void, Never>?

    init(transport: AuraTransport, defaults: UserDefaults = .standard) {
        self.transport = transport
        self.defaults = defaults
        lastAura = defaults.data(forKey: "lastAura").flatMap { try? JSONDecoder().decode(SavedAura.self, from: $0) }
        transport.onDrop = { [weak self] in self?.linkDropped() }
    }

    // MARK: Finding

    /// Shows the system's Bluetooth question if it was not asked before.
    func requestBluetooth() async { try? await transport.prepare() }

    func scan() async {
        guard !isScanning else { return }
        isScanning = true
        errorMessage = nil
        found = []
        defer { isScanning = false }
        do {
            try await transport.prepare()
            for await aura in transport.scan() {
                found.removeAll { $0.id == aura.id }
                found.append(aura)
                found.sort { $0.signal > $1.signal }
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    // MARK: Connecting

    func connect(id: UUID, name: String) {
        start(id: id, name: name, state: .connecting(name), waitsForever: false)
    }

    func reconnectLast() {
        if let lastAura { connect(id: lastAura.id, name: lastAura.name) }
    }

    func disconnect() {
        connectTask?.cancel()
        connectTask = nil
        session = nil
        bottleStep = nil
        connection = .idle
        transport.disconnect()
    }

    private func linkDropped() {
        guard let lastAura, device != nil else { return }
        session = nil
        bottleStep = nil
        start(id: lastAura.id, name: lastAura.name, state: .reconnecting(lastAura.name), waitsForever: true)
    }

    private func start(id: UUID, name: String, state: Connection, waitsForever: Bool) {
        let previous = connectTask
        previous?.cancel()
        errorMessage = nil
        connection = state
        connectTask = Task {
            await previous?.value
            guard !Task.isCancelled else { return }
            do {
                let device = try await open(id: id, name: name, waitsForever: waitsForever)
                try Task.checkCancellation()
                connection = .ready(device)
                notice = DeviceMessages.connected
                save(SavedAura(id: id, name: name))
            } catch {
                guard !Task.isCancelled else { return }
                session = nil
                transport.disconnect()
                connection = .idle
                errorMessage = error.localizedDescription
            }
        }
    }

    /// The same order as the other apps: address, clock (which pairs a new iPhone), version, problems, bottle.
    private func open(id: UUID, name: String, waitsForever: Bool) async throws -> ConnectedAura {
        try await transport.prepare()
        let link = try await transport.connect(id: id, waitsForever: waitsForever)
        let session = FrostSession(link: link)
        session.onPairing = { [weak self] in self?.connection = .pairing(name) }
        let mac = try await session.readMac()
        try await session.syncTime()
        // Older firmware may not know these; the connection is still good without them.
        let version = try? await session.readVersion()
        let attention = try? await session.readAttention()
        let bottle = try? await session.readBottle()
        guard link.isConnected else { throw TransportError.connectionLost }
        self.session = session
        return ConnectedAura(name: name, mac: mac, version: version, attention: attention, bottle: bottle)
    }

    private func save(_ aura: SavedAura) {
        lastAura = aura
        defaults.set(try? JSONEncoder().encode(aura), forKey: "lastAura")
    }

    // MARK: Bottle

    func setUpBottle() async {
        guard let session, bottleStep == nil else { return }
        errorMessage = nil
        bottleStep = "Getting ready…"
        defer { if self.session === session { bottleStep = nil } }
        do {
            try await session.setUpBottle { [weak self] in self?.bottleStep = $0 }
            let bottle = try? await session.readBottle()
            guard self.session === session, var device else { return }
            if let bottle { device.bottle = bottle }
            connection = .ready(device)
            notice = DeviceMessages.bottleSaved
        } catch {
            // After a lost link the connection card already says what is going on.
            if self.session === session { errorMessage = error.localizedDescription }
        }
    }

    func cancelBottleSetup() async {
        do { try await session?.cancelBottleSetup() } catch { errorMessage = error.localizedDescription }
    }
}
