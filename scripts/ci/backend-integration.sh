#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/common.sh
source "${SCRIPT_DIR}/common.sh"

ci_require_cmd docker

docker version
docker info
ddd_start=$(date +%s)
ci_mvn -B -U verify --no-transfer-progress
cd "$(ci_repo_root)"
python3 -B scripts/ddd/ddd_audit.py --profile integration --since "$ddd_start"
bash scripts/architecture/database-live.sh --docker
python3 -B scripts/ddd/mutation.py
