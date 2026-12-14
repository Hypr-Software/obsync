# Obsync — Android build shortcuts.
#
#   just fmt       format Kotlin sources with ktlint
#   just lint      ktlint style check + Android Lint (play and github debug)
#   just test      JVM unit tests + Roborazzi screenshot verification
#   just check     lint + tests (default)
#   just dev       build the debug APK (play flavor)
#   just github    build the signed, minified GitHub release APK
#   just play      build the signed, minified Play release AAB
#   just prod      build both release artifacts
#   just install   build the debug APK and install it on the connected device
#   just clean     remove Gradle build output
#
# Release signing uses the environment when every variable for a distribution
# is set (AI Studio / CI):
#   Play:   KEYSTORE_PATH, STORE_PASSWORD, KEY_PASSWORD
#   GitHub: GITHUB_KEYSTORE_PATH, GITHUB_STORE_PASSWORD, GITHUB_KEY_PASSWORD
# Otherwise a local key per distribution is generated once under .signing/
# (gitignored) and reused for every later build.

export JAVA_HOME    := env("JAVA_HOME", "/opt/homebrew/opt/openjdk@21")
export ANDROID_HOME := env("ANDROID_HOME", "/opt/homebrew/share/android-commandlinetools")

SIGNING_DIR     := ".signing"
PLAY_KEYSTORE   := SIGNING_DIR / "release.keystore"
PLAY_ENV        := SIGNING_DIR / "release.env"
GITHUB_KEYSTORE := SIGNING_DIR / "github.keystore"
GITHUB_ENV_FILE := SIGNING_DIR / "github.env"
DEV_APK         := "app/build/outputs/apk/play/debug/app-play-debug.apk"
GITHUB_APK      := "app/build/outputs/apk/github/release/app-github-release.apk"
PLAY_AAB        := "app/build/outputs/bundle/playRelease/app-play-release.aab"

default: check

# Format Kotlin sources with ktlint.
fmt:
    ./gradlew :app:ktlintFormat

# Check ktlint style and run Android Lint on both debug flavors.
lint:
    ./gradlew :app:ktlintCheck :app:lintPlayDebug :app:lintGithubDebug

# Run the JVM unit tests and verify Roborazzi screenshots.
test:
    ./gradlew :app:testPlayDebugUnitTest :app:testGithubDebugUnitTest -Proborazzi.test.verify=true

# Run ktlint, Android Lint and unit tests.
check:
    ./gradlew :app:ktlintCheck :app:lintPlayDebug :app:lintGithubDebug :app:testPlayDebugUnitTest :app:testGithubDebugUnitTest -Proborazzi.test.verify=true

# Build the play debug APK (dev).
dev:
    ./gradlew :app:assemblePlayDebug
    @echo "APK: {{DEV_APK}}"

# Build both signed, minified release artifacts.
prod: github play

# Build the signed, minified GitHub release APK (de-Googled, no telemetry).
github:
    #!/usr/bin/env bash
    set -euo pipefail
    if [ -z "${GITHUB_KEYSTORE_PATH:-}" ] || [ -z "${GITHUB_STORE_PASSWORD:-}" ] || [ -z "${GITHUB_KEY_PASSWORD:-}" ]; then
        if [ ! -f "{{GITHUB_KEYSTORE}}" ] || [ ! -f "{{GITHUB_ENV_FILE}}" ]; then
            mkdir -p "{{SIGNING_DIR}}"
            chmod 700 "{{SIGNING_DIR}}"
            umask 077
            password="$(openssl rand -hex 24)"
            "$JAVA_HOME/bin/keytool" -genkeypair -keystore "{{GITHUB_KEYSTORE}}" -alias github \
                -keyalg RSA -keysize 4096 -validity 10000 \
                -storepass "$password" -keypass "$password" \
                -dname "CN=Obsync GitHub" >/dev/null
            printf 'GITHUB_KEYSTORE_PATH="%s/%s"\nGITHUB_STORE_PASSWORD="%s"\nGITHUB_KEY_PASSWORD="%s"\n' \
                "$PWD" "{{GITHUB_KEYSTORE}}" "$password" "$password" > "{{GITHUB_ENV_FILE}}"
            echo "Generated GitHub signing key: {{GITHUB_KEYSTORE}}"
        fi
        set -a; source "{{GITHUB_ENV_FILE}}"; set +a
    fi
    ./gradlew :app:assembleGithubRelease
    echo "APK: {{GITHUB_APK}}"

# Build the signed, minified Play release AAB (full features).
play:
    #!/usr/bin/env bash
    set -euo pipefail
    if [ -z "${KEYSTORE_PATH:-}" ] || [ -z "${STORE_PASSWORD:-}" ] || [ -z "${KEY_PASSWORD:-}" ]; then
        if [ ! -f "{{PLAY_KEYSTORE}}" ] || [ ! -f "{{PLAY_ENV}}" ]; then
            mkdir -p "{{SIGNING_DIR}}"
            chmod 700 "{{SIGNING_DIR}}"
            umask 077
            password="$(openssl rand -hex 24)"
            "$JAVA_HOME/bin/keytool" -genkeypair -keystore "{{PLAY_KEYSTORE}}" -alias upload \
                -keyalg RSA -keysize 4096 -validity 10000 \
                -storepass "$password" -keypass "$password" \
                -dname "CN=Obsync" >/dev/null
            printf 'KEYSTORE_PATH="%s/%s"\nSTORE_PASSWORD="%s"\nKEY_PASSWORD="%s"\n' \
                "$PWD" "{{PLAY_KEYSTORE}}" "$password" "$password" > "{{PLAY_ENV}}"
            echo "Generated Play signing key: {{PLAY_KEYSTORE}}"
        fi
        set -a; source "{{PLAY_ENV}}"; set +a
    fi
    ./gradlew :app:bundlePlayRelease
    echo "AAB: {{PLAY_AAB}}"

# Build the debug APK and install it on the connected device.
install: dev
    "$ANDROID_HOME/platform-tools/adb" install -r "{{DEV_APK}}"

# Remove Gradle build output.
clean:
    ./gradlew clean
