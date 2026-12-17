<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" height="112" alt="Obsync icon" />

# Obsync

**Obsidian Sync for Android. Fixed.**

Battery-conscious monochrome GitHub vault sync for Obsidian, built on native Git binaries and instant focus detection

[![License](https://img.shields.io/badge/license-CC%20BY--NC--ND%204.0-lightgrey)](LICENSE)
[![Android](<https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3ddc84?logo=android&logoColor=white>)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7f52ff?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285f4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)

[![Gradle](https://img.shields.io/badge/Gradle-9.3.1-02303a?logo=gradle&logoColor=white)](https://gradle.org)
[![Room](https://img.shields.io/badge/Room-2.7.0-3ddc84?logo=android&logoColor=white)](https://developer.android.com/training/data-storage/room)
[![Firebase](https://img.shields.io/badge/Firebase-Auth%20%2B%20App%20Check-ffca28?logo=firebase&logoColor=black)](https://firebase.google.com)
[![Git](https://img.shields.io/badge/Git-bundled%20arm64%20%2F%20x86__64-f05032?logo=git&logoColor=white)](https://git-scm.com)

</div>

## Quick start

Requires Android SDK 36.1, JDK 21 and [`just`](https://just.systems) (Gradle 9.3.1 runs through the wrapper).

```bash
cp .env.example .env   # optional: telemetry ingest, GitHub App slug, debug App Check token
just dev               # build the debug APK
just install           # build and install it on a connected device
```

Or open the project folder in Android Studio and run the `app` configuration on a device or emulator (API 24+, `arm64-v8a` or `x86_64`).

## Feature Highlights

- ⚡ **Native Git, no reimplementation**: a real `git` binary and its shared libraries are bundled for `arm64-v8a` and `x86_64` in `jniLibs` and executed as a subprocess with a bundled CA bundle, so pull, commit and push behave exactly like Git.
- 🔋 **Zero background polling**: no periodic or ETag jobs are scheduled. An `AccessibilityService` detects when Obsidian gains focus, loses it, goes home, or the screen turns off and unlocks, and syncs only on those transitions.
- 🔄 **Pull on open, push on leave**: opening Obsidian pulls updates from GitHub; leaving it debounces, commits and pushes your vault. Conflicts are resolved automatically with conflict copies or through the in-app diff resolver.
- 🗂️ **Vault maintenance**: pending changes, ahead/behind counts, `.gitignore` presets, sync history and GitHub session renewal live in slide-over sub-pages and drawer cards.
- 🎨 **Strict monochrome Compose UI**: Material 3 dark palette, Space Grotesk / Inter / JetBrains Mono type scale, an OpenGL ASCII stream hero shader with modes for uncloned, idle, pull, push and stopped, and a spring-driven slide-to-clone control.
- 🔊 **Tactile feedback**: a bundled set of eleven sound cues (`clasp`, `unclasp`, `rocker`, `nudge`, `uplink`, `downlink`, …) paired with haptics, each toggleable in settings.
- 🐙 **Two ways to sign in**: Firebase GitHub OAuth (GitHub App installations) gated by Firebase App Check with Play Integrity in release builds, or a fine-grained Personal Access Token that never touches Firebase.
- 🛰️ **Sync pill overlay**: a singleton accessibility overlay reports syncing, synced, offline, warning and error states on top of other apps.
- 🔐 **Tokens encrypted at rest**: GitHub tokens are sealed with Android Keystore AES-256-GCM, passed to Git through `GIT_CONFIG_*` environment variables instead of the command line and redacted from Git output.
- 🧹 **Scrubbed telemetry**: Better Stack ingestion passes every message through `PrivacyScrubber` (tokens, auth headers, emails and storage paths are masked), and crash reports are queued locally until uploaded.
- 💾 **Local-first state**: Room stores vaults, sync history and the telemetry queue; DataStore holds settings; WorkManager runs immediate sync requests.

## How sync works

1. **Onboarding** walks through welcome, GitHub sign-in, repository selection, permissions (All Files Access, Accessibility service, battery optimization exemption) and vault location, ending with slide-to-clone.
2. **Obsidian opens** → the watcher triggers a pull (`CHECKING` → `PULL`) and shows the `Syncing` pill immediately.
3. **Obsidian closes, you go home or the screen turns off** → pending edits are committed with the configured message template and pushed (`PUSH`). The pill reports `Synced`, `Offline`, `Warning` or `Sync failed`.
4. **Drawer and sub-pages** expose repository setup, conflicts, pending changes, `.gitignore`, sync history and session renewal without leaving the app.

## Project structure

```text
.
├── app
│   ├── src
│   │   ├── main
│   │   │   ├── java/com/example
│   │   │   │   ├── auth                  # Firebase GitHub OAuth + App Check gate
│   │   │   │   ├── data
│   │   │   │   │   ├── github            # GitHub REST API + repository
│   │   │   │   │   ├── local             # Room database, DAOs, entities
│   │   │   │   │   └── prefs             # DataStore settings + Keystore crypto
│   │   │   │   ├── feedback              # Haptics + sound cue engine
│   │   │   │   ├── git                   # Git binary manager, engine, maintenance
│   │   │   │   ├── service               # Accessibility watcher + pill overlay
│   │   │   │   ├── sync                  # Orchestrator, Obsidian watcher, workers
│   │   │   │   ├── telemetry             # Crash reporter + Better Stack upload
│   │   │   │   ├── ui
│   │   │   │   │   ├── components        # Drawer, sheets, onboarding steps, cards
│   │   │   │   │   ├── screens           # Hero screen + onboarding pager
│   │   │   │   │   └── theme             # Monochrome palette + typography
│   │   │   │   ├── MainActivity.kt
│   │   │   │   └── ObsyncApplication.kt
│   │   │   ├── jniLibs                   # Bundled arm64-v8a / x86_64 Git binaries
│   │   │   └── res                       # Launcher icons, fonts, cues, XML config
│   │   └── test                          # JUnit + Robolectric unit tests
│   └── build.gradle.kts
├── gradle/libs.versions.toml
├── .editorconfig
├── .env.example
├── build.gradle.kts
├── gradle.properties
├── justfile
├── metadata.json
└── settings.gradle.kts
```

## Configuration

`.env` (copied from `.env.example`) feeds `BuildConfig` through the Secrets Gradle plugin:

| Variable                                   | Purpose                                                                                                        |
| ------------------------------------------ | -------------------------------------------------------------------------------------------------------------- |
| `BETTER_STACK_HOST` / `BETTER_STACK_TOKEN` | Better Stack HTTP log ingestion endpoint and source token                                                      |
| `GITHUB_APP_SLUG`                          | GitHub App slug used to open single-repository installation (defaults to `obsisync` in `app/build.gradle.kts`) |
| `FIREBASE_APPCHECK_DEBUG_TOKEN`            | Debug-only App Check token registered in Firebase Console                                                      |

Firebase Authentication, App Check and the OAuth redirect deep link are configured in `app/google-services.json` and `app/src/main/AndroidManifest.xml` for the application ID `com.aistudio.obsync.vxqmkz`.

## Development

`justfile` wraps the Gradle tasks with JDK 21 / Android SDK defaults and bootstraps a local release key under `.signing/` when no signing environment variables are set:

| Command        | What it does                                               |
| -------------- | ---------------------------------------------------------- |
| `just fmt`     | Format Kotlin sources with ktlint                          |
| `just lint`    | ktlint style check + Android Lint on the debug variant     |
| `just test`    | JVM unit tests                                             |
| `just check`   | lint + tests (default)                                     |
| `just dev`     | Build the debug APK                                        |
| `just prod`    | Build the signed, minified release APK                     |
| `just install` | Build the debug APK and install it on the connected device |
| `just clean`   | Remove Gradle build output                                 |

Formatting and style come from ktlint (`intellij_idea` code style in `.editorconfig`; Compose functions are exempt from naming). Every recipe is a plain Gradle task, so Android Studio, CI and agents use the same entry points:

```bash
./gradlew :app:ktlintCheck
./gradlew :app:lintDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Unit tests cover App Check gating, vault maintenance/conflict parsing, sync behavior, pill toasts, tactile feedback and the telemetry pipeline.

## Security

- **Token storage**: GitHub tokens are encrypted with an AES-256-GCM key held in Android Keystore (`CryptoHelper`).
- **Token handling**: credentials reach Git through `GIT_CONFIG_KEY_*` / `GIT_CONFIG_VALUE_*` environment variables, never argv, and are stripped from captured stdout/stderr and logs.
- **App Check gate**: Firebase-backed GitHub sign-in is fail-closed behind Play Integrity attestation in release builds; PAT sign-in remains completely independent of Firebase.
- **Telemetry**: every captured string is scrubbed for GitHub tokens, authorization headers, embedded URL credentials, emails and storage paths before upload.

## Contributing

Issues and pull requests are welcome. Before opening a pull request, run `just check`.

Keep a pull request focused on one change, and describe the behavior that changed rather than the files you touched. Commits follow the emoji-prefixed convention already used in the history (`✨` feature, `🍱` assets, `📝` docs, `🔧` config, …).

## License

CC BY-NC-ND 4.0. See [LICENSE](LICENSE).
