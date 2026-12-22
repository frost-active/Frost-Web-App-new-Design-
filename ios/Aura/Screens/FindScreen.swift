import SwiftUI

struct FindScreen: View {
    @Environment(AuraManager.self) private var aura
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var search = 0

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("Keep your Aura switched on and within arm's reach.").font(.subheadline).foregroundStyle(Theme.muted)
                    if let message = aura.errorMessage {
                        Banner(title: nil, message: message, icon: "exclamationmark.circle.fill", color: Theme.error)
                        Button("Open Settings") { openURL(URL(string: UIApplication.openSettingsURLString)!) }.buttonStyle(.frostSecondary)
                    }
                    ForEach(aura.found) { device in
                        Button {
                            aura.connect(id: device.id, name: device.name)
                            dismiss()
                        } label: {
                            Card(accent: Theme.gold) {
                                HStack {
                                    Text(device.name).font(.headline)
                                    Spacer()
                                    Text(device.signal > -65 ? "Near" : "Further away").font(.subheadline).foregroundStyle(Theme.muted)
                                    Image(systemName: "chevron.right").foregroundStyle(Theme.muted).accessibilityHidden(true)
                                }
                            }
                        }
                        .buttonStyle(.plain)
                    }
                    if aura.isScanning {
                        HStack(spacing: 10) {
                            ProgressView()
                            Text("Searching…").foregroundStyle(Theme.muted)
                        }
                    } else {
                        if aura.found.isEmpty, aura.errorMessage == nil {
                            Text("No Aura found. If another phone is connected to it, disconnect that one first.").foregroundStyle(Theme.muted)
                        }
                        Button("Search again") { search += 1 }.buttonStyle(.frostSecondary)
                    }
                }
                .foregroundStyle(Theme.text)
                .padding(20)
            }
            .background { Theme.background.ignoresSafeArea() }
            .navigationTitle("Find your Aura")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
            .task(id: search) { await aura.scan() }
        }
    }
}
