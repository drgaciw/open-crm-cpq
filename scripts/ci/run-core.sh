#!/usr/bin/env bash
# CI SSOT entrypoint — dispatches to stage scripts (Jenkins + manual GHA fallback).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/common.sh
source "${SCRIPT_DIR}/common.sh"

usage() {
  cat <<'EOF' >&2
Usage: bash scripts/ci/run-core.sh <stage>

Stages:
  toolchain            Verify java, mvn, node, docker, python + CI contract drift
  shared-libraries     Maven verify for backend/libs/*
  backend-unit         Fast Docker-free Maven unit profile (all backend modules)
  backend-integration  Full Maven verify (Testcontainers)
  cpq-beta-python      cpq_beta pytest (best-effort)
  frontend             Nx build, lint, targeted tests
  frontend-uat         Playwright CDK UX UAT against isolated Postgres/Redis + CRM + Gateway + UI
  security-audit       OWASP dependency-check 12.2.2 (failBuildOnCVSS=7; GHA blocking)
EOF
  exit 2
}

STAGE="${1:-}"
if [[ -z "${STAGE}" ]]; then
  usage
fi

case "${STAGE}" in
  toolchain) exec bash "${SCRIPT_DIR}/toolchain-check.sh" ;;
  shared-libraries) exec bash "${SCRIPT_DIR}/shared-libraries.sh" ;;
  backend-unit) exec bash "${SCRIPT_DIR}/backend-unit.sh" ;;
  backend-integration) exec bash "${SCRIPT_DIR}/backend-integration.sh" ;;
  cpq-beta-python) exec bash "${SCRIPT_DIR}/cpq-beta-python.sh" ;;
  frontend) exec bash "${SCRIPT_DIR}/frontend.sh" ;;
  frontend-uat) exec bash "${SCRIPT_DIR}/frontend-uat.sh" ;;
  security-audit) exec bash "${SCRIPT_DIR}/security-audit.sh" ;;
  *)
    echo "Unknown CI stage: ${STAGE}" >&2
    usage
    ;;
esac
