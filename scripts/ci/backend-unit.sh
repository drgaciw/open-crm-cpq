#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/common.sh
source "${SCRIPT_DIR}/common.sh"

# Fast Docker-free unit path for the whole backend reactor: every lib and service, with
# integration- and docker-tagged tests excluded by -Punit-tests. Before 2026-09-22 this built
# only crm-service + gateway-service, so the other modules' unit tests ran only in the
# Docker integration stage.
#
# Docker-free is enforced, not assumed: a unit test that reaches a Testcontainers class
# (for example through a static helper on an integration base class) silently starts
# containers wherever Docker happens to be available. The stage fails if that happens.
bash "${SCRIPT_DIR}/common.test.sh"
bash "${SCRIPT_DIR}/warm-surefire-provider.test.sh"

cd "$(ci_repo_root)"
python3 -B -m unittest discover -s scripts/architecture -p '*test*.py'
python3 -B scripts/architecture/database-test.py
python3 -B scripts/architecture/architecture.py
python3 -B scripts/architecture/http_inventory.py
python3 -B scripts/architecture/database.py
python3 -B -m unittest discover -s scripts/ddd
python3 -B scripts/ddd/ddd_audit.py

LOG_DIR="$(ci_repo_root)/ci-reports"
mkdir -p "${LOG_DIR}"
LOG_FILE="${LOG_DIR}/backend-unit.log"

ddd_start=$(date +%s)
ci_mvn -B -U verify -Punit-tests --no-transfer-progress 2>&1 | tee "${LOG_FILE}"
python3 -B scripts/architecture/architecture.py --packaged
python3 -B scripts/ddd/ddd_audit.py --profile unit --since "$ddd_start"

if grep -q "Creating container for image" "${LOG_FILE}"; then
  echo "backend-unit must be Docker-free, but Testcontainers started containers:" >&2
  grep -n "Creating container for image" "${LOG_FILE}" >&2
  echo "Tag the test @Tag(\"integration\") or move the helper off the Testcontainers base class." >&2
  exit 1
fi
