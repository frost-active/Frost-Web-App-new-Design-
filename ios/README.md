# FROST Aura for iPhone

Native SwiftUI app, iOS 17 or later. It uses the same Bluetooth protocol and the same texts as the web and Android apps.

## What works now
- First-use pages and the Bluetooth question.
- Find, connect and pair with Aura. The clock is set on every connection, and a dropped link comes back by itself.
- Firmware version, "Aura needs attention", and bottle setup step by step.

Not built yet: sign-in, habits and sync, statistics, challenges, the Aura assistant, sounds, Wi-Fi and firmware updates.

## Run it
Open `Aura.xcodeproj` in Xcode 16 or later. Bluetooth needs a real iPhone: choose your team under *Signing & Capabilities*, then Run.
In the simulator, turn on the `--simulated-aura` launch argument (*Product > Scheme > Edit Scheme > Run > Arguments*) to use a pretend Aura.

## Without a Mac
The *iOS* workflow on GitHub runs the tests, builds the app and walks through it in the simulator. Its `ios-screenshots` file holds a picture of every screen.
Installing the app on an iPhone needs an Apple Developer account (TestFlight).

## Layout
- `FrostCore/`: protocol, pairing, bottle setup and device texts, with tests (`swift test`). No UI and no Bluetooth code.
- `Aura/Bluetooth/`: Core Bluetooth, and the simulated Aura for debug builds.
- `Aura/AuraManager.swift`: the one connection and the state the screens show.
- `Aura/Screens/`: the screens.

## Good to know
- iOS has no call that starts pairing. Aura asks for it when it refuses a change, and iOS then shows its request; `FrostSession` waits and sends the change again.
- iOS hides Bluetooth addresses. The app remembers Aura by the identifier iOS gives it, and reads the real address with `MAC:GET`.
- Every text about the device comes from `DeviceMessages.swift`. Never show a raw reply.
