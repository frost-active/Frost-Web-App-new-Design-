import SwiftUI

/// Three pages on how Aura works, then the Bluetooth question. The texts match the Android app.
struct OnboardingScreen: View {
    let onFinished: () -> Void

    private struct Page { let icon, title, text: String }

    private static let pages = [
        Page(icon: "sparkles", title: "Welcome to FROST Aura", text: "Aura sits on your desk, holds your bottle and reminds you of the habits you choose. It already works on its own; this app makes it yours."),
        Page(icon: "drop.fill", title: "Answer with a sip", text: "When a reminder appears, take a sip. Aura weighs your bottle each time you put it back and adds up what you drink."),
        Page(icon: "clock", title: "Your day, your rules", text: "Aura keeps to your day even when your iPhone is away."),
        Page(icon: "antenna.radiowaves.left.and.right", title: "Pair with your Aura", text: "We use Bluetooth to find your device, keep its clock right and set it up. We never use Bluetooth to track your location."),
    ]

    @Environment(AuraManager.self) private var aura
    @State private var index = 0
    @State private var isAsking = false

    private var isLast: Bool { index == Self.pages.count - 1 }

    var body: some View {
        VStack(spacing: 28) {
            GeometryReader { area in
                ScrollView {
                    page(Self.pages[index])
                        .frame(maxWidth: .infinity, minHeight: area.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
            HStack(spacing: 8) {
                ForEach(Self.pages.indices, id: \.self) { i in
                    Capsule().fill(i == index ? Theme.gold : .white.opacity(0.18)).frame(width: i == index ? 22 : 8, height: 8)
                }
            }
            .accessibilityHidden(true)
            VStack(spacing: 8) {
                Button(isLast ? "Continue" : "Next") { next() }
                    .buttonStyle(.frostPrimary)
                    .disabled(isAsking)
                Button("Skip") { withAnimation { index = Self.pages.count - 1 } }
                    .frame(minHeight: 44)
                    .foregroundStyle(Theme.muted)
                    .opacity(isLast ? 0 : 1)
                    .disabled(isLast)
                    .accessibilityHidden(isLast)
            }
        }
        .padding(28)
        .background { Theme.background.ignoresSafeArea() }
    }

    private func page(_ page: Page) -> some View {
        VStack(spacing: 16) {
            Image(systemName: page.icon)
                .font(.system(size: 48))
                .foregroundStyle(Theme.gold)
                .frame(width: 112, height: 112)
                .background(Theme.gold.opacity(0.2), in: .circle)
                .padding(.bottom, 20)
                .accessibilityHidden(true)
            Text(page.title).font(.system(.largeTitle, design: .serif, weight: .medium)).foregroundStyle(Theme.text)
            Text(page.text).foregroundStyle(Theme.muted)
        }
        .multilineTextAlignment(.center)
    }

    private func next() {
        guard isLast else { return withAnimation { index += 1 } }
        isAsking = true
        Task {
            await aura.requestBluetooth()
            onFinished()
        }
    }
}
