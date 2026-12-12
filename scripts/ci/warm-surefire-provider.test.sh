#!/usr/bin/env bash
# Offline tests for scripts/ci/warm-surefire-provider.sh. Run:
#   bash scripts/ci/warm-surefire-provider.test.sh
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/warm-surefire-provider.sh
source "${SCRIPT_DIR}/warm-surefire-provider.sh"

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

assert_eq() {
  local got="$1"
  local want="$2"
  if [[ "$got" != "$want" ]]; then
    fail "expected '${want}', got '${got}'"
  fi
}

write_pom() {
  local path="$1"
  local body="$2"
  mkdir -p "$(dirname "$path")"
  cat >"$path" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
${body}
</project>
EOF
}

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

write_pom "${TMP}/project/pom.xml" '
  <parent>
    <groupId>com.example</groupId>
    <artifactId>starter-parent</artifactId>
    <version>4.2.0</version>
  </parent>
'
write_pom "${TMP}/m2/com/example/starter-parent/4.2.0/starter-parent-4.2.0.pom" '
  <parent>
    <groupId>com.example</groupId>
    <artifactId>dependencies</artifactId>
    <version>4.2.0</version>
  </parent>
'
write_pom "${TMP}/m2/com/example/dependencies/4.2.0/dependencies-4.2.0.pom" '
  <properties>
    <maven-surefire-plugin.version>9.9.9</maven-surefire-plugin.version>
  </properties>
'

assert_eq "$(ci_resolve_surefire_plugin_version "${TMP}/project/pom.xml" "${TMP}/m2")" "9.9.9"
assert_eq "$(ci_read_surefire_plugin_version "${TMP}/project/pom.xml" "${TMP}/m2")" "9.9.9"

write_pom "${TMP}/direct/pom.xml" '
  <properties>
    <maven-surefire-plugin.version>1.2.3-M1</maven-surefire-plugin.version>
  </properties>
'
assert_eq "$(ci_resolve_surefire_plugin_version "${TMP}/direct/pom.xml" "${TMP}/m2")" "1.2.3-M1"

set +e
got="$(ci_read_surefire_plugin_version "${TMP}/project/pom.xml" "${TMP}/missing")"
status=$?
set -e
if [[ "$status" -ne 2 || -n "$got" ]]; then
  fail "missing parent POM should exit 2 with an empty version, got status ${status} version '${got}'"
fi

if ci_assert_surefire_version "3.6.1" && ci_assert_surefire_version "1.2.3-M1"; then
  :
else
  fail "literal versions should pass"
fi
if ci_assert_surefire_version "\${maven-surefire-plugin.version}" || ci_assert_surefire_version "" || ci_assert_surefire_version "not-a-version"; then
  fail "unresolved versions should fail"
fi

if grep -q 'surefire-junit-platform:[0-9]' "${SCRIPT_DIR}/warm-surefire-provider.sh"; then
  fail "provider version must be read from the POM, not hardcoded"
fi

echo "scripts/ci/warm-surefire-provider.test.sh OK"
