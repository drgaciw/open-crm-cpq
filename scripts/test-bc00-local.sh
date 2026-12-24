#!/usr/bin/env bash
# One synthetic POST through Spring Cloud Gateway to disposable PostgreSQL and Kafka.
# Routing only: no auth, CSRF, Redis, circuit breaker, production controller or trace exporter.
set -euo pipefail
cd "$(dirname "$0")/../backend"
export DOCKER_HOST="${DOCKER_HOST:-unix:///var/run/docker.sock}"
[[ $DOCKER_HOST == unix:///* && -S ${DOCKER_HOST#unix://} ]] || { echo 'Local Docker socket required' >&2; exit 1; }
export TESTCONTAINERS_REUSE_ENABLE=false OTEL_SDK_DISABLED=true MANAGEMENT_TRACING_ENABLED=false
export MANAGEMENT_OTLP_METRICS_EXPORT_ENABLED=false
unset DOCKER_CONTEXT TESTCONTAINERS_HOST_OVERRIDE
BC00_RUN_DIR=$(mktemp -d)
export BC00_RUN_DIR
quote_pid=''
cleanup() {
    if [[ -n $quote_pid ]]; then
        kill "$quote_pid" 2>/dev/null || true
        wait "$quote_pid" 2>/dev/null || true
    fi
    rm -rf -- "$BC00_RUN_DIR"
}
trap cleanup EXIT
args=(-B -am -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true)
./mvnw "${args[@]}" -Pintegration-tests -pl services/quote-service \
    -Dtest=OutboxRelayKafkaIntegrationTest#gatewayNoopReachesKafka test >"$BC00_RUN_DIR/quote.log" 2>&1 &
quote_pid=$!
for ((i=0; i<240; i++)); do
    [[ ! -s $BC00_RUN_DIR/port ]] || break
    kill -0 "$quote_pid" 2>/dev/null || break
    sleep 1
done
if [[ ! -s $BC00_RUN_DIR/port ]]; then
    tail -60 "$BC00_RUN_DIR/quote.log" >&2
    echo 'No isolated quote listener' >&2
    exit 1
fi
./mvnw "${args[@]}" -pl services/gateway-service \
    -Dtest=GatewayDispatchSmokeTest#dispatchOneNoop test >"$BC00_RUN_DIR/gateway.log" 2>&1 || {
    tail -60 "$BC00_RUN_DIR/gateway.log" >&2; exit 1;
}
wait "$quote_pid" || { tail -60 "$BC00_RUN_DIR/quote.log" >&2; exit 1; }
quote_pid=''
id=$(awk -F= '/^BC00 gateway correlation=/ {print $2}' "$BC00_RUN_DIR/gateway.log")
[[ $id =~ ^[0-9a-f-]{36}$ ]]
grep -E "^BC00 verified correlation=$id event=[0-9a-f-]{36}$" "$BC00_RUN_DIR/quote.log"
echo 'Routing, receipt, outbox and registered Kafka payload verified; no collector or security-chain coverage.'
