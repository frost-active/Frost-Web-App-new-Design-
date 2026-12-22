import SwiftUI

@main
struct AuraApp: App {
    @State private var aura = AuraManager(transport: AuraApp.makeTransport())
    @AppStorage("onboardingDone") private var onboardingDone = false

    var body: some Scene {
        WindowGroup {
            Group {
                if onboardingDone { DeviceScreen() } else { OnboardingScreen { onboardingDone = true } }
            }
            .environment(aura)
            .tint(Theme.gold)
            .preferredColorScheme(.dark)
        }
    }

    private static func makeTransport() -> AuraTransport {
        #if DEBUG
        // The simulator has no Bluetooth; `--simulated-aura` runs the whole app against a pretend device.
        if ProcessInfo.processInfo.arguments.contains("--simulated-aura") { return SimulatedAura() }
        #endif
        return BluetoothTransport()
    }
}
