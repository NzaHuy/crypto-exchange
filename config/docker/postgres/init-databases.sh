#!/usr/bin/env bash
set -eo pipefail

echo "==> Initializing microservices databases..."

create_database_if_not_exists() {
    local db=$1
    echo "Checking database: $db"
    if psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "postgres" -lqt | cut -d \| -f 1 | grep -qw "$db"; then
        echo "Database $db already exists, skipping."
    else
        echo "Creating database: $db"
        psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "postgres" <<-EOSQL
            CREATE DATABASE "$db";
            GRANT ALL PRIVILEGES ON DATABASE "$db" TO "$POSTGRES_USER";
EOSQL
    fi
}

for db in auth_db trading_db wallet_db marketdata_db; do
    create_database_if_not_exists "$db"
done

echo "==> Enabling TimescaleDB extension on marketdata_db..."
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "marketdata_db" <<-EOSQL
    CREATE EXTENSION IF NOT EXISTS timescaledb CASCADE;
EOSQL

echo "==> Database initialization complete."
