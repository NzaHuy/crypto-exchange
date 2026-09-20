#!/usr/bin/env bash
set -euo pipefail

POSTGRES_USER="${POSTGRES_USER:-crypto_admin}"

echo "==> Initializing microservices databases..."

run_psql() {
    local db=$1
    shift
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$db" "$@"
}

create_database_if_not_exists() {
    local db=$1
    echo "Checking database: $db"
    if [ "$(run_psql "postgres" -tAc "SELECT 1 FROM pg_database WHERE datname = '$db'")" = "1" ]; then
        echo "Database $db already exists, skipping."
    else
        echo "Creating database: $db"
        run_psql "postgres" <<-EOSQL
            CREATE DATABASE "$db";
EOSQL
    fi
}

for db in auth_db trading_db wallet_db marketdata_db; do
    create_database_if_not_exists "$db"
done

echo "==> Enabling TimescaleDB extension on marketdata_db..."
run_psql "marketdata_db" <<-EOSQL
    CREATE EXTENSION IF NOT EXISTS timescaledb CASCADE;
EOSQL

echo "==> Database initialization complete."
