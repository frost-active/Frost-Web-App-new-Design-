# Screen Inventory

Bottom navigation (5): **Home · Habits · Insights · Challenges · Device**. Profile/Settings opens from the Home avatar.

| # | Module | Screen | Purpose / key states | Web equivalent |
|---|---|---|---|---|
| 1 | Auth | Welcome / Sign in | Email+password, Google, loading, field errors (same messages as web) | `AuthScreen.tsx` |
| 2 | Auth | Register / Reset password | Create account (+displayName), password reset mail | `AuthScreen.tsx` |
| 3 | Onboarding | Permissions & first‑device wizard | Explains BT/notification permissions → scan → connect → bind | `DeviceBinding` |
| 4 | Dashboard | **Home** | Greeting, adherence ring, hydration glass, today's habit timeline, device chip, next reminder, quick actions | `StatisticsPage` + dial |
| 5 | Habits | Habit list (“My day”) | All habits, on/off, streak "Day N", parked habits, add | `HabitRail` |
| 6 | Habits | Habit editor | Cue times (≤12), duration, active days, streak length/validity window, medication doses, custom (recurring/one‑off date) | `HabitEditor`, `HabitFields` |
| 7 | Scheduling | **24‑h day dial + Sync** | Visual 24h timeline of all cues, DND window, dirty indicator, “Sync to device” with progress/undo | `ConfigureDial`, `SyncStatus` |
| 8 | Hydration | Hydration | Goal, glass fill, today ml, week/month bars, goal‑met days, streak, bottle calibration & consumption tracking | `DeviceBottleControls`, kpis() |
| 9 | Stretching | Stretch tracking | Acks vs misses, schedule shortcut, week/month trend (also Eye/Walk/Meditation via a shared “Wellness habit” screen) | stats ack panel |
| 10 | Statistics | Insights → Day / Week / Month | Ring chart per category, KPIs, digest | `StatisticsPage` |
| 11 | Reports | Daily / Weekly / Monthly report | Shareable summary (text + image share sheet), per category tiers | `digest()` |
| 12 | Challenges | Challenge list + invites | Pending/active/completed, accept/decline, bell | `ChallengesPage` |
| 13 | Challenges | New challenge wizard (3 steps) | habit → friends (exact email search) → review/send | `NewChallengeModal` |
| 14 | Challenges | Challenge detail / leaderboard | Standings, streaks, ended summary | `Leaderboard` |
| 15 | Achievements | Achievements | Derived badges (streak formed, hydration goal streaks, challenge wins) — computed client‑side, no new collections | new (derived) |
| 16 | Device | Device hub | Connection state, scan/connect/disconnect, MAC, name (rename), firmware, battery of sync, bind prompt | `DevicePage` |
| 17 | Device | Scan & select | Live list, “likely FROST” first, show all | `find_frost_device` |
| 18 | Device | Wi‑Fi setup | SSID/password (no `|`), status | frost.py 22/23 |
| 19 | Device | Firmware (OTA) | info, check, start (warning), status, cancel | frost.py 24‑28 |
| 20 | Device | Audio & volume, bottle calibration, DND | `SET VOLUME`, `BOTTLE:*`, `DND:*` | frost.py 29, 3‑9 |
| 21 | Device | Advanced / diagnostics | custom command, raw status, statistics history clear (confirm) | frost.py 13‑17 |
| 22 | Profile | Profile & Settings | Name, email, photo, sign out, notification prefs, theme, units, delete‑account info, app version, privacy/terms links | new + Auth |

Cross‑cutting components: permission gate, offline banner, error banner with retry, skeleton loaders, empty states, confirm dialogs (every destructive action mirrors the `[y/N]` prompts in `frost.py`).

## Design language — “quiet luxury”
Deep midnight‑teal & warm champagne‑gold accents on near‑black (dark default) with a warm ivory light theme; large serif display numerals (e.g. *Fraunces*‑style via system serif fallback), generous spacing, 28 dp rounded surfaces, soft glow rings, subtle haptics and spring animations. Habit colours follow the web `--c-*` tokens (water=sky, meds, eye, stretch, walk, meditation, custom, clean, healing, pomodoro).
