# Implementation Checklist

Legend: ✅ done & verified here · 🟡 done, needs device/Firebase to verify · ⬜ pending

## Phase 0 — Analysis & plan
- ✅ Analyse web app, `frost.py`, Firestore rules, Functions contract
- ✅ Architecture, screen inventory, Firebase plan (this folder)

## Phase 1 — Foundation
- ⬜ Gradle project, version catalog, wrapper, R8, signing config template
- ⬜ Theme (dark/light), typography, component kit
- ⬜ Hilt, navigation shell, DataStore, Room

## Phase 2 — Domain (unit‑tested on JVM)
- ⬜ `DeviceJsonBuilder` (schema_ver 6 + ui_meta) golden tests
- ⬜ `SyncedConfigParser` (modern / pre‑ui_meta / legacy flat)
- ⬜ `SyncDates` (`withCurrentSyncStartDates`)
- ⬜ `StatisticsParser` (+ `STATS_*` stream rules), adherence, hydration goal/streak
- ⬜ Challenge rules, end‑date calc, ranking, challenge device JSON
- ⬜ `FrostProtocol` response parsers (MAC, OTA info, device info)

## Phase 3 — BLE
- ⬜ Scanner (name prefixes), permissions gate
- ⬜ GATT client: MTU, serial queue, 80/150 ms timing, chunked JSON
- ⬜ Device manager: connect/recover/disconnect, MAC→time sync→OTA info
- ⬜ Foreground service (connectedDevice)

## Phase 4 — Firebase
- ⬜ Auth (email, Google), session flow
- ⬜ Binding (transaction), ownership check
- ⬜ Schedule sync (check → BLE → atomic save), history
- ⬜ Statistics BLE→Firestore→Room, snapshot flow
- ⬜ Challenges (listeners + callables), notifications `readAt`

## Phase 5 — Screens (see 02‑SCREEN‑INVENTORY)
- ⬜ Auth · Onboarding · Home · Habits/Editor/Dial · Hydration · Stretch/Wellness · Insights · Reports · Challenges · Achievements · Device (+Wi‑Fi/OTA/Audio/Bottle) · Profile

## Phase 6 — Release
- ⬜ Notifications channels + WorkManager sync + daily summary
- ⬜ Adaptive icon, splash, accessibility pass (TalkBack, 48 dp targets, contrast)
- ⬜ Real‑device BLE QA matrix (Android 10/12/14, Pixel/Samsung)
- ⬜ Firebase App Check, Crashlytics, Play listing, Data‑safety form, privacy policy URL
- ⬜ Internal testing track → closed → production
