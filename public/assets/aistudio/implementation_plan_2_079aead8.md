# Obsync Smart Pull & Push Timing Engine (Revised)

A battery-gentle, 100% client-side timing engine that keeps Obsync's event-driven Accessibility watcher, eliminates wasted Git spawns and read-only pushes via `FileObserver` + SHA-bound HTTP `ETag` checks + unlock prefetching, adapts app-switch grace with Beta-smoothed EWMA, and leverages Android 12–14 execution APIs with zero backend infrastructure.

## User Review & Confirmed Decisions

- **Keep Accessibility Watcher**: Retains `ObsyncAccessibilityService` for instant, zero-polling open/switch/exit detection and the existing floating pill overlay.
- **Keep Client-Only (No Webhooks / No FCM)**: Remote freshness uses `ACTION_USER_PRESENT` (unlock) + `ETag` prefetch and Obsidian-open `ETag` fast-path—zero server or Firebase webhook relay to maintain.
- **`FileObserver` + Exit Signal Together**: `FileObserver` tracks whether the vault is actually `CLEAN` vs `DIRTY` and tracks write bursts; the Accessibility exit/Home signal remains the primary "session finished" trigger so Obsync doesn't cut noisy commits mid-thought while writing.
- **Unlock `ETag` Prefetch**: On phone unlock (`ACTION_USER_PRESENT`), runs at most one cooldown-gated `If-None-Match` check (when posture allows). If remote moved, prefetches objects into `.git` *only*—the working tree is untouched until Obsidian opens.
- **Beta-Smoothed EWMA App-Switch Grace**: Replaces the fixed 10s switch delay with per-app learned bounce-back rates so quick copy-paste trips don't cut half-finished commits.
- **Battery Whitelist → Optional Toggle**: Removes `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` as a hard requirement/onboarding gate; surfaces it only as an optional Settings toggle (and can softly hint it only if `getHistoricalProcessExitReasons()` detects real OEM kills).
- **Android 12+ Baseline (`minSdk = 31`) + Strategy Dispatcher**: Uses `WorkManager` expedited jobs for dirty screen-off / deferred pushes and a Strategy pattern that routes user-initiated heavy transfers (clone / manual sync) to Android 14 (`API 34+`) `JobScheduler` User-Initiated Data Transfer (UIDT) jobs when available.
- **Silent Fallback**: If `inotify` directory watch limits or `OVERFLOW` events occur, falls back quietly to a single local `git status --porcelain` check on exit with **no** toast, warning banner, or technical jargon pushed to the user.

> [!IMPORTANT]
> Two subtle technical notes baked into this revision:
> 1. **Android 14 UIDT scope**: Android restricts `setUserInitiated(true)` jobs strictly to **user-initiated** actions (manual sync, clone, repair)—silent screen-off/background pushes must still route through `WorkManager` expedited jobs. The Strategy pattern handles this split cleanly.
> 2. **Smart `minSdk` note**: Raising `minSdk` from `24` to `31` (Android 12) matches your request and unlocks clean APIs like `getHistoricalProcessExitReasons()` and `thermalStatus` without legacy branches. *(If you ever want older Android devices supported later, every new component still degrades gracefully.)*

---

## 1. Overview & Core Concept

### Goals

1. **Zero wasted work on read-only sessions**: Opening Obsidian to read and leaving triggers zero `git status`, zero `git fetch`, and zero radio wakes on exit.
2. **Instant Obsidian opens without polling**: Unlock-time `ETag` checks (only in healthy posture + cooldown) prefetch remote objects into `.git` in advance so opening Obsidian performs a fast local merge instead of a cold network fetch.
3. **Cleaner commits on real writing sessions**: `FileObserver` detects write bursts and resets a quiescence timer; Beta-smoothed EWMA holds pushes during likely copy-paste app switches and pushes fast on Home exit.
4. **Honest Android 12–14 power behavior**: Respects Battery Saver, thermal state, standby buckets, and metered networks; uses `WorkManager` expedited jobs and Android 14 UIDT via a clean Strategy interface; detects real OEM kills via process exit history.

---

## 2. User Experience & Visual Design

### Calm Feedback & Transitions

- **Calm Pill Toast Behavior**: Never flashes `"Saving changes..."` on read-only exits when nothing is being pushed. Keeps immediate first-frame `"Checking for updates"` feedback whenever a real remote check runs on Obsidian open (and skips it quietly if the vault was just prefetched/verified within freshness TTL).
- **Subtle Motion**: Uses `AnimatedVisibility` and `spring()` micro-transitions under 300ms when switching timing presets (`Eco`, `Balanced`, `Instant`) or expanding/updating diagnostic state.
- **Silent Fallback**: Users are never alerted about `inotify` watch caps or `OVERFLOW` events—recovery happens silently on exit.

### Settings Additions (Strict Monochrome Material 3)

Reuses existing monochrome tokens (`HeroCanvasBlack`, `OledSurface`, `CharcoalElevated`, `Zinc` hairlines, `ObsidianPurple` active state, semantic `success` / `warning` / `error` badges) with minimum `48.dp` touch targets:

1. **Optional Background Reliability Toggle**: Moves battery optimization exemption from a mandatory requirement into an optional Settings toggle (with a subtle contextual hint *only* if historical process exit records show recent OS/OEM kills).
2. **Timing Mode Selector**: Compact 3-option segmented control (`Eco`, `Balanced` default, `Instant`).
3. **Read-Only Sync Intelligence Card**:
   - **Local watcher**: `Active · Clean` / `Active · Dirty (N files)` / `Standard check` (clean phrasing, no `inotify` jargon)
   - **Policy posture**: `Wi-Fi Full` / `Cellular Lean` / `Battery Saver` / `Thermal Throttled`
   - **Learned habits**: Count of learned bounce-back apps & active prediction window summary
   - **Session metrics**: `ETag 304` skips vs full fetches, read-only exits skipped, and average open sync latency (tabular numerals)

---

## 3. Key Product Decisions & Trade-Offs

- **Keep `FileObserver` + Accessibility exit together**
  - *Why*: `FileObserver` alone would either push too frequently (every typing pause) or miss edits after process kill. Combining `FileObserver` (dirty/clean + write quiescence) with Accessibility exit (intent to leave) gives single, clean commits per session and zero work on read-only visits.
- **Unlock `ETag` Check → Prefetch Only (Cooldown-Gated)**
  - *Why*: `ACTION_USER_PRESENT` is already delivered by Android for free (zero polling). One conditional `GET` (~1 KB, 0 API quota on `304`) throttled by cooldown (e.g., 15 min in Balanced) + healthy posture avoids spamming GitHub when unlocking repeatedly. When remote moved, `fetchRemoteTrackingRef` warms `.git` without touching the working tree—so Obsidian never gets files ripped out from under it mid-read.
- **Fix `ETag` ↔ Commit SHA Binding**
  - *Why*: Stores `etagBoundCommitSha` alongside `remoteCommitEtag` so a `304 Not Modified` response is only trusted when `etagBoundCommitSha == vault.lastCommitSha`. Eliminates stale `ETag` bugs after local pushes/pulls.
- **Beta-Smoothed EWMA for Bounce-Back Grace**
  - *Why*: Uses a Beta-prior smoothed EWMA per switched-to app package (`returnWithin60s` → `1.0` vs `0.0`) so a brand-new app with only 1 switch doesn't overreact, while frequent copy-paste targets smoothly earn longer grace windows (up to 35s in Balanced) and Home/low-return apps settle quickly.
- **Honest Screen-Off Timing Under Android Doze**
  - *Why*: On `ACTION_SCREEN_OFF`, a `CLEAN` vault (with no unpushed commits) is an instant no-op. A `DIRTY` vault runs a short cancelable settle (`2.5s` in Balanced, `0s` in Instant) and hands off to a `WorkManager` expedited push so the save completes cleanly within Android's Doze budget—canceling if the user immediately unlocks to continue editing.
- **Strategy Pattern for Android 12+ / 14+ Execution**
  - *Why*: Separates **user-initiated heavy transfers** (clone, manual sync, repair → Android 14 UIDT `JobScheduler` when `SDK_INT >= 34`, else `WorkManager` expedited) from **background/screen-off/deferred pushes** (`WorkManager` expedited with `RUN_AS_NON_EXPEDITED_WORK_REQUEST` fallback).
- **Thermal, Standby Bucket & OEM-Kill Awareness**
  - *Why*: Reads `PowerManager.isPowerSaveMode`, `PowerManager.currentThermalStatus`, `UsageStatsManager.appStandbyBucket`, and `NetworkCapabilities.NET_CAPABILITY_NOT_METERED`. Skips speculative unlock prefetches when hot, restricted, low-battery, or on metered cellular. Checks `ActivityManager.getHistoricalProcessExitReasons()` on startup to record real OS/OEM kills instead of guessing.

---

## 4. Technical Architecture & Data Strategy *(Technical Reference)*

### System Architecture & Signal Flow

```text
┌─────────────────────────── Event-Driven Device Signals (Zero Polling) ───────────────────────────┐
│  Accessibility Events  │  ACTION_USER_PRESENT / SCREEN_OFF  │  NetworkCallback  │  inotify FS   │
└───────────┬────────────┴─────────────────┬──────────────────┴─────────┬─────────┴───────┬───────┘
            │                              │                            │                 │
            ▼                              ▼                            ▼                 ▼
┌──────────────────────────────┐  ┌──────────────────────────────────┐  ┌─────────────────────────┐
│     VaultDirtyTracker        │  │    EnvironmentPostureProvider    │  │  ProcessHealthMonitor   │
│ • FileObserver(File, mask)   │  │ • Wi-Fi / Metered / Offline      │  │ • HistoricalExitReasons │
│ • CLEAN / DIRTY / UNCERTAIN  │  │ • Battery %, Charging, PowerSave │  │ • Tracks OEM/LMK kills  │
│ • Write burst quiescence     │  │ • ThermalStatus & StandbyBucket  │  │ • Informs optional tip  │
│ • Ignores .git/ & workspace* │  └────────────────┬─────────────────┘  └────────────┬────────────┘
│ • Silent fallback on overflow│                   │                                 │
└──────────────┬───────────────┘                   ▼                                 │
               │                    ┌──────────────────────────────┐                 │
               │                    │  AdaptiveTimingModel (Room)  │                 │
               │                    │ • Beta-smoothed bounce EWMA  │                 │
               │                    │ • 48-slot open histogram     │                 │
               │                    │ • Remote commit gap EWMA     │                 │
               │                    │ • Rolling metrics (304/skip) │                 │
               │                    └──────────────┬───────────────┘                 │
               ▼                                   ▼                                 │
┌──────────────────────────────────────────────────────────────────────┐             │
│                   SyncDecisionEngine (Pure Kotlin)                   │             │
│  Inputs: Event + DirtyState + Posture + AdaptiveTimingModel + Preset │             │
│  Outputs: PullPlan / PushPlan / UnlockPrefetchPlan + graceDelayMs    │             │
└──────────────────────────────────┬───────────────────────────────────┘             │
                                   ▼                                                 │
┌──────────────────────────────────────────────────────────────────────┐             │
│            ObsidianWatcherCoordinator & SyncOrchestrator             │             │
│  • Session state machine + generation-stamped dirty clearing         │             │
│  • SHA-bound ETag 304 fast-path before spawning native Git           │             │
│  • Optimistic push (auto-falls back to fetch+merge on reject)        │             │
│  • Dispatches via BackgroundSyncDispatcher strategy                  │             │
└──────────────────┬───────────────────────────────────┬───────────────┘             │
                   │                                   │                             │
                   ▼                                   ▼                             ▼
┌────────────────────────────────────┐   ┌────────────────────────────────────────────────────────┐
│  BackgroundSyncDispatcher Strategy │   │             Settings & Diagnostics UI                  │
│  • Api34UidtDispatcher (API 34+)   │   │ • Optional battery exemption toggle (+ kill hint)      │
│    for manual sync / clone / repair│   │ • Eco / Balanced / Instant preset selector             │
│  • WorkManagerExpeditedDispatcher  │   │ • Read-only Sync Intelligence card (300ms spring)      │
│    for dirty screen-off & deferred │   └────────────────────────────────────────────────────────┘
└────────────────────────────────────┘
```

### Decision Matrix (Balanced Default)

| Trigger | Local State | Remote / Posture | Action |
| :--- | :--- | :--- | :--- |
| **Phone Unlock** | `IDLE` | Wi-Fi + cool/healthy + not restricted + >15m stale + active window | 1× `ETag` check; if moved, prefetch `.git` only (working tree untouched) |
| **Obsidian Open** | Any | Verified/prefetched within TTL (`20s` hot / `2–5m` normal / `10m` idle) | Skip network check (or local-only merge if prefetched) |
| **Obsidian Open** | Any | Stale & online | SHA-bound `ETag` check; native `git fetch+merge` only if SHA differs |
| **App Switch** | `DIRTY` | Healthy | Defer push with Beta-EWMA grace (`8s`–`35s`); cancel on return |
| **App Switch** | `CLEAN` & no ahead commits | Any | Skip push |
| **Home Exit** | `DIRTY` | Any | Quiescence settle (`3.5s` after last write) → optimistic push |
| **Home Exit** | `CLEAN` & no ahead commits | Any | Immediate silent no-op |
| **Screen Off** | `CLEAN` & no ahead commits | Any | Immediate silent no-op |
| **Screen Off** | `DIRTY` | Online | Cancelable `2.5s` settle → `WorkManager` expedited push |
| **Manual Sync / Clone** | Any | Online | Bypass all TTL/gates → Android 14 UIDT strategy (else expedited WM) |

### Data & State Summary

- **Room (bounded rolling history)**: Compact transition rows (auto-pruned to ~200 entries) + aggregated per-app Beta-EWMA counters, 48-slot open-time histogram, remote commit gap EWMA, and session savings metrics (`etag304Skips`, `fullFetches`, `cleanExitsSkipped`, `avgOpenLatencyMs`).
- **Existing Vault & Prefs**: Adds `etagBoundCommitSha`, `hasUnpushedCommits`, `timingPreset` (`ECO` / `BALANCED` / `INSTANT`), `lastPrefetchSha`, and `lastProcessKillCount` / `lastProcessKillReason`.
- **Gradle Baseline**: Updates `minSdk` from `24` to `31` (Android 12) and uses `FileObserver(File, mask)`, `PowerManager.currentThermalStatus`, `ActivityManager.getHistoricalProcessExitReasons()`, `WorkManager` expedited jobs, and API 34+ UIDT strategy gating.

### Safety & Testing Strategy

1. **Generation-stamped dirty clearing**: Writes arriving *during* an in-flight commit/push increment a write generation so the vault is never falsely marked `CLEAN` after a concurrent edit.
2. **Offline ahead tracking**: `hasUnpushedCommits` ensures a `CLEAN` working tree with a prior offline commit still pushes on exit/reconnect.
3. **Pure JVM unit tests**: Cover `SyncDecisionEngine`, Beta-EWMA convergence, SHA-bound `ETag` mismatch handling, thermal/standby throttling, silent `OVERFLOW` fallback, and `BackgroundSyncDispatcher` strategy selection before wiring UI polish.
