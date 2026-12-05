#!/usr/bin/env bash
# Unit tests for scripts/ci/common.sh helpers. Run: bash scripts/ci/common.test.sh
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/common.sh
source "${SCRIPT_DIR}/common.sh"

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

assert_transient() {
  local log
  log="$(mktemp)"
  printf '%s\n' "$1" >"$log"
  if ! ci_mvn_log_is_transient_repo_error "$log"; then
    rm -f "$log"
    fail "expected transient repo error for: $1"
  fi
  rm -f "$log"
}

assert_not_transient() {
  local log
  log="$(mktemp)"
  printf '%s\n' "$1" >"$log"
  if ci_mvn_log_is_transient_repo_error "$log"; then
    rm -f "$log"
    fail "did not expect transient repo error for: $1"
  fi
  rm -f "$log"
}

assert_transient 'Could not transfer artifact org.apache.maven.surefire:surefire-junit-platform:pom:3.6.1 from/to central (https://repo.maven.apache.org/maven2): status code: 429, reason phrase: Too Many Requests (429)'
assert_transient 'Failed to read artifact descriptor: status code: 503'
assert_transient 'status code: 502'
assert_transient 'status code: 504 Gateway Timeout'
assert_not_transient 'Tests run: 12, Failures: 1, Errors: 0, Skipped: 0'
assert_not_transient 'Could not transfer artifact example:missing:pom:1.0 (absent): status code: 404'
assert_not_transient 'COMPILATION ERROR'
if ci_mvn_log_is_transient_repo_error /tmp/does-not-exist-ci-mvn-test; then
  fail "missing log file should not be transient"
fi

echo "scripts/ci/common.test.sh OK"
