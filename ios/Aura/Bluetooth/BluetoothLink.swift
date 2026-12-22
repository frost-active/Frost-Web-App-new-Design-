import CoreBluetooth
import FrostCore

/// One connection to Aura's characteristic.
@MainActor
final class BluetoothLink: NSObject, FrostLink {
    let peripheral: CBPeripheral

    private static let readTime = 5.0

    private var characteristic: CBCharacteristic?
    private var servicesLeft = 0
    private var opening: CheckedContinuation<Void, Error>?
    private var reading: CheckedContinuation<String, Error>?
    /// Reads that timed out; their late replies must not answer a newer read.
    private var lateReads = 0
    private var closedBy: Error?

    init(peripheral: CBPeripheral) {
        self.peripheral = peripheral
        super.init()
        peripheral.delegate = self
    }

    var isConnected: Bool { closedBy == nil && characteristic != nil }

    func waitUntilOpen() async throws {
        if let closedBy { throw closedBy }
        if characteristic != nil { return }
        try await withCheckedThrowingContinuation { opening = $0 }
    }

    /// Ends the link and everything waiting on it. The first reason counts.
    func close(_ error: Error) {
        guard closedBy == nil else { return }
        closedBy = error
        opening?.resume(throwing: error)
        opening = nil
        reading?.resume(throwing: error)
        reading = nil
    }

    func write(_ text: String) async throws {
        let data = Data(text.utf8)
        for _ in 0..<50 where isConnected && !peripheral.canSendWriteWithoutResponse {
            try await Task.sleep(for: .milliseconds(20))
        }
        guard isConnected, let characteristic else { throw closedBy ?? TransportError.connectionLost }
        guard data.count <= peripheral.maximumWriteValueLength(for: .withoutResponse) else { throw TransportError.connectFailed }
        peripheral.writeValue(data, for: characteristic, type: .withoutResponse)
    }

    func read() async throws -> String {
        guard isConnected, let characteristic else { throw closedBy ?? TransportError.connectionLost }
        let timer = Task {
            try await Task.sleep(for: .seconds(Self.readTime))
            guard let reading else { return }
            self.reading = nil
            lateReads += 1
            reading.resume(throwing: TransportError.noAnswer)
        }
        defer { timer.cancel() }
        return try await withCheckedThrowingContinuation {
            reading = $0
            peripheral.readValue(for: characteristic)
        }
    }
}

extension BluetoothLink: @preconcurrency CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        let services = peripheral.services ?? []
        guard error == nil else { return close(TransportError.connectFailed) }
        guard !services.isEmpty else { return close(TransportError.notAura) }
        servicesLeft = services.count
        services.forEach { peripheral.discoverCharacteristics([CBUUID(string: FrostProtocol.characteristicUUID)], for: $0) }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        servicesLeft -= 1
        if characteristic == nil, let match = service.characteristics?.first {
            characteristic = match
            opening?.resume()
            opening = nil
        } else if characteristic == nil, servicesLeft == 0 {
            close(TransportError.notAura)
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        if lateReads > 0 { lateReads -= 1; return }
        guard let reading else { return }
        self.reading = nil
        if error != nil { return reading.resume(throwing: TransportError.noAnswer) }
        let text = String(decoding: characteristic.value ?? Data(), as: UTF8.self)
        reading.resume(returning: text.trimmingCharacters(in: .whitespacesAndNewlines.union(.controlCharacters)))
    }
}
