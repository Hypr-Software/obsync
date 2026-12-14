<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" height="112" alt="Obsync icon" />

# Obsync

**Obsidian Sync for Android. Fixed.**

Battery-conscious monochrome GitHub vault sync for Obsidian using native Git binaries and zero background polling.

[![License](https://img.shields.io/badge/license-GPL--2.0--only-lightgrey)](LICENSE)
[![Android](<https://img.shields.io/badge/Android-12%2B%20(API%2031)-3ddc84?logo=android&logoColor=white>)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7f52ff?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285f4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)

[![Gradle](https://img.shields.io/badge/Gradle-9.3.1-02303a?logo=gradle&logoColor=white)](https://gradle.org)
[![Room](https://img.shields.io/badge/Room-2.7.0-3ddc84?logo=android&logoColor=white)](https://developer.android.com/training/data-storage/room)
[![Git](https://img.shields.io/badge/Git-bundled%20arm64%20%2F%20x86__64-f05032?logo=git&logoColor=white)](https://git-scm.com)

</div>

## Feature Highlights

- **Native Git**: Bundles unmodified `git` binaries and shared libraries for `arm64-v8a` and `x86_64` in `app/src/main/jniLibs/` (16 KB ELF aligned for Android 15/16), executed as a subprocess with a bundled CA bundle.
- **Zero background polling**: An `AccessibilityService` detects when Obsidian opens or closes and triggers pull/push transitions without continuous background polling.
- **Conflict engine & snapshots**: Automatic safe merging, hunk-level conflict resolution, line-ending normalization, and local undo snapshots.
- **Vault maintenance**: `.gitignore` presets, custom ignore rules, sync history, GitHub session renewal, and an **About & Licenses** screen (version, GPL-2.0 notice, privacy disclosure, and open-source attributions).
- **Taptic Engine**: Haptics and lightweight Opus audio feedback cues.
- **Security & integrity**:
  - GitHub tokens encrypted at rest via Android Keystore AES-256-GCM and redacted from Git output and crash logs.
  - OAuth CSRF `state` persisted across process death with a 10-minute TTL.
  - Backend Cloud Function proxy (`functions/src/index.ts`) keeps GitHub OAuth secrets, GitHub App private keys, and Better Stack ingest credentials off the client, with `cors: false`, `redirectUri` allowlisting, rate limiting, and **Google Play Integrity** token verification.
  - `HttpLoggingInterceptor` is scoped to debug builds only.
- **Release optimizations**: R8 minification & resource shrinking, English-only `localeFilters`, lazy DI container startup, curated `baseline-prof.txt` with ProfileInstaller, dark cold-start splash theme, monochrome themed icon layer, and `SourceFile` renaming for Play Console crash deobfuscation.

## Configuration

Copy `.env.example` to `.env` (or configure the matching keys in CI / AI Studio Secrets):

| Variable | Purpose |
| --- | --- |
| `GITHUB_OAUTH_CLIENT_ID` | GitHub OAuth / App Client ID |
| `OAUTH_FUNCTION_BASE_URL` | Deployed Cloud Functions proxy base URL (`/exchange`, `/refresh`, `/feedbacks`, `/bugs-report`, `/telemetry`) |
| `PLAY_CLOUD_PROJECT_NUMBER` | Google Cloud project number linked to Play Integrity API |
| `PRIVACY_POLICY_URL` | Optional HTTPS URL opened from the in-app About & Licenses screen |
| `BETTER_STACK_HOST` / `BETTER_STACK_TOKEN` | Optional direct-ingest fallback only (prefer setting these as **Firebase Functions secrets** instead so no token ships in the APK) |

### Backend Cloud Function Secrets

```bash
firebase functions:secrets:set GITHUB_OAUTH_CLIENT_ID
firebase functions:secrets:set GITHUB_OAUTH_CLIENT_SECRET
firebase functions:secrets:set GITHUB_APP_ID
firebase functions:secrets:set GITHUB_APP_PRIVATE_KEY
firebase functions:secrets:set GITHUB_APP_INSTALLATION_ID
firebase functions:secrets:set GITHUB_ISSUES_REPO
firebase functions:secrets:set BETTER_STACK_HOST
firebase functions:secrets:set BETTER_STACK_TOKEN
firebase functions:secrets:set ENFORCE_PLAY_INTEGRITY   # set "true" once Play-signed build is live
npm --prefix functions install
firebase deploy --only functions
```

### App Links Verification

Host `/.well-known/assetlinks.json` at `https://gen-lang-client-0817493717.firebaseapp.com/.well-known/assetlinks.json` with package `com.hypr.obsync` and your **Play App Signing** SHA-256 fingerprint from Play Console (`Setup → App integrity`).

## Project Structure

```text
.
├── app/src/
│   ├── main/java/com/hypr/obsync/
│   │   ├── auth/         # GitHub OAuth manager (persisted CSRF state) & token provider
│   │   ├── data/         # GitHub API, feedback repository, Room DB + migrations, DataStore prefs
│   │   ├── engine/       # Conflict scanner & merge engine
│   │   ├── feedback/     # Haptics + sound cue engine
│   │   ├── git/          # Native Git binary manager & executor
│   │   ├── security/     # Play Integrity token helper & OkHttp interceptor
│   │   ├── service/      # Accessibility watcher & sync status pill overlay
│   │   ├── sync/         # Orchestrator, Obsidian watcher, scheduler
│   │   ├── telemetry/    # Crash reporter, PrivacyScrubber, Better Stack upload worker
│   │   └── ui/           # Jetpack Compose screens (Hero, Onboarding, EngineHub, Feedback, About)
│   ├── main/baseline-prof.txt
│   ├── main/jniLibs/     # Bundled arm64-v8a / x86_64 native Git libraries
│   ├── debug/            # Debug-only HttpLoggingInterceptor factory
│   ├── release/          # No-op logging factory for release builds
│   └── test/             # JUnit + Robolectric + Roborazzi tests
├── functions/src/index.ts # Hardened Cloud Function proxy (OAuth, feedback, telemetry, Play Integrity)
└── gradle/libs.versions.toml
```

## Development

- Debug build: `./gradlew :app:assembleDebug`
- Unit & Robolectric tests: `./gradlew :app:testDebugUnitTest`
- Release bundle (Play): `./gradlew :app:bundleRelease` (upload `.aab` so phones only download `arm64-v8a` native libraries)

## License

This project is licensed under the **GNU General Public License v2.0 (`GPL-2.0-only`)**. See [LICENSE](LICENSE).
Native bundled binaries (`git`, `curl`, `openssl`, `zlib`, `expat`, `libiconv`, `libcharset`, `pcre2`, `libssh2`, `nghttp2`, `nghttp3`, `ngtcp2`) remain under their respective open-source licenses.
