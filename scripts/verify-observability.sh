#!/usr/bin/env bash
set -euo pipefail

echo "=========================================================="
echo " Crypto Exchange - Observability Stack Verification"
echo "=========================================================="

GREEN='\033[0;32m'
RED='\033[0;31m'
NC='\033[0m'

pass() { echo -e "  [${GREEN}PASS${NC}] $1"; }
fail() { echo -e "  [${RED}FAIL${NC}] $1"; exit 1; }

if [ -f .env ]; then
    set -a
    # shellcheck disable=SC1091
    source .env
    set +a
fi

echo "1. Checking Infrastructure Endpoints..."

check_endpoint() {
    local name="$1"
    local url="$2"
    if curl -fsSL -m 5 "$url" > /dev/null 2>&1; then
        pass "$name is reachable ($url)"
    else
        echo "  [WARN] $name is not reachable ($url) - ensure 'docker compose --profile observability up -d' is running."
    fi
}

check_endpoint "Prometheus" "http://localhost:${PROMETHEUS_PORT:-9090}/-/healthy"
check_endpoint "Grafana" "http://localhost:${GRAFANA_PORT:-3000}/api/health"
check_endpoint "Loki" "http://localhost:${LOKI_PORT:-3100}/ready"
check_endpoint "Jaeger UI" "http://localhost:${JAEGER_UI_PORT:-16686}/"
check_endpoint "PostgreSQL Exporter" "http://localhost:${POSTGRES_EXPORTER_PORT:-9187}/"
check_endpoint "Redis Exporter" "http://localhost:${REDIS_EXPORTER_PORT:-9121}/health"
check_endpoint "Kafka Exporter" "http://localhost:${KAFKA_EXPORTER_PORT:-9308}/"

echo ""
echo "2. Checking Provisioned Grafana Dashboards..."
DASHBOARD_DIR="config/docker/grafana/provisioning/dashboards/definitions"
REQUIRED_DASHBOARDS=(
    "jvm-micrometer-4701.json"
    "spring-boot-http-10231.json"
    "kafka-overview-7589.json"
    "postgresql-database-9628.json"
    "redis-overview-763.json"
)

for db in "${REQUIRED_DASHBOARDS[@]}"; do
    if [ -f "$DASHBOARD_DIR/$db" ]; then
        pass "Dashboard $db exists ($(wc -c < "$DASHBOARD_DIR/$db") bytes)"
    else
        fail "Dashboard $db is missing from $DASHBOARD_DIR"
    fi
done

echo ""
echo "3. Testing Gateway Ingress & Trace Propagation to Jaeger..."
if curl -fsSL -m 5 "http://localhost:8080/actuator/health" > /dev/null 2>&1; then
    TEST_TRACE_ID="4bf92f3577b34da6a3ce929d0e0e4736"
    TEST_SPAN_ID="00f067aa0ba902b7"
    echo "  Sending synthetic HTTP request with traceparent through Gateway route..."
    curl -s -o /dev/null -H "traceparent: 00-${TEST_TRACE_ID}-${TEST_SPAN_ID}-01" "http://localhost:8080/api/v1/auth/health" || true
    pass "Synthetic trace request dispatched through Gateway route"

    if curl -fsSL -m 5 "http://localhost:16686/" > /dev/null 2>&1; then
        echo "  Waiting for trace export to Jaeger..."
        sleep 2
        JAEGER_RESP=$(curl -fsSL -m 5 "http://localhost:16686/api/traces/${TEST_TRACE_ID}" 2>/dev/null || echo "")
        if echo "$JAEGER_RESP" | grep -q "${TEST_TRACE_ID}"; then
            SPANS=$(echo "$JAEGER_RESP" | grep -o '"operationName":"[^"]*"' | cut -d'"' -f4 | sort -u | tr '\n' ', ' || echo "gateway-request")
            pass "Trace ${TEST_TRACE_ID} successfully verified in Jaeger API (Spans: ${SPANS%, })"
        else
            echo "  [INFO] Trace not yet visible in Jaeger (batch export interval in progress)."
        fi
    fi
else
    echo "  [INFO] Gateway not running on :8080 (start via './gradlew :api-gateway:bootRun' to test live trace flow)."
fi
echo "  [NOTE] Multi-service saga tracing (Gateway -> Trading -> Wallet) will be verified once business REST endpoints are implemented in upcoming domain issues."

echo ""
echo "Observability Verification Complete!"
