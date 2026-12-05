#!/usr/bin/env bash
# Shared helpers for CI stage scripts (Jenkins + manual GHA fallback).
set -euo pipefail

ci_repo_root() {
  local dir
  dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
  printf '%s\n' "$dir"
}

ci_require_cmd() {
  local name="$1"
  if ! command -v "$name" >/dev/null 2>&1; then
    echo "Required command not found: $name" >&2
    exit 1
  fi
}

ci_backend_dir() {
  printf '%s/backend\n' "$(ci_repo_root)"
}

ci_frontend_dir() {
  printf '%s/frontend\n' "$(ci_repo_root)"
}

ci_cpq_beta_dir() {
  printf '%s/cpq_beta\n' "$(ci_repo_root)"
}

export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-test}"

# True when a Maven log is a repository HTTP blip (Maven Central 429/5xx), not a
# compile or Surefire failure. Used by ci_mvn so GHA/Jenkins retry the same
# command instead of failing the PR gate.
ci_mvn_log_is_transient_repo_error() {
  local log="${1:-}"
  [[ -n "$log" && -f "$log" ]] || return 1
  grep -Eq 'status code: 429|Too Many Requests \(429\)|status code: 50[234]' "$log"
}

# Prefer system Maven on CI; fall back to backend wrapper for dev machines.
# Retries the whole invocation when Central returns 429/502/503/504. Override
# with CI_MVN_TRANSIENT_RETRIES=1 to disable extra attempts.
ci_mvn() {
  local backend
  backend="$(ci_backend_dir)"
  local -a mvn_bin
  if command -v mvn >/dev/null 2>&1; then
    mvn_bin=(mvn)
  elif [[ -x "$backend/mvnw" ]]; then
    mvn_bin=("./mvnw")
  else
    echo "Maven not found and $backend/mvnw is missing" >&2
    exit 1
  fi

  local -a mvn_args=("$@")
  local attempt=1
  local max_attempts="${CI_MVN_TRANSIENT_RETRIES:-4}"
  local delay="${CI_MVN_TRANSIENT_RETRY_DELAY_SEC:-20}"
  local log status
  local errexit_was_on=0
  case $- in *e*) errexit_was_on=1 ;; esac

  while true; do
    log="$(mktemp)"
    set +e
    (cd "$backend" && "${mvn_bin[@]}" "${mvn_args[@]}") 2>&1 | tee "$log"
    status=${PIPESTATUS[0]}
    if [[ "$errexit_was_on" -eq 1 ]]; then
      set -e
    fi
    if [[ "$status" -eq 0 ]]; then
      rm -f "$log"
      return 0
    fi
    if [[ "$attempt" -lt "$max_attempts" ]] && ci_mvn_log_is_transient_repo_error "$log"; then
      echo "ci_mvn: Maven repository returned a transient HTTP error (attempt ${attempt}/${max_attempts}); retrying in ${delay}s" >&2
      rm -f "$log"
      sleep "$delay"
      attempt=$((attempt + 1))
      delay=$((delay * 2))
      continue
    fi
    rm -f "$log"
    return "$status"
  done
}
