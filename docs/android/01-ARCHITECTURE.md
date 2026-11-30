# FROST AURA — Android Architecture

Native Android (Kotlin, Jetpack Compose, Material 3) client for the FROST AURA hardware. It is a **second client of the existing backend**: same Firebase project, same Firestore documents, same BLE protocol as the React web app and `frost.py`. No backend schema changes.

## 1. What the web app does (analysis summary)

| Web source | What it contributes | Android home |
|---|---|---|
| `src/firebase.ts` | Project `frost-aura-web-app---new`, Auth, Firestore, Functions (`us-central1`) | `data/firebase/*` |
| `src/ble.ts` + `frost.py` | GATT characteristic `4af12345-6789-abcd-ef12-3456789abcde`, write‑without‑response, 80 ms write delay, 150 ms status delay, JSON in 40‑char chunks | `data/ble/*` |
| `legacy.ts › toDeviceJSON` | Exact **schema_ver 6** device JSON + `ui_meta` cloud copy | `domain/schedule/DeviceJsonBuilder` |
| `config/syncedConfig.ts` | Reads every historical saved shape back into the editor model | `domain/schedule/SyncedConfigParser` |
| `utils/deviceSyncDates.ts` | `withCurrentSyncStartDates` validity-window rules | `domain/schedule/SyncDates` |
| `StatisticsSync.tsx` | `STATS:*` line protocol parser + upload to `devices/{mac}/statistics/{date}` | `domain/stats/StatisticsParser`, `data/repo/StatisticsRepository` |
| `legacy.ts` stats section | adherence %, hydration goal/streak, planned-slot logic | `domain/stats/*` |
| `components/DeviceBinding.tsx` | Transactional bind to `deviceBindings/{mac-with-dashes}` | `data/repo/DeviceBindingRepository` |
| `DeviceConfigSync.tsx` | `configs/current` + `configHistory`, ownership check, daily goal, DND, name | `data/repo/ScheduleRepository` |
| `DeviceFirmwareSync.ts` | `OTA:INFO` parse, version manifest compare | `data/repo/FirmwareRepository` |
| `DeviceBottleSync.ts` | bottle calibration flags on device doc | `data/repo/DeviceRepository` |
| `features/challenges/*` | callable Functions, rules, ranking, device JSON for challenges | `domain/challenge/*`, `data/repo/ChallengeRepository` |
| `components/configure/store.ts` | habit derivation, streak/“Day N” logic, `isDue` | `domain/habit/*` |
| `aiHabitConfig.ts` | Aura AI scheduler (`POST https://frost-ai-eehc.onrender.com/parse`) | phase 2 (`data/remote/AuraAiClient`) |

## 2. Layering (MVVM + Repository + UDF)

```
┌──────────────────────── ui / feature/* ─────────────────────────┐
│ Composable Screen  ◄── UiState (StateFlow) ── ViewModel(@Hilt)  │
│        └── UiEvent/Action ─────────────────────►                │
└───────────────────────────────┬─────────────────────────────────┘
                                │ suspend / Flow
┌───────────────────────────────▼─────────────────────────────────┐
│ domain/  (pure Kotlin, no Android — unit-tested on the JVM)     │
│  model · schedule · stats · habit · challenge · ble(protocol)   │
└───────────────────────────────┬─────────────────────────────────┘
                                │ interfaces
┌───────────────────────────────▼─────────────────────────────────┐
│ data/                                                           │
│  firebase (Auth, Firestore, Functions) · ble (Gatt, Scanner,    │
│  FrostDeviceManager) · local (Room + DataStore) · repo impls    │
└─────────────────────────────────────────────────────────────────┘
```

* **Kotlin Coroutines + Flow** everywhere; Firestore snapshot listeners become `callbackFlow`.
* **Hilt** for DI; **Navigation‑Compose** (type‑safe string routes) with a bottom bar of 5 tabs.
* **One source of truth per concept**: `FrostDeviceManager` (BLE session state), `ScheduleRepository` (last synced schedule), `StatisticsRepository` (Room cache ← Firestore ← BLE).

## 3. Package structure (`com.frostactive.aura`)

```
app/src/main/java/com/frostactive/aura/
  FrostApp.kt, MainActivity.kt
  core/            Result/AppError, dispatchers, time (DateProvider), logging
  domain/
    model/         Habit, HabitKind, DaySet, TimeOfDay, DeviceInfo …
    schedule/      DeviceSchedule, DeviceJsonBuilder, SyncedConfigParser, SyncDates, StreakWindow
    stats/         DayStats, StatisticsParser, Adherence, HydrationMath
    challenge/     ChallengeRules, Ranking, ChallengeDeviceJson, models
    ble/           FrostProtocol (commands, UUIDs, response parsers)
  data/
    ble/           FrostScanner, FrostGattClient, FrostDeviceManager, FrostConnectionService
    firebase/      FirestorePaths, mappers
    local/         Room (stats cache, outbox), DataStore (settings)
    repo/          AuthRepository, DeviceBindingRepository, ScheduleRepository,
                   StatisticsRepository, ChallengeRepository, FirmwareRepository
    di/            Hilt modules
  notifications/   Channels, NotificationHelper, SyncWorker
  ui/
    theme/         Colors, Type, Shapes, FrostTheme (light+dark)
    components/    GlassCard, ProgressRing, StatTile, PrimaryButton, EmptyState, LoadingState, ErrorBanner …
    navigation/    FrostNavHost, Routes
  feature/
    auth/ onboarding/ dashboard/ habits/ hydration/ stretch/ stats/ reports/
    challenges/ device/ profile/
```

## 4. BLE design (protocol preserved, no new commands)

* **Characteristic lookup**: iterate discovered services, pick the one with CHAR UUID (the Python client discovers the service implicitly, so no service UUID is needed on Android).
* **Name filter**: prefixes `FROST`, `ESP32_RTC` (as `frost.py`); "show all devices" escape hatch like the script.
* **Serial operation queue** (`Mutex`): every `write` → `delay(80 ms)`; every `read` → `delay(150 ms)` before reading. `write` uses `WRITE_TYPE_NO_RESPONSE`.
* **MTU**: request 247 right after connect. `JSON_CHUNK:` + 40 chars = 51 bytes, which exceeds the 20‑byte default payload; the client **fails fast with a clear error** if the negotiated MTU can't carry a chunk (we do not change the chunk size — that is the firmware protocol).
* **Connection lifecycle** (`FrostDeviceManager`, a singleton state machine): `Idle → Scanning → Connecting → Discovering → Ready → (Disconnected/Recovering)`. On `Ready`: `MAC:GET` → `SET <local time>` → `OTA:INFO` → publish MAC (web‑app `frost-device-mac` event equivalent) → binding check.
* **Recovery**: unexpected disconnect → exponential back‑off reconnect (2 s, 4 s, 8 s … ≤ 60 s) to the last bonded address while the user hasn't explicitly disconnected; `autoConnect=true` fallback.
* **Background**: a `connectedDevice` **foreground service** keeps the GATT session alive while the app is backgrounded (Android 14 requires the `FOREGROUND_SERVICE_CONNECTED_DEVICE` permission and a visible notification). Without it Android may kill the connection; with it we reconnect as above. Scheduled statistics sync uses `WorkManager` (opportunistic, not guaranteed on Doze).
* **Permissions**: API 31+: `BLUETOOTH_SCAN` (`neverForLocation`) + `BLUETOOTH_CONNECT`; API ≤30: `ACCESS_FINE_LOCATION` + legacy `BLUETOOTH/ADMIN`; API 33+: `POST_NOTIFICATIONS`. A permission “gate” composable explains each prompt before asking.

### Commands implemented (all already exist in `frost.py` / web app)
`JSON_BEGIN` · `JSON_CHUNK:` · `JSON_END` · `SET <ts>` · `MAC:GET` · `DEVICE:GET` · `DEVICE:NAME:GET|SET:` · `STATS:GET|TODAY|NEXT|HISTORY|HISTORY_NEXT|DAY:|RESET|HISTORY_CLEAR` · `BOTTLE:LEARN_START|LEARN_CANCEL|STATUS` · `CONSUMPTION_ENABLE|DISABLE|STATUS|RESET|GOAL:` · `WIFI:SET:ssid|pw`, `WIFI:STATUS` · `OTA:INFO|CHECK|START|STATUS|CANCEL` · `SET VOLUME n`. Web‑app‑only but existing: `DND:ON|OFF`, `BIND:OK`.

## 5. Local persistence

* **DataStore (Preferences)**: last device address/name/MAC, onboarding done, theme, reminder prefs, daily‑summary time.
* **Room**: `day_stats` cache (offline Statistics), `pending_upload` outbox (BLE‑read stats waiting for network), cached `last_synced_config` JSON. Firestore's own offline cache stays enabled.

## 6. Notifications

Channels: `device_status` (service, low), `challenges` (default), `daily_summary` (low), `reminders` (high, optional phone mirror of the schedule). Challenge bell items (`users/{uid}/notifications`) are surfaced as system notifications while a listener is alive (foreground service / app open); FCM for fully closed‑app push is a Phase‑2 item (needs a new Cloud Function — deliberately not done now, as it would be a backend change).

## 7. Security & data safety principles

* Writes only to documents the web app already writes, with the same field names; `merge: true` for partial updates.
* **Never** write `challenges/**`, `users/*/notifications` (except `readAt`), `deviceBindings` updates — Firestore rules forbid them and Cloud Functions own them.
* Schedule sync follows the web order exactly: ownership check → compare with saved → BLE upload → only then save `configs/current` + `configHistory` in one transaction.
* Wi‑Fi password is never logged or stored locally.
* Release build: R8 + resource shrinking, `allowBackup=false`, no secrets in repo (`google-services.json` supplied by the owner).
