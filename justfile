# Obsync — Android build shortcuts.
#
#   just fmt      format Kotlin sources with ktlint
#   just lint     ktlint style check + Android Lint (debug variant)
#   just test     JVM unit tests
#   just check    lint + tests (default)
#   just dev      build the debug APK
#   just prod     build the signed, minified release APK
#   just install  build the debug APK and install it on the connected device
#   just clean    remove Gradle build output
#
# Prod signing uses KEYSTORE_PATH / STORE_PASSWORD / KEY_PASSWORD from the
# environment when all three are set (AI Studio / CI). Otherwise a local key is
# generated once under .signing/ (gitignored) and reused for every later build.

export JAVA_HOME    := env("JAVA_HOME", "/opt/homebrew/opt/openjdk@21")
export ANDROID_HOME := env("ANDROID_HOME", "/opt/homebrew/share/android-commandlinetools")

SIGNING_DIR := ".signing"
KEYSTORE    := SIGNING_DIR / "release.keystore"
KEY_ENV     := SIGNING_DIR / "release.env"
DEV_APK     := "app/build/outputs/apk/debug/app-debug.apk"
PROD_APK    := "app/build/outputs/apk/release/app-release.apk"

default: check

# Format Kotlin sources with ktlint.
fmt:
    ./gradlew :app:ktlintFormat

# Check ktlint style and run Android Lint on the debug variant.
lint:
    ./gradlew :app:ktlintCheck :app:lintDebug

# Run the JVM unit tests.
test:
    ./gradlew :app:testDebugUnitTest

# Run lint and unit tests.
check:
    ./gradlew :app:ktlintCheck :app:lintDebug :app:testDebugUnitTest

# Build the debug APK (dev).
dev:
    ./gradlew :app:assembleDebug
    @echo "APK: {{DEV_APK}}"

# Build the signed, minified release APK (prod).
prod:
    #!/usr/bin/env bash
    set -euo pipefail
    if [ -z "${KEYSTORE_PATH:-}" ] || [ -z "${STORE_PASSWORD:-}" ] || [ -z "${KEY_PASSWORD:-}" ]; then
        if [ ! -f "{{KEYSTORE}}" ] || [ ! -f "{{KEY_ENV}}" ]; then
            mkdir -p "{{SIGNING_DIR}}"
            chmod 700 "{{SIGNING_DIR}}"
            umask 077
            password="$(openssl rand -hex 24)"
            "$JAVA_HOME/bin/keytool" -genkeypair -keystore "{{KEYSTORE}}" -alias upload \
                -keyalg RSA -keysize 4096 -validity 10000 \
                -storepass "$password" -keypass "$password" \
                -dname "CN=Obsync" >/dev/null
            printf 'KEYSTORE_PATH="%s/%s"\nSTORE_PASSWORD="%s"\nKEY_PASSWORD="%s"\n' \
                "$PWD" "{{KEYSTORE}}" "$password" "$password" > "{{KEY_ENV}}"
            echo "Generated signing key: {{KEYSTORE}}"
        fi
        set -a; source "{{KEY_ENV}}"; set +a
    fi
    ./gradlew :app:assembleRelease
    echo "APK: {{PROD_APK}}"

# Build the debug APK and install it on the connected device.
install: dev
    "$ANDROID_HOME/platform-tools/adb" install -r "{{DEV_APK}}"

# Remove Gradle build output.
clean:
    ./gradlew clean
