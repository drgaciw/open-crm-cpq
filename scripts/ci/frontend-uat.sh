#!/usr/bin/env bash
# CI SSOT stage: frontend-uat
# Boot a disposable CRM and CPQ stack. Ports are independent of developer defaults.
# Docker is the CI default. UAT_NATIVE=1 uses initdb, pg_ctl, psql and redis-server on PATH.
# Set UAT_DRY_RUN=1 to print resolved port/env wiring and exit 0 without booting.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/common.sh
source "${SCRIPT_DIR}/common.sh"

REPO_ROOT="$(ci_repo_root)"
BACKEND_DIR="$(ci_backend_dir)"
FRONTEND_DIR="$(ci_frontend_dir)"

UAT_UI_PORT="${UAT_UI_PORT:-14230}"
GATEWAY_PORT="${GATEWAY_PORT:-18080}"
CRM_PORT="${CRM_PORT:-18081}"
PG_PORT="${PG_PORT:-15435}"
REDIS_PORT="${REDIS_PORT:-16383}"

UAT_BASE_URL="${UAT_BASE_URL:-http://127.0.0.1:${UAT_UI_PORT}}"
CRM_SERVICE_URI="${CRM_SERVICE_URI:-http://127.0.0.1:${CRM_PORT}}"
CORS_ALLOWED_ORIGINS="${CORS_ALLOWED_ORIGINS:-http://localhost:${UAT_UI_PORT},http://127.0.0.1:${UAT_UI_PORT}}"
FRONTEND_URL="${FRONTEND_URL:-http://127.0.0.1:${UAT_UI_PORT}}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${PG_PORT}"
DB_NAME="${DB_NAME:-opencrm}"
DB_USERNAME="${DB_USERNAME:-postgres}"
DB_PASSWORD="${DB_PASSWORD:-postgres}"
SPRING_DATASOURCE_URL="jdbc:postgresql://${DB_HOST}:${DB_PORT}/${DB_NAME}?currentSchema=crm"
UAT_ARTIFACT_DIR="${UAT_ARTIFACT_DIR:-${REPO_ROOT}/ci-reports/frontend-uat}"
UAT_RUN_ID="${UAT_RUN_ID:-$$-$(date +%s)}"
COMPOSE_PROJECT="opencrm-uat-${UAT_RUN_ID}"

TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/opencrm-frontend-uat.XXXXXX")"
COMPOSE_FILE="${TMP_DIR}/docker-compose.uat.yml"
PROXY_FILE="${TMP_DIR}/proxy.conf.json"
GATEWAY_CFG_FILE="${TMP_DIR}/gateway-uat.yml"

SERVICES=(gateway-service crm-service pricing-service product-service quote-service approval-routing
          document-generation contract-asset-management configuration-engine pricebook-service)
PORTS=("$GATEWAY_PORT" "$CRM_PORT")
for n in {2..9}; do PORTS+=("$((GATEWAY_PORT+n))"); done
PIDS=()
UI_PID=""
COMPOSE_UP=0
NATIVE_PG=0
NATIVE_REDIS=""

cat >"${PROXY_FILE}" <<EOF
{
  "/api": {
    "target": "http://127.0.0.1:${GATEWAY_PORT}",
    "secure": false,
    "changeOrigin": true,
    "logLevel": "warn"
  },
  "/oauth2": {
    "target": "http://127.0.0.1:${GATEWAY_PORT}",
    "secure": false,
    "changeOrigin": false,
    "logLevel": "warn"
  },
  "/login/oauth2": {
    "target": "http://127.0.0.1:${GATEWAY_PORT}",
    "secure": false,
    "changeOrigin": false,
    "logLevel": "warn"
  },
  "/logout": {
    "target": "http://127.0.0.1:${GATEWAY_PORT}",
    "secure": false,
    "changeOrigin": false,
    "logLevel": "warn"
  }
}
EOF

if [[ "${UAT_DRY_RUN:-0}" == "1" ]]; then
  echo "UAT_UI_PORT=${UAT_UI_PORT}"
  echo "GATEWAY_PORT=${GATEWAY_PORT}"
  echo "CRM_PORT=${CRM_PORT}"
  echo "PG_PORT=${PG_PORT}"
  echo "REDIS_PORT=${REDIS_PORT}"
  echo "UAT_BASE_URL=${UAT_BASE_URL}"
  echo "CRM_SERVICE_URI=${CRM_SERVICE_URI}"
  echo "CORS_ALLOWED_ORIGINS=${CORS_ALLOWED_ORIGINS}"
  echo "FRONTEND_URL=${FRONTEND_URL}"
  echo "DB_HOST=${DB_HOST}"
  echo "DB_PORT=${DB_PORT}"
  echo "SPRING_DATASOURCE_URL=${SPRING_DATASOURCE_URL}"
  echo "SERVICE_PORTS=${PORTS[*]}"
  echo "COMPOSE_PROJECT=${COMPOSE_PROJECT}"
  echo "PROXY_CONFIG_JSON=$(tr -d '\n' <"${PROXY_FILE}")"
  rm -rf "${TMP_DIR}"
  exit 0
fi

kill_tree() {
  local pid="$1"
  if [[ -z "${pid}" ]] || ! kill -0 "${pid}" 2>/dev/null; then
    return 0
  fi
  local children
  children="$(pgrep -P "${pid}" 2>/dev/null || true)"
  for child in ${children}; do
    kill_tree "${child}"
  done
  kill -TERM "${pid}" 2>/dev/null || true
}

wait_dead() {
  local pid="$1"
  if [[ -z "${pid}" ]]; then
    return 0
  fi
  for _ in $(seq 1 20); do
    if ! kill -0 "${pid}" 2>/dev/null; then
      return 0
    fi
    sleep 0.25
  done
  local children
  children="$(pgrep -P "${pid}" 2>/dev/null || true)"
  for child in ${children}; do
    kill -KILL "${child}" 2>/dev/null || true
  done
  kill -KILL "${pid}" 2>/dev/null || true
}

cleanup() {
  local exit_code=$?
  set +e
  echo "=== frontend-uat: tearing down isolated stack (${COMPOSE_PROJECT}) ==="
  for pid in "$UI_PID" "${PIDS[@]}" "$NATIVE_REDIS"; do kill_tree "$pid"; done
  for pid in "$UI_PID" "${PIDS[@]}" "$NATIVE_REDIS"; do wait_dead "$pid"; done
  if (( NATIVE_PG )); then pg_ctl -D "$TMP_DIR/db" -m fast stop; fi
  if [[ "${COMPOSE_UP}" == "1" ]]; then
    docker compose -p "${COMPOSE_PROJECT}" -f "${COMPOSE_FILE}" down -v --remove-orphans >/dev/null 2>&1 || true
  fi
  rm -rf "${TMP_DIR}"
  exit "${exit_code}"
}
trap cleanup EXIT INT TERM

wait_http() {
  local name="$1"
  local url="$2"
  local max_wait="${3:-120}"
  local log_file="${4:-}"
  local pid="${5:-}"
  local elapsed=0
  while (( elapsed < max_wait )); do
    if curl -fsS --max-time 3 "${url}" >/dev/null 2>&1; then
      echo "=== frontend-uat: ${name} ready (${url}) after ${elapsed}s ==="
      return 0
    fi
    if [[ -n "${pid}" ]] && ! kill -0 "${pid}" 2>/dev/null; then
      echo "ERROR: ${name} (pid ${pid}) exited before becoming ready at ${url}" >&2
      if [[ -n "${log_file}" && -f "${log_file}" ]]; then
        echo "--- tail ${log_file} ---" >&2
        tail -n 60 "${log_file}" >&2 || true
      fi
      return 1
    fi
    sleep 2
    elapsed=$((elapsed + 2))
  done
  echo "ERROR: ${name} did not become ready at ${url} within ${max_wait}s" >&2
  if [[ -n "${log_file}" && -f "${log_file}" ]]; then
    echo "--- tail ${log_file} ---" >&2
    tail -n 60 "${log_file}" >&2 || true
  fi
  return 1
}

# Ensure Java 25 (Temurin) is selected when available (Cursor Cloud + local mise).
if ! java -version 2>&1 | grep -q '"25\.'; then
  for candidate in \
    "/usr/lib/jvm/temurin-25-jdk-amd64" \
    "${HOME}/.local/share/mise/installs/java/25"; do
    if [[ -x "${candidate}/bin/java" ]]; then
      export JAVA_HOME="${candidate}"
      export PATH="${JAVA_HOME}/bin:${PATH}"
      break
    fi
  done
fi

ci_require_cmd java
ci_require_cmd node
ci_require_cmd npm
if [[ ${UAT_NATIVE:-0} != 1 ]]; then ci_require_cmd docker; fi
ci_require_cmd curl

mkdir -p "${UAT_ARTIFACT_DIR}"

# Never redirect the synthetic writes to a different running stack.
[[ "$DB_HOST" = 127.0.0.1 && "$CRM_SERVICE_URI" = "http://127.0.0.1:$CRM_PORT" ]]
[[ "$UAT_BASE_URL" = "http://127.0.0.1:$UAT_UI_PORT" ]]
node - "$UAT_UI_PORT" "$PG_PORT" "$REDIS_PORT" "${PORTS[@]}" <<'JS'
const { createServer } = require('node:net');
const ports = process.argv.slice(2).map(Number);
if (new Set(ports).size !== ports.length) throw Error('UAT ports overlap');
for (const port of ports) createServer().listen(port, '127.0.0.1', function () { this.close(); });
JS
if [[ "${UAT_SKIP_BACKEND_BUILD:-0}" != 1 ]]; then
  modules=$(printf 'services/%s,' "${SERVICES[@]}")
  ci_mvn -B -DskipTests -Djacoco.skip=true install -pl "${modules%,}" -am
fi
if [[ ! -d "$FRONTEND_DIR/node_modules" ]]; then
  (cd "$FRONTEND_DIR" && npm ci --legacy-peer-deps)
fi

cat >"${COMPOSE_FILE}" <<EOF
services:
  postgres:
    image: postgres:16-alpine
    environment:
      POSTGRES_USER: ${DB_USERNAME}
      POSTGRES_PASSWORD: ${DB_PASSWORD}
      POSTGRES_DB: ${DB_NAME}
    ports:
      - "127.0.0.1:${PG_PORT}:5432"
    volumes:
      - "${BACKEND_DIR}/scripts/init-db.sql:/docker-entrypoint-initdb.d/init-db.sql:ro"
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U ${DB_USERNAME} -d ${DB_NAME}"]
      interval: 2s
      timeout: 3s
      retries: 30

  redis:
    image: redis:7-alpine
    ports:
      - "127.0.0.1:${REDIS_PORT}:6379"
    healthcheck:
      test: ["CMD", "redis-cli", "ping"]
      interval: 2s
      timeout: 3s
      retries: 30
EOF

export DB_HOST DB_PORT DB_NAME DB_USERNAME DB_PASSWORD REDIS_PORT PG_PORT
export UAT_ARTIFACT_DIR UAT_BASE_URL CORS_ALLOWED_ORIGINS FRONTEND_URL
export UAT_ISOLATED=1 REDIS_HOST=127.0.0.1 KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:1
if [[ ${UAT_NATIVE:-0} = 1 ]]; then
  initdb -D "$TMP_DIR/db" -U "$DB_USERNAME" --auth=trust >/dev/null
  pg_ctl -D "$TMP_DIR/db" -l "$TMP_DIR/postgres.log" -o "-k $TMP_DIR -p $PG_PORT -h 127.0.0.1 -c max_connections=200" start
  NATIVE_PG=1
  createdb -h "$DB_HOST" -p "$PG_PORT" -U "$DB_USERNAME" "$DB_NAME"
  psql -X -v ON_ERROR_STOP=1 -h "$DB_HOST" -p "$PG_PORT" -U "$DB_USERNAME" -d "$DB_NAME" -f "$BACKEND_DIR/scripts/init-db.sql"
  redis-server --port "$REDIS_PORT" --bind 127.0.0.1 --dir "$TMP_DIR" >"$TMP_DIR/redis.log" 2>&1 &
  NATIVE_REDIS=$!
else
  COMPOSE_UP=1
  docker compose -p "$COMPOSE_PROJECT" -f "$COMPOSE_FILE" up -d --wait
  UAT_PG_CONTAINER=$(docker compose -p "$COMPOSE_PROJECT" -f "$COMPOSE_FILE" ps -q postgres)
  export UAT_PG_CONTAINER
fi

# Preserve all ordered predicates, denials, aliases, rewrites and filters in the real dev profile.
(cd "$FRONTEND_DIR" && node --input-type=module - "$GATEWAY_CFG_FILE" "${PORTS[@]}" <<'JS'
import { readFileSync, writeFileSync } from 'node:fs';
import { parseAllDocuments, stringify } from 'yaml';
const source = readFileSync('../backend/services/gateway-service/src/main/resources/application.yml', 'utf8');
const dev = parseAllDocuments(source).map(d => d.toJS()).find(d => d.spring?.config?.activate?.['on-profile'] === 'dev');
const routes = dev.spring.cloud.gateway.server.webflux.routes;
for (const route of routes) {
  const m = route.uri.match(/^http:\/\/localhost:808(\d)$/);
  if (m) route.uri = 'http://127.0.0.1:' + process.argv[3 + Number(m[1])];
}
writeFileSync(process.argv[2], stringify({ spring: { cloud: { gateway: { server: { webflux: { routes } } } } } }));
JS
)
export PRODUCT_SERVICE_URL="http://127.0.0.1:${PORTS[3]}" PRICING_SERVICE_URL="http://127.0.0.1:${PORTS[2]}"
export QUOTE_SERVICE_URL="http://127.0.0.1:${PORTS[4]}" APPROVAL_ROUTING_SERVICE_URL="http://127.0.0.1:${PORTS[5]}"
export CONTRACT_ASSET_MANAGEMENT_URL="http://127.0.0.1:${PORTS[7]}" CONFIGURATION_ENGINE_URL="http://127.0.0.1:${PORTS[8]}"
export PRICEBOOK_SERVICE_URL="http://127.0.0.1:${PORTS[9]}"

ready() {
  local service="${SERVICES[$1]}"
  wait_http "$service" "http://127.0.0.1:${PORTS[$1]}/actuator/health" 180 "$UAT_ARTIFACT_DIR/$service.log" "${PIDS[$1]}"
}
for i in "${!SERVICES[@]}"; do
  # Only pricing migrates the shared tables. Pricebook validates against them.
  if (( i == 9 )); then ready 2; fi
  service="${SERVICES[$i]}"
  args=()
  if (( i == 0 )); then args+=("--spring.config.additional-location=file:$GATEWAY_CFG_FILE"); fi
  java -XX:ActiveProcessorCount=2 -Xmx384m -jar "$BACKEND_DIR/services/$service/target/$service-1.0.0-SNAPSHOT.jar" \
    --spring.profiles.active=dev --server.address=127.0.0.1 --server.port="${PORTS[$i]}" \
    --spring.data.redis.host=127.0.0.1 --spring.data.redis.port="$REDIS_PORT" \
    --spring.kafka.listener.auto-startup=false --services.contract-asset-management.url="$CONTRACT_ASSET_MANAGEMENT_URL" \
    --opencrm.services.pricebook.url="$PRICEBOOK_SERVICE_URL" "${args[@]}" \
    >"$UAT_ARTIFACT_DIR/$service.log" 2>&1 </dev/null &
  PIDS+=("$!")
done
for i in "${!SERVICES[@]}"; do ready "$i"; done

probe_ports=()
for i in "${!SERVICES[@]}"; do probe_ports+=("${SERVICES[$i]}=${PORTS[$i]}"); done
python3 -B "$REPO_ROOT/scripts/architecture/readiness.py" "${probe_ports[@]}"

echo "=== frontend-uat: starting Angular dev server on :${UAT_UI_PORT} ==="
mkdir -p "${TMP_DIR}/nx-cache/terminalOutputs" "${TMP_DIR}/nx-data"
(
  cd "${FRONTEND_DIR}"
  exec env \
    NX_DAEMON=false \
    NX_CACHE_DIRECTORY="${TMP_DIR}/nx-cache" \
    NX_WORKSPACE_DATA_DIRECTORY="${TMP_DIR}/nx-data" \
    npx nx serve crm \
      --host=127.0.0.1 \
      --port="${UAT_UI_PORT}" \
      --proxyConfig="${PROXY_FILE}" \
      --skip-nx-cache
) >"${UAT_ARTIFACT_DIR}/nx-serve.log" 2>&1 </dev/null &
UI_PID=$!

wait_http "Angular UI" "${UAT_BASE_URL}" 180 "${UAT_ARTIFACT_DIR}/nx-serve.log" "${UI_PID}"
wait_http "UI /api/v1/csrf proxy" "${UAT_BASE_URL}/api/v1/csrf" 60 "${UAT_ARTIFACT_DIR}/gateway-service.log" "${PIDS[0]}"

echo "=== frontend-uat: running Playwright CDK UX UAT against ${UAT_BASE_URL} ==="
(
  cd "${FRONTEND_DIR}"
  node e2e/uat-cdk-ux.mjs
  # The dev runner returns 2 only when strict mode found blocked workflows without failures.
  node e2e/uat-contracts.mjs || [[ $? == 2 ]]
)
# Release the JVMs before the authenticated run. Keep this job's isolated database and Redis.
for pid in "$UI_PID" "${PIDS[@]}"; do kill_tree "$pid"; done
for pid in "$UI_PID" "${PIDS[@]}"; do wait_dead "$pid"; done
PIDS=()
UI_PID=""
(
  cd "$FRONTEND_DIR"
  bash e2e/uat-auth.sh
  node e2e/uat/completion.mjs
)
