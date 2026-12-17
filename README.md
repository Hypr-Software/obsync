<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" height="112" alt="Obsync icon" />

# Obsync

**Obsidian Sync for Android. Fixed.**

Obsidian Sync, built on native Git binaries anz zero background activity.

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

## Distributions

Two product flavors share the same `applicationId` and code base, and are built as signed `release` artifacts:

- **Play (`play`)** — full features: Firebase GitHub OAuth, App Check, Google Credential Manager and Better Stack telemetry. `just play` produces `app-play-release.aab` for the Play Console / internal track; it reads `BETTER_STACK_*` from `.env` or CI secrets.
- **GitHub (`github`)** — de-Googled APK for GitHub Releases: no Firebase dependencies or `google-services.json`, PAT-only sign-in, and Better Stack telemetry disabled (`TelemetrySecrets` compiles to empty strings, so no token is read or shipped). `just github` produces `app-github-release.apk`.

Each distribution has its own signing key: Play uses the `upload` alias (`KEYSTORE_PATH` / `STORE_PASSWORD` / `KEY_PASSWORD`, or `.signing/release.keystore` locally), while the GitHub APK uses an isolated `github` alias (`GITHUB_KEYSTORE_PATH` / `GITHUB_STORE_PASSWORD` / `GITHUB_KEY_PASSWORD`, or `.signing/github.keystore`). Keep the GitHub key stable so installed APKs can be updated in place.

## Feature Highlights

- ⚡ **Native Git**: a real `git` binary and its shared libraries are bundled for `arm64-v8a` and `x86_64` in `jniLibs` and executed as a subprocess with a bundled CA bundle, so pull, commit and push behave exactly like Git.
- 🔋 **Zero background polling**: no periodic or ETag jobs are scheduled. An `AccessibilityService` detects when Obsidian gains focus, loses it, goes home, or the screen turns off and unlocks, and syncs only on those transitions.
- 🔄 **Pull on open, push on leave**: opening Obsidian pulls updates from GitHub; leaving it debounces, commits and pushes your vault. Conflicts are resolved automatically with conflict copies or through the in-app diff resolver.
- 🗂️ **Vault maintenance**: pending changes, ahead/behind counts, `.gitignore` presets, sync history and GitHub session renewal live in slide-over sub-pages and drawer cards.
- 🔊 **Taptic Engine**: Haptics feedbacks and beautifully crafted sound effects.
- 🛰️ **Sync pill overlay**: a singleton accessibility overlay reports syncing, synced, offline, warning and error states on top of other apps.
- 🔐 **Tokens encrypted at rest**: GitHub tokens are sealed with Android Keystore AES-256-GCM, passed to Git through `GIT_CONFIG_*` environment variables instead of the command line and redacted from Git output.
- 🧹 **Telemetry**: in the Play flavor, Better Stack ingestion passes every message through `PrivacyScrubber` (tokens, auth headers, emails and storage paths are masked), and crash reports are queued locally until uploaded. The GitHub flavor disables telemetry and ships without Firebase.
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
│   │   │   │   ├── auth                  # auth interfaces + shared helpers
│   │   │   │   ├── data
│   │   │   │   │   ├── github            # GitHub REST API + repository
│   │   │   │   │   ├── local             # Room database, DAOs, entities
│   │   │   │   │   └── prefs             # DataStore settings + Keystore crypto
│   │   │   │   ├── feedback              # Haptics + sound cue engine
│   │   │   │   ├── git                   # Git binary manager, engine, maintenance
│   │   │   │   ├── service               # Accessibility watcher + pill overlay
│   │   │   │   ├── sync                  # Orchestrator, Obsidian watcher, scheduler
│   │   │   │   ├── telemetry             # Crash reporter + Better Stack upload
│   │   │   │   ├── ui
│   │   │   │   │   ├── components        # Drawer, sheets, onboarding steps, cards
│   │   │   │   │   ├── screens           # Hero screen + onboarding pager
│   │   │   │   │   └── theme             # Monochrome palette + typography
│   │   │   │   ├── MainActivity.kt
│   │   │   │   └── ObsyncApplication.kt
│   │   │   ├── jniLibs                   # Bundled arm64-v8a / x86_64 Git binaries
│   │   │   └── res                       # Launcher icons, fonts, cues, XML config
│   │   ├── play                          # Firebase auth, App Check, telemetry secrets, google-services.json
│   │   ├── playDebug                     # Debug App Check provider
│   │   ├── playRelease                   # Play Integrity App Check provider
│   │   ├── github                        # No-op auth/App Check + empty telemetry secrets
│   │   ├── test                          # Shared JUnit + Robolectric + Roborazzi tests
│   │   ├── testPlay                      # Play-only tests
│   │   └── androidTest                   # Instrumented tests
│   └── build.gradle.kts
├── .github                               # CI, staging and production workflows + version script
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
| `BETTER_STACK_HOST` / `BETTER_STACK_TOKEN` | Play flavor only: Better Stack HTTP log ingestion endpoint and source token                                    |
| `GITHUB_APP_SLUG`                          | GitHub App slug used to open single-repository installation (defaults to `obsisync` in `app/build.gradle.kts`) |
| `FIREBASE_APPCHECK_DEBUG_TOKEN`            | Debug-only App Check token registered in Firebase Console                                                      |

Firebase Authentication, App Check and the OAuth redirect deep link are configured in `app/src/play/google-services.json` and `app/src/main/AndroidManifest.xml` for the application ID `com.aistudio.obsync.vxqmkz`. Only the `play` flavor includes `google-services.json` and the Firebase dependencies. The file embeds the Android API key, so it is gitignored: download it from the Firebase Console into `app/src/play/google-services.json` for local Play builds, or let CI write it from the base64-encoded `GOOGLE_SERVICES_JSON_B64` repository secret. When `.env` is absent the Secrets plugin falls back to `.env.example` placeholders, which keeps telemetry disabled.

## Development

`justfile` wraps the Gradle tasks with JDK 21 / Android SDK defaults and bootstraps a local key per distribution under `.signing/` when the signing environment variables are unset:

| Command        | What it does                                               |
| -------------- | ---------------------------------------------------------- |
| `just fmt`     | Format Kotlin sources with ktlint                          |
| `just lint`    | ktlint style check + Android Lint on both debug flavors    |
| `just test`    | JVM unit tests + Roborazzi screenshot verification         |
| `just check`   | lint + tests (default)                                     |
| `just dev`     | Build the Play debug APK                                   |
| `just github`  | Build the signed, minified GitHub release APK              |
| `just play`    | Build the signed, minified Play release AAB                |
| `just prod`    | Build both release artifacts                               |
| `just install` | Build the debug APK and install it on the connected device |
| `just clean`   | Remove Gradle build output                                 |

Formatting and style come from ktlint (`intellij_idea` code style in `.editorconfig`; Compose functions are exempt from naming). Every recipe is a plain Gradle task, so Android Studio, CI and agents use the same entry points. Tasks are flavor-qualified; unflavored names such as `lintDebug`, `testDebugUnitTest` or `assembleRelease` do not exist:

```bash
./gradlew :app:ktlintCheck
./gradlew :app:lintPlayDebug :app:lintGithubDebug
./gradlew :app:testPlayDebugUnitTest -Proborazzi.test.verify=true
./gradlew :app:assemblePlayDebug
./gradlew :app:assembleGithubRelease
./gradlew :app:bundlePlayRelease
```

Instrumented tests run on Gradle Managed Devices (`pixel2Api36` and `pixel2Api24`, Play debug):

```bash
./gradlew :app:pixel2Api36PlayDebugAndroidTest :app:pixel2Api24PlayDebugAndroidTest \
  -Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect
```

Unit tests cover App Check gating, vault maintenance/conflict parsing, sync behavior, pill toasts, tactile feedback and the telemetry pipeline.

## CI and releases

The version is single-sourced in `appVersionName` in `app/build.gradle.kts`; `versionCode` is derived as `MAJOR * 10000 + MINOR * 100 + PATCH`, so every release must bump the version. `.github/scripts/resolve-version.sh` derives `RELEASE_TAG=v<version>` and the previous release tag. When `RELEASE_TAG` is set, the Gradle build fails at configuration time if it does not match `appVersionName` or if the derived `versionCode` is not greater than `PREVIOUS_TAG`.

- **`ci.yml`** — pull requests and pushes to branches other than `main`/`staging`: `ktlintCheck`, Android Lint for both debug flavors, and Play debug unit tests with Roborazzi verification. No device tests or release builds, so it stays fast.
- **`staging.yml`** (push to `staging`, the pre-release branch) — verifies format/lint/unit tests for both flavors, runs instrumented tests on API 36 and API 24 with cached emulator images, then builds:
  - the signed GitHub release APK **without** `.env` (no telemetry/Firebase) and DEX-scans it to fail if the Better Stack token or `com/google/firebase` classes leaked in;
  - the signed Play release AAB with `BETTER_STACK_*` written to `.env` from secrets.

  A version that already has a tag pointing at a different commit is rejected, so a staging push with an unbumped version fails. On success the Play AAB is uploaded to the Play `internal` track (`status: completed`) with its mapping file, and a GitHub release is created (or updated) as a **draft prerelease** with auto-generated notes and the GitHub APK attached.

- **`production.yml`** (push to `main`, after merging `staging`) — if the version's tag already exists from staging, the existing GitHub release is promoted with `--draft=false --prerelease=false --latest`; otherwise a draft release is created as a fallback. Play production promotion is manual in the Play Console for now.

Required repository secrets:

- `RELEASE_KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD` — Play upload keystore (base64) and its `upload` alias passwords.
- `GITHUB_KEYSTORE_BASE64`, `GITHUB_STORE_PASSWORD`, `GITHUB_KEY_PASSWORD` — GitHub APK keystore (base64) and its `github` alias passwords.
- `PLAY_SERVICE_ACCOUNT_JSON` — Google Play service account JSON with release permissions.
- `BETTER_STACK_HOST`, `BETTER_STACK_TOKEN` — written to `.env` only for the Play build; the GitHub build never sees them.

Workflow triggers set `contents: write` for `GITHUB_TOKEN` so staging/production can create and edit releases. Only CI creates `v*` tags; for direct-to-production Play uploads, a version must first have shipped through an earlier track.

## Security

- **Token storage**: GitHub tokens are encrypted with an AES-256-GCM key held in Android Keystore (`CryptoHelper`).
- **Token handling**: credentials reach Git through `GIT_CONFIG_KEY_*` / `GIT_CONFIG_VALUE_*` environment variables, never argv, and are stripped from captured stdout/stderr and logs.
- **App Check gate**: Firebase-backed GitHub sign-in is fail-closed behind Play Integrity attestation in the Play flavor's release builds; PAT sign-in remains completely independent of Firebase. The GitHub flavor compiles no Firebase code, so Firebase OAuth is unavailable and only PAT sign-in works.
- **Telemetry**: in the Play flavor, every captured string is scrubbed for GitHub tokens, authorization headers, embedded URL credentials, emails and storage paths before upload. The GitHub flavor's `TelemetrySecrets` compiles to empty strings and CI scans the APK DEX to confirm the token and Firebase classes are absent.
- **Signing isolation**: the GitHub APK is signed with its own `github` key, separate from the Play upload key.

## Contributing

Issues and pull requests are welcome. Before opening a pull request, run `just check`.

Keep a pull request focused on one change, and describe the behavior that changed rather than the files you touched. Commits follow the emoji-prefixed convention already used in the history (`✨` feature, `🍱` assets, `📝` docs, `🔧` config, …).

## License

CC BY-NC-ND 4.0. See [LICENSE](LICENSE).
