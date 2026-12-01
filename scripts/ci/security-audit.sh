#!/usr/bin/env bash
# Security scans. GHA Dependency Security Audit fails the job on a non-zero exit
# (no continue-on-error). Jenkins still wraps this stage in catchError(UNSTABLE).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/common.sh
source "${SCRIPT_DIR}/common.sh"

ROOT="$(ci_repo_root)"
AUDIT_FAILED=0

if [[ -f "${ROOT}/cpq_beta/package-lock.json" ]]; then
  (
    cd "${ROOT}/cpq_beta"
    npm audit --audit-level=critical \
      || { echo "npm audit found critical issues — review output"; AUDIT_FAILED=1; }
  )
elif [[ -f "${ROOT}/cpq_beta/package.json" ]]; then
  # cpq_beta is a yarn workspace (yarn.lock only). npm audit requires a package-lock
  # and was failing every CI run with ENOLOCK, which is not a vulnerability finding.
  echo "Skipping npm audit in cpq_beta: no package-lock.json (yarn.lock workspace)"
else
  echo "No cpq_beta/package.json found — skipping npm audit"
fi

(
  # Fully-qualified pin matches GHA nightly (DRG-673). No -DfailBuildOnCVSS override —
  # threshold comes from backend/pom.xml property dependency-check.failBuildOnCVSS.
  ci_mvn -B org.owasp:dependency-check-maven:12.2.2:check --no-transfer-progress \
    || { echo "OWASP check complete with findings or scanner issue"; AUDIT_FAILED=1; }
)

exit "${AUDIT_FAILED}"
