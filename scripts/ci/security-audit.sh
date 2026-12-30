#!/usr/bin/env bash
# Security scans. GHA Dependency Security Audit fails the job on a non-zero exit
# (no continue-on-error). Jenkins still wraps this stage in catchError(UNSTABLE).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/common.sh
source "${SCRIPT_DIR}/common.sh"

ROOT="$(ci_repo_root)"
AUDIT_FAILED=0

# Record a yarn-workspace skip so it is visible in the job log, the step
# summary, and the uploaded report artifact. Never label this "critical".
record_not_audited() {
  local dir="$1"
  local line="NOT AUDITED: ${dir} (yarn, no package-lock)"
  echo "${line}"
  if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
    echo "${line}" >> "${GITHUB_STEP_SUMMARY}"
  fi
  # Matches the ci.yml artifact glob backend/target/dependency-check-report.*
  mkdir -p "${ROOT}/backend/target"
  echo "${line}" >> "${ROOT}/backend/target/dependency-check-report.summary.txt"
}

# Currently a single tree; keep the directory in a variable so a future
# loop can reuse the same NOT AUDITED line.
NPM_AUDIT_DIRS=(cpq_beta)
for dir in "${NPM_AUDIT_DIRS[@]}"; do
  if [[ -f "${ROOT}/${dir}/package-lock.json" ]]; then
    # Subshell isolates cd. The parent records the exit so AUDIT_FAILED survives.
    if ! (
      cd "${ROOT}/${dir}"
      npm audit --audit-level=critical
    ); then
      echo "npm audit found critical issues in ${dir} — review output"
      AUDIT_FAILED=1
    fi
  elif [[ -f "${ROOT}/${dir}/package.json" ]]; then
    # yarn workspace (yarn.lock only). npm audit requires a package-lock and
    # used to fail with ENOLOCK, which is not a vulnerability finding.
    record_not_audited "${dir}"
  else
    echo "No ${dir}/package.json found — skipping npm audit"
  fi
done

# Fully-qualified pin matches GHA nightly (DRG-673). No -DfailBuildOnCVSS override —
# threshold comes from backend/pom.xml property dependency-check.failBuildOnCVSS.
# Parent shell records the exit so a CVSS >= 7 finding or scanner error fails the job.
#
# dependency-check:check is a plugin goal, not a lifecycle phase, so Maven does
# not build sibling modules first. GHA scopes the audit job to an empty
# $RUNNER_TEMP/m2, and package alone leaves SNAPSHOT jars only under target/.
# The first module that depends on a reactor artifact (security -> common)
# then fails with "Could not find artifact com.opencrm:common:jar:1.0.0-SNAPSHOT".
# Install the reactor first so those SNAPSHOT jars resolve. Skip tests: this
# stage is a vulnerability scan, not a verify. jacoco.skip avoids a coverage
# gate on an install that never ran tests.
if ! ci_mvn -B -DskipTests -Djacoco.skip=true install --no-transfer-progress; then
  echo "OWASP audit could not install backend reactor artifacts"
  AUDIT_FAILED=1
elif ! ci_mvn -B org.owasp:dependency-check-maven:12.2.2:check --no-transfer-progress; then
  echo "OWASP check complete with findings or scanner issue"
  AUDIT_FAILED=1
fi

exit "${AUDIT_FAILED}"
