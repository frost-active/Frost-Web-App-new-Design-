import SwiftUI

/// The dark FROST look, with the same colours as the Android app's `Theme.kt`.
enum Theme {
    static let gold = Color(hex: 0xD8B26A)
    static let success = Color(hex: 0x5DCAA5)
    static let warning = Color(hex: 0xD4A24C)
    static let error = Color(hex: 0xE4674F)
    static let water = Color(hex: 0x29ABE2)
    static let text = Color(hex: 0xF3EFE6)
    static let muted = Color(hex: 0x8FA3A8)
    static let card = Color(hex: 0x0F1E25)
    static let onGold = Color(hex: 0x1B1405)
    static let background = LinearGradient(colors: [Color(hex: 0x0B1A20), Color(hex: 0x050C10)], startPoint: .top, endPoint: .bottom)
}

extension Color {
    init(hex: UInt32) {
        self.init(red: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }
}

struct Card<Content: View>: View {
    var accent: Color?
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 14) { content }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Theme.card, in: .rect(cornerRadius: 24))
            .overlay { RoundedRectangle(cornerRadius: 24).stroke(accent?.opacity(0.35) ?? .white.opacity(0.12)) }
    }
}

struct FrostButtonStyle: ButtonStyle {
    var isPrimary = true

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .multilineTextAlignment(.center)
            .foregroundStyle(isPrimary ? Theme.onGold : Theme.text)
            .padding(.horizontal, 12)
            .frame(maxWidth: .infinity, minHeight: 50)
            .background(isPrimary ? Theme.gold : .white.opacity(0.08), in: .rect(cornerRadius: 16))
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

extension ButtonStyle where Self == FrostButtonStyle {
    static var frostPrimary: FrostButtonStyle { FrostButtonStyle() }
    static var frostSecondary: FrostButtonStyle { FrostButtonStyle(isPrimary: false) }
}

/// An icon with a message, for problems and things to do.
struct Banner: View {
    let title: String?
    let message: String
    let icon: String
    let color: Color

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: icon).foregroundStyle(color).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                if let title { Text(title).font(.headline) }
                Text(message).font(.subheadline)
            }
        }
        .foregroundStyle(Theme.text)
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(color.opacity(0.14), in: .rect(cornerRadius: 18))
        .accessibilityElement(children: .combine)
    }
}
