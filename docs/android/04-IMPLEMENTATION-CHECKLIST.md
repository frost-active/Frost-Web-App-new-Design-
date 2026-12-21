# Implementation Checklist (status after the first build session)

Legend: ✅ done & verified here (compiles, JVM-tested or built) · 🟡 implemented, **needs a real phone / the live Firebase project to verify** · ⬜ not started

## Phase 0 — Analysis & plan
- ✅ Web app, `frost.py`, Firestore rules and Functions contract analysed
- ✅ Architecture, screen inventory, Firebase plan (this folder)

## Phase 1 — Foundation
- ✅ Gradle project, version catalog, wrapper, R8 release build (4 MB unsigned APK), signing template
- ✅ Theme (dark/light/system), typography, component kit
- ✅ Hilt, navigation shell, DataStore, Room

## Phase 2 — Domain (49 JVM tests passing)
- ✅ `DeviceJsonBuilder` (schema_ver 6 + ui_meta), round-trip test through the parser
- ✅ `SyncedConfigParser` (modern / pre-ui_meta / legacy flat)
- ✅ `SyncDates`, `ScheduleEdits`, habit derivation / streaks, `Timeline`
- ✅ `StatisticsParser`, adherence & hydration maths, reports, achievements
- ✅ Challenge rules, end-date calc, ranking, challenge device JSON
- ✅ `FrostProtocol` + `FrostSession` against a fake link (JSON chunking, paging, parsers)

## Phase 3 — BLE
- 🟡 Scanner (name prefixes + show-all), permission/Bluetooth gate
- 🟡 GATT client: MTU 247, serial queue, 80/150 ms pacing, write-without-response
- 🟡 Device manager: connect → `MAC:GET` → `SET time` → `OTA:INFO`; back-off recovery
- 🟡 Foreground service (connectedDevice) with Disconnect action

## Phase 4 — Firebase
- 🟡 Auth (email, Google via Credential Manager), password reset
- 🟡 Binding transaction + ownership check
- 🟡 Schedule sync (ownership → server read → build → BLE → atomic save + history)
- 🟡 Statistics BLE → Firestore → Room → UI
- 🟡 Challenges (listeners + callables), notification `readAt`

## Phase 5 — Screens
- 🟡 Auth · Onboarding · Home · Habits + editor + 24 h dial + sync bar · Hydration · Wellness (eye/stretch/walk/meditation/meds/custom) · Insights · Reports (share) · Achievements · Challenges (list, invites, 3-step wizard, leaderboard) · Device hub, scan, rename, audio/DND, bottle, Wi-Fi, OTA, advanced · Profile/settings
- ⬜ Visual QA on real screens (no emulator was available) — expect spacing/polish passes

## Phase 6 — Release
- 🟡 Notification channels, challenge alerts, daily summary (WorkManager)
- ⬜ Real-device BLE QA matrix (Android 10/12/14; Pixel + Samsung)
- ⬜ Play listing assets (screenshots, feature graphic, final icon), privacy policy URL, Data-safety form
- ⬜ App Check (Play Integrity), Crashlytics

## Known gaps vs. the web app (deliberately deferred)
- ✅ Aura AI habit assistant (`POST frost-ai-eehc.onrender.com/parse`; ✦ button on Your day, port of `aiHabitConfig.ts`)
- ✅ Music library picker for Pomodoro / Meditation / Healing (published CSV; set `MUSIC_SHEET_CSV_URL`, `frost.musicSheetCsvUrl` in local.properties, or `VITE_MUSIC_SHEET_CSV_URL` in ../.env)
- ✅ Batch challenge drafts (several drafts sent together to the same friends, one combined device write)
- ⬜ Planned-slot adherence from `configHistory` (Android uses device ack/miss counters)
- ⬜ Closed-app push for challenges (needs FCM + a new Cloud Function — a backend change)
- ⬜ Instrumented (on-device) UI tests
