#!/usr/bin/env bash
# Run ./gradlew with up to 3 attempts, retrying only when the log matches a
# transient network / registry failure (429s, timeouts, dropped connections).
# Real build, lint, or test failures fail immediately on the first attempt.
#
# Usage: .github/scripts/gradle-run.sh <gradle task...> [gradle options...]
set -uo pipefail

if [ "$#" -eq 0 ]; then
  echo "usage: $0 <gradle task...> [gradle options...]" >&2
  exit 2
fi

transient_pattern='(HTTP 429|Too Many Requests|rate limit|Read timed out|Connect timed out|SocketTimeoutException|Connection reset|Connection refused|UnknownHostException|Temporary failure in name resolution|No route to host|Network is unreachable|Could not resolve host|Could not GET|Could not HEAD|Could not transfer artifact|failed to download|502 Bad Gateway|503 Service Unavailable|504 Gateway Timeout|Remote host terminated the handshake)'

for attempt in 1 2 3; do
  log="${RUNNER_TEMP:-/tmp}/gradle-attempt-${attempt}.log"
  if ./gradlew "$@" 2>&1 | tee "$log"; then
    exit 0
  fi
  status="${PIPESTATUS[0]}"
  if ! grep -Eiq "$transient_pattern" "$log"; then
    echo "::error::Gradle failed with a non-transient error (exit $status); not retrying"
    exit "$status"
  fi
  if [ "$attempt" -lt 3 ]; then
    echo "::warning::Gradle attempt $attempt/3 failed with a transient error; retrying in 30s"
    sleep 30
  fi
done

echo "::error::Gradle failed after 3 attempts"
exit 1
