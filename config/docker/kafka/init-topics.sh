#!/usr/bin/env bash
set -euo pipefail

KAFKA_BOOTSTRAP_SERVER="${KAFKA_BOOTSTRAP_SERVER:-kafka:29092}"
PARTITIONS="${PARTITIONS:-6}"
REPLICATION_FACTOR="${REPLICATION_FACTOR:-1}"
MAX_ATTEMPTS="${MAX_ATTEMPTS:-30}"

echo "==> Verifying Kafka broker readiness at ${KAFKA_BOOTSTRAP_SERVER}..."
attempts=0
until /opt/kafka/bin/kafka-topics.sh --bootstrap-server "${KAFKA_BOOTSTRAP_SERVER}" --list > /dev/null 2>&1; do
    attempts=$((attempts + 1))
    if [ "${attempts}" -ge "${MAX_ATTEMPTS}" ]; then
        echo "ERROR: Kafka broker at ${KAFKA_BOOTSTRAP_SERVER} did not become ready after ${MAX_ATTEMPTS} attempts." >&2
        echo "Last connection error output:" >&2
        /opt/kafka/bin/kafka-topics.sh --bootstrap-server "${KAFKA_BOOTSTRAP_SERVER}" --list >&2 || true
        exit 1
    fi
    sleep 2
done

echo "==> Creating domain and DLT topics..."

create_topic() {
    local topic=$1
    echo "Creating topic: ${topic}"
    /opt/kafka/bin/kafka-topics.sh \
        --bootstrap-server "${KAFKA_BOOTSTRAP_SERVER}" \
        --create \
        --if-not-exists \
        --topic "${topic}" \
        --partitions "${PARTITIONS}" \
        --replication-factor "${REPLICATION_FACTOR}"
}

# 1. Matching engine command topic (strict event-sourcing: NO DLT to preserve price-time priority)
create_topic "trading.order-commands"

# 2. Asynchronous EDA domain topics with corresponding Dead Letter Topics (.DLT)
EDA_TOPICS=(
    "trading.order-events"
    "trading.trades"
    "marketdata.ticks"
    "wallet.balance-events"
)

for topic in "${EDA_TOPICS[@]}"; do
    create_topic "${topic}"
    create_topic "${topic}.DLT"
done

echo "==> All 9 Kafka domain and DLT topics initialized successfully."
