import CoreBluetooth
import FrostCore

/// Bluetooth through Core Bluetooth. All callbacks arrive on the main queue, so everything here runs on the main actor.
@MainActor
final class BluetoothTransport: NSObject, AuraTransport {
    var onDrop: (() -> Void)?

    private static let scanTime = 10.0
    private static let connectTime = 20.0

    /// Created on first use, because creating it is what shows the system's Bluetooth question.
    private var central: CBCentralManager?
    private var stateWaiters: [CheckedContinuation<Void, Never>] = []
    private var scanResults: AsyncStream<FoundAura>.Continuation?
    private var link: BluetoothLink?

    // MARK: AuraTransport

    func prepare() async throws {
        let central = central ?? CBCentralManager(delegate: self, queue: .main)
        self.central = central
        if central.state == .unknown || central.state == .resetting {
            await withCheckedContinuation { stateWaiters.append($0) }
        }
        switch central.state {
        case .poweredOn: return
        case .unauthorized: throw TransportError.notAllowed
        case .unsupported: throw TransportError.notSupported
        default: throw TransportError.turnedOff
        }
    }

    func scan() -> AsyncStream<FoundAura> {
        AsyncStream { results in
            scanResults?.finish()
            scanResults = results
            central?.scanForPeripherals(withServices: nil)
            let timer = Task { [weak self] in
                try? await Task.sleep(for: .seconds(Self.scanTime))
                guard !Task.isCancelled else { return }
                self?.central?.stopScan()
                results.finish()
            }
            results.onTermination = { reason in
                timer.cancel()
                if case .cancelled = reason { Task { @MainActor [weak self] in self?.central?.stopScan() } }
            }
        }
    }

    func connect(id: UUID, waitsForever: Bool) async throws -> FrostLink {
        disconnect()
        guard let central, let peripheral = central.retrievePeripherals(withIdentifiers: [id]).first else { throw TransportError.notFound }
        let link = BluetoothLink(peripheral: peripheral)
        self.link = link
        central.connect(peripheral)
        let timer = Task {
            try await Task.sleep(for: .seconds(Self.connectTime))
            link.close(TransportError.connectFailed)
        }
        if waitsForever { timer.cancel() }
        defer { timer.cancel() }
        do {
            try await withTaskCancellationHandler { try await link.waitUntilOpen() } onCancel: {
                Task { @MainActor in link.close(TransportError.connectionLost) }
            }
        } catch {
            if self.link === link { disconnect() } else { central.cancelPeripheralConnection(peripheral) }
            throw error
        }
        return link
    }

    func disconnect() {
        guard let link else { return }
        self.link = nil
        link.close(TransportError.connectionLost)
        central?.cancelPeripheralConnection(link.peripheral)
    }

    private func lost(_ peripheral: CBPeripheral, _ error: Error?, whileConnecting: Bool) {
        guard let link, link.peripheral == peripheral else { return }
        let wasOpen = link.isConnected
        if (error as? CBError)?.code == .peerRemovedPairingInformation {
            link.close(TransportError.pairingLost)
        } else {
            link.close(whileConnecting ? TransportError.connectFailed : .connectionLost)
        }
        self.link = nil
        if wasOpen { onDrop?() }
    }
}

extension BluetoothTransport: @preconcurrency CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        guard central.state != .unknown, central.state != .resetting else { return }
        stateWaiters.forEach { $0.resume() }
        stateWaiters = []
        if central.state != .poweredOn {
            scanResults?.finish()
            // Turning Bluetooth off ends every connection without a separate callback.
            if let link { lost(link.peripheral, nil, whileConnecting: false) }
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi: NSNumber) {
        let name = advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? peripheral.name
        guard let name, FrostProtocol.isFrostName(name) else { return }
        scanResults?.yield(FoundAura(id: peripheral.identifier, name: name, signal: rssi.intValue))
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard link?.peripheral == peripheral else { return }
        peripheral.discoverServices(nil)
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        lost(peripheral, error, whileConnecting: true)
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        lost(peripheral, error, whileConnecting: false)
    }
}
