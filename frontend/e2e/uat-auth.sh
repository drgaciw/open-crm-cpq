#!/usr/bin/env bash
# Authenticated follow-up for UAT-04, UAT-10 and UAT-14. Disposable CI database only.
set -euo pipefail
[[ ${UAT_ISOLATED:-} == 1 ]] || { echo "UAT_ISOLATED=1 required" >&2; exit 1; }
cd "$(dirname "$0")/.."
backend="$(cd ../backend && pwd)"
# Fail before any startup if another checkout already owns one of these ports.
node --input-type=module <<'JS'
import {createServer} from 'node:net';
import {once} from 'node:events';
for (const port of [14231,28080,28082,28083,28084,28085,28087,28088,28089,28099]) {
  const server = createServer().listen(port, '127.0.0.1');
  await once(server, 'listening');
  server.close();
}
JS
work=$(mktemp -d)
export DB_HOST=127.0.0.1 DB_PORT="${PG_PORT:?}" DB_NAME="uatauth_${BASHPID}"
export DB_USERNAME="${DB_USERNAME:-postgres}" DB_PASSWORD="${DB_PASSWORD:-postgres}"
export REDIS_HOST=127.0.0.1 REDIS_PORT="${REDIS_PORT:?}" KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:28098
export UAT_ARTIFACT_DIR="${UAT_ARTIFACT_DIR:-$PWD/.ci-tmp}"
export UAT_BASE_URL=http://127.0.0.1:14231
export CORS_ALLOWED_ORIGINS="$UAT_BASE_URL" FRONTEND_URL="$UAT_BASE_URL"
export TEST_TLS="$work" TEST_TENANT=00000000-0000-4000-8000-000000000001
export TEST_ISSUER="https://127.0.0.1:28099/$TEST_TENANT/v2.0"
export TEST_SECRET TEST_PIN
TEST_SECRET="$(openssl rand -hex 32)"
unset AZURE_CLIENT_ID AZURE_AUTHORITY_HOST AZURE_FEDERATED_TOKEN_FILE AZURE_TENANT_ID
pids=()
created=0
sql(){
  local db=$1; shift
  if [[ -n "${UAT_PG_CONTAINER:-}" ]]; then
    docker exec -i "$UAT_PG_CONTAINER" psql -X -v ON_ERROR_STOP=1 -U "$DB_USERNAME" -d "$db" "$@"
  else
    PGPASSWORD="$DB_PASSWORD" psql -X -v ON_ERROR_STOP=1 -U "$DB_USERNAME" -h "$DB_HOST" -p "$DB_PORT" -d "$db" "$@"
  fi
}
cleanup(){
  set +e
  for pid in "${pids[@]}"; do kill -TERM -- "-$pid" 2>/dev/null; done
  for pid in "${pids[@]}"; do wait "$pid" 2>/dev/null; done
  if [[ $created == 1 ]]; then sql postgres -c "DROP DATABASE $DB_NAME WITH (FORCE)"; fi
  rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 1' TERM INT
sql postgres -c "CREATE DATABASE $DB_NAME"
created=1
# No cluster-wide role or permission changes for a disposable database.
sed -n '/^CREATE SCHEMA /p; /^CREATE EXTENSION /p' "$backend/scripts/init-db.sql" | sql "$DB_NAME"
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=127.0.0.1 -addext subjectAltName=IP:127.0.0.1 \
  -keyout "$work/key.pem" -out "$work/cert.pem" 2>/dev/null
TEST_PIN="$(openssl x509 -in "$work/cert.pem" -pubkey -noout | openssl pkey -pubin -outform DER | openssl dgst -sha256 -binary | openssl base64)"
"$(dirname "$(readlink -f "$(command -v java)")")/keytool" -importcert -noprompt -alias fixture -file "$work/cert.pem" -keystore "$work/test.p12" -storepass changeit
start(){
  local name=$1; shift
  setsid "$@" > "$work/$name.log" 2>&1 </dev/null &
  pids+=("$!")
}
ready(){
  local name=$1 url=$2 pid
  for _ in {1..120}; do
    for pid in "${pids[@]}"; do
      if ! kill -0 "$pid" 2>/dev/null; then
        echo "An isolated service exited before $name was ready" >&2
        return 1
      fi
    done
    curl -sf --max-time 2 "$url" >/dev/null && return 0
    sleep 1
  done
  echo "Failed to start $name" >&2
  return 1
}
start oidc node e2e/auth-provider.mjs
sed 's#http://localhost:8080#http://127.0.0.1:28080#g' proxy.conf.json > "$work/proxy.json"
start ui env NX_DAEMON=false NX_WORKSPACE_DATA_DIRECTORY="$work/nx-data" NX_CACHE_DIRECTORY="$work/nx-cache" \
  node_modules/.bin/nx serve crm --host=127.0.0.1 --port=14231 --proxyConfig="$work/proxy.json" --skip-nx-cache
sed -n '/^# Development profile/,$p' "$backend/services/gateway-service/src/main/resources/application.yml" |
  sed -E 's/localhost:808([0-9])/127.0.0.1:2808\1/g' > "$work/gateway.yml"
export QUOTE_SERVICE_URL=http://127.0.0.1:28084 APPROVAL_ROUTING_SERVICE_URL=http://127.0.0.1:28085
export PRODUCT_SERVICE_URL=http://127.0.0.1:28083 PRICING_SERVICE_URL=http://127.0.0.1:28082
export CONFIGURATION_ENGINE_URL=http://127.0.0.1:28088 CONTRACT_ASSET_MANAGEMENT_URL=http://127.0.0.1:28087
export PRICEBOOK_SERVICE_URL=http://127.0.0.1:28089
export OPENCRM_APPROVALS_SUBMITTERS_CLIENT_IDS=quote-service
export OPENCRM_SECURITY_CLIENT_CLIENTSECRET="$TEST_SECRET" OPENCRM_GATEWAY_LOGIN_CLIENTSECRET="$TEST_SECRET"
services=(gateway-service crm-service pricing-service product-service quote-service approval-routing document-generation contract-asset-management configuration-engine pricebook-service)
ids=(0 2 3 4 5 7 8 9)
for i in "${ids[@]}"; do
  name=${services[$i]}
  [[ $i != 9 ]] || ready pricing-service http://127.0.0.1:28082/actuator/health
  opts=()
  if [[ $i == 0 ]]; then
    opts+=("--spring.config.additional-location=file:$work/gateway.yml" "--opencrm.gateway.login.client-id=uat-gateway"
      "--spring.session.timeout=15s" "--server.reactive.session.timeout=15s" "--spring.session.redis.namespace=$DB_NAME"
      "--opencrm.gateway.session.cookie-secure=false" "--opencrm.gateway.login.success-url=/quotes")
  else
    opts+=("--opencrm.security.client.client-id=$name" "--opencrm.security.client.token-uri=${TEST_ISSUER%/v2.0}/oauth2/v2.0/token")
  fi
  jar="$backend/services/$name/target/$name-1.0.0-SNAPSHOT.jar"
  if [[ -n "${UAT_JAR_DIR:-}" ]]; then jar="$UAT_JAR_DIR/$name.jar"; fi
  start "$name" java -Xmx512m -XX:ActiveProcessorCount=3 "-Djavax.net.ssl.trustStore=$work/test.p12" \
    -Djavax.net.ssl.trustStorePassword=changeit -jar "$jar" --spring.profiles.active=dev \
    --server.address=127.0.0.1 --server.port="2808$i" --spring.data.redis.port="$REDIS_PORT" --spring.data.redis.database=2 \
    --spring.kafka.listener.auto-startup=false --services.contract-asset-management.url="$CONTRACT_ASSET_MANAGEMENT_URL" \
    --opencrm.services.pricebook.url="$PRICEBOOK_SERVICE_URL" --opencrm.security.mode=jwt \
    --opencrm.security.jwt.issuer-uri="$TEST_ISSUER" --opencrm.security.jwt.jwk-set-uri="${TEST_ISSUER%/v2.0}/discovery/v2.0/keys" \
    "${opts[@]}"
done
for i in "${ids[@]}"; do ready "${services[$i]}" "http://127.0.0.1:2808$i/actuator/health"; done
ready ui "$UAT_BASE_URL/api/v1/csrf"
sql "$DB_NAME" < e2e/auth-seed.sql
node e2e/uat-auth.mjs
