import SwiftUI
import FrostCore

struct DeviceScreen: View {
    @Environment(AuraManager.self) private var aura
    @State private var isFinding = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Device").font(.subheadline).foregroundStyle(Theme.muted)
                    Text("Your FROST Aura").font(.system(.largeTitle, design: .serif, weight: .medium))
                }
                .padding(.bottom, 4)
                connectionCard
                if let message = aura.errorMessage {
                    Banner(title: nil, message: message, icon: "exclamationmark.circle.fill", color: Theme.error)
                }
                if let device = aura.device {
                    if let attention = device.attention {
                        Banner(title: DeviceMessages.needsAttention, message: attention, icon: "exclamationmark.triangle.fill", color: Theme.warning)
                    }
                    bottleCard(device)
                    Card {
                        LabeledContent("Address", value: device.mac)
                        LabeledContent("Firmware", value: device.version.map { "v\($0)" } ?? "Unknown")
                    }
                    .labeledContentStyle(.frost)
                }
            }
            .foregroundStyle(Theme.text)
            .padding(20)
        }
        .background { Theme.background.ignoresSafeArea() }
        .overlay(alignment: .bottom) { notice }
        .sheet(isPresented: $isFinding) { FindScreen() }
    }

    // MARK: Connection

    private var status: (title: String, text: String, color: Color, isWorking: Bool) {
        switch aura.connection {
        case .idle: ("Not connected", aura.lastAura.map { "Last used: \($0.name)" } ?? "Find your FROST Aura nearby", Theme.muted, false)
        case .connecting(let name): ("Connecting…", name, Theme.gold, true)
        case .pairing: ("Pairing…", "Tap Pair when your iPhone asks", Theme.gold, true)
        case .reconnecting(let name): ("Reconnecting…", "Bring \(name) closer or switch it on", Theme.warning, true)
        case .ready(let device): (device.name, "Connected", Theme.success, false)
        }
    }

    private var connectionCard: some View {
        let status = status
        return Card(accent: status.color) {
            HStack(spacing: 16) {
                Group {
                    if status.isWorking { ProgressView().tint(status.color) } else {
                        Image(systemName: aura.device == nil ? "antenna.radiowaves.left.and.right.slash" : "checkmark").font(.title3).foregroundStyle(status.color)
                    }
                }
                .frame(width: 52, height: 52)
                .background(status.color.opacity(0.15), in: .circle)
                .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(status.title).font(.title3.weight(.semibold))
                    Text(status.text).font(.subheadline).foregroundStyle(Theme.muted)
                }
            }
            .accessibilityElement(children: .combine)
            if aura.device != nil {
                Button("Disconnect") { aura.disconnect() }.buttonStyle(.frostSecondary)
            } else if status.isWorking {
                Button("Cancel") { aura.disconnect() }.buttonStyle(.frostSecondary)
            } else {
                HStack(spacing: 10) {
                    if aura.lastAura != nil { Button("Reconnect") { aura.reconnectLast() }.buttonStyle(.frostSecondary) }
                    Button("Find device") { isFinding = true }.buttonStyle(.frostPrimary)
                }
            }
        }
    }

    // MARK: Bottle

    private func bottleCard(_ device: ConnectedAura) -> some View {
        Card {
            Label { Text("Water bottle").font(.headline) } icon: { Image(systemName: "drop.fill").foregroundStyle(Theme.water) }
            if let step = aura.bottleStep {
                HStack(spacing: 12) {
                    ProgressView()
                    Text(step).font(.title3)
                }
                Button("Cancel setup") { Task { await aura.cancelBottleSetup() } }.buttonStyle(.frostSecondary)
            } else {
                Text(bottleText(device.bottle)).font(.subheadline).foregroundStyle(Theme.muted)
                Button(device.bottle?.isSaved == true ? "Set up again" : "Set up bottle") { Task { await aura.setUpBottle() } }
                    .buttonStyle(.frostSecondary)
            }
        }
    }

    private func bottleText(_ bottle: BottleReply?) -> String {
        guard let bottle, bottle.isSaved else { return "Aura weighs your bottle empty and full once, so that it can count what you drink." }
        return "Your bottle is saved." + (bottle.capacityMl.map { " It holds \($0) ml." } ?? "")
    }

    // MARK: Notice

    @ViewBuilder private var notice: some View {
        if let text = aura.notice {
            Label(text, systemImage: "checkmark.circle.fill")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.onGold)
                .padding(.horizontal, 20)
                .padding(.vertical, 14)
                .background(Theme.success, in: .capsule)
                .padding(.bottom, 12)
                .task(id: text) {
                    AccessibilityNotification.Announcement(text).post()
                    try? await Task.sleep(for: .seconds(3))
                    if !Task.isCancelled { aura.notice = nil }
                }
        }
    }
}

private struct FrostLabeledContentStyle: LabeledContentStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack {
            configuration.label.foregroundStyle(Theme.muted)
            Spacer()
            configuration.content.foregroundStyle(Theme.text)
        }
        .font(.subheadline)
    }
}

private extension LabeledContentStyle where Self == FrostLabeledContentStyle {
    static var frost: FrostLabeledContentStyle { FrostLabeledContentStyle() }
}
