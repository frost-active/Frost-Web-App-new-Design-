# FROST AURA — Android app

Native Kotlin · Jetpack Compose · Material 3 · MVVM · Hilt · Coroutines/Flow · Room + DataStore · Firebase (Auth, Firestore, Functions) · BLE.
Uses the **same Firebase project and BLE protocol** as the web app and `frost.py`. Design docs: [`../docs/android`](../docs/android).

## Open in Android Studio
1. *File → Open* → choose this `android/` folder (Android Studio Ladybug or newer, JDK 17+).
2. Let Gradle sync. A `local.properties` pointing at your SDK is created automatically (the one in this repo is git-ignored).
3. Add Firebase config (below), pick the **debug** variant, run on a **real phone** (BLE does not work in the emulator).

## Firebase setup (one-time, ~5 minutes)
1. Firebase Console → project **frost-aura-web-app---new** → ⚙ Project settings → *Add app → Android*.
   * Package name: `com.frostactive.aura` (add a second app `com.frostactive.aura.debug` for debug builds — or use one file containing both).
   * SHA-1/SHA-256: run `./gradlew signingReport` and add the **debug** fingerprints. Later add the **Play App Signing** fingerprints (Play Console → *Setup → App signing*).
2. Download `google-services.json` → put it in `android/app/` (it is git-ignored).
3. Rebuild. Email/password and Google sign-in already work against the existing user pool. If the app shows "Firebase isn't connected yet", the file is missing.
4. In Google Cloud Console → *APIs & Services → Credentials*, restrict the Android API key to the package + SHA-1.

Nothing in Firestore rules, indexes or Cloud Functions is changed by this app.

## Run the checks
```bash
./gradlew :app:testDebugUnitTest      # JVM tests: device JSON, parsers, BLE protocol, pairing, messages, challenges, edits, Aura assistant
./gradlew :app:assembleDebug          # debug APK
./gradlew :app:bundleRelease          # Play Store bundle (.aab)
```

## Release signing & Play Store
1. Create an upload key: `keytool -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000`
2. Create `android/keystore.properties` (git-ignored):
   ```
   storeFile=../upload.jks
   storePassword=…
   keyAlias=upload
   keyPassword=…
   ```
3. `./gradlew :app:bundleRelease` → upload `app/build/outputs/bundle/release/app-release.aab` to Play Console → **Internal testing** first.
4. Play Console requirements to complete: Data-safety form (account email, health & fitness data: hydration/medication reminders, device IDs), privacy-policy URL, content rating, target audience, and a Bluetooth/foreground-service declaration (type *connectedDevice*: "keeps the link to the user's FROST wearable alive").
5. Bump `versionCode` in `app/build.gradle.kts` for every upload.

## Architecture in one minute
`ui/` (theme + components + nav) → `feature/*` (Compose screens + ViewModels) → `data/repo/AppDataHub` (single source of truth) → `data/ble`, `data/firebase`, `data/local` → `domain/` (pure Kotlin, unit-tested: schema-6 JSON builder, saved-config parser, stats maths, challenge rules, FROST protocol session).

## Aura assistant
The ✦ button on *Your day* opens Aura, the same AI schedule assistant as the web app. It posts the sentence plus the current device JSON to `BuildConfig.AURA_AI_URL` (the web's `frost-ai-eehc.onrender.com/parse`), and `domain/assistant/AuraScheduler.kt` is a line-by-line port of `aiHabitConfig.ts` (follow-up questions, requested days and streaks, Take Pill template cleanup). Answers land in the draft only, like the web; the user reviews and taps **Sync**.

## Protocol parity notes
* No hardware commands were invented. Everything comes from `frost.py` plus those the web app also uses: `DND:ON|OFF`, `BIND:OK`, `SET:GOAL <ml>`, `ERRORS:GET`, `AUDIO:UPLOAD_*`.
* Firmware with pairing answers `ERROR:NOT_ENCRYPTED` to any change until the phone is bonded. `FrostSession` then bonds (no code) and sends the command again. Setting the clock at connect is the first change, so that is where pairing happens.
* Newer firmware answers `OK:JSON_QUEUED` first and `OK:JSON_APPLIED` once a schedule is in use; only the second counts as synced.
* Every text about the device comes from `domain/ble/DeviceMessages.kt`. Never show a raw reply, except under *Advanced → Custom firmware command*.
* The web exporter writes `cycles: 1` in every Pomodoro lap (laps never carry a `cycles` field). The Android builder copies that byte-for-byte (`DeviceJsonBuilder.POMODORO_LAP_CYCLES_ON_WIRE`). **Confirm with the firmware owner whether this is intended** — if not, fix it in both clients.
* Re-binding an already-owned device is skipped on Android (the web's `set(merge)` would be rejected by the `update: false` rule).
