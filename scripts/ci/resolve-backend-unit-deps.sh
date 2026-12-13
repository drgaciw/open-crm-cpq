#!/usr/bin/env bash
# Download the artifacts Backend Unit resolves, without running tests.
#
# Backend Unit runs `ci_mvn -B -U verify -Punit-tests`. -DskipTests still
# compiles tests and resolves test-scoped dependencies and the plugins on
# that lifecycle. Surefire downloads surefire-junit-platform only when tests
# run; scripts/ci/warm-surefire-provider.sh fetches that provider first.
# Do not set maven.repo.local: the cache path is ~/.m2/repository.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/common.sh
source "${SCRIPT_DIR}/common.sh"

if [[ "${MAVEN_OPTS:-}" == *maven.repo.local=* ]]; then
  echo "resolve-backend-unit-deps: MAVEN_OPTS sets maven.repo.local; this script fills ${HOME}/.m2/repository" >&2
  exit 1
fi

ci_mvn -B -U verify -Punit-tests -DskipTests --no-transfer-progress
