#!/usr/bin/env bash
# Compute changed services matrix for GitHub Actions
# Inputs via environment variables:
#   BUILD_ALL: "true" if all services should be built (e.g. main push or workflow_dispatch)
#   SHARED_CHANGED: "true" if shared code or build files changed
#   FILTER_OUTPUTS: JSON string of outputs from dorny/paths-filter
#   GITHUB_OUTPUT: Path to GitHub Actions output file (optional for local testing)

set -euo pipefail

SHARED="${SHARED_CHANGED:-false}"
BUILD_ALL_FLAG="${BUILD_ALL:-false}"
EMPTY_JSON="{}"
FILTER_JSON="${FILTER_OUTPUTS:-$EMPTY_JSON}"

# Dynamically discover all services containing a Dockerfile
mapfile -t ALL_SERVICES < <(find . -mindepth 2 -maxdepth 2 -name Dockerfile -exec dirname {} \; | sed 's|^\./||' | sort)
SERVICES=()

if [ "$BUILD_ALL_FLAG" = "true" ] || [ "$SHARED" = "true" ]; then
  echo "Full verification triggered (BUILD_ALL=$BUILD_ALL_FLAG, SHARED=$SHARED). Triggering all services."
  SERVICES=("${ALL_SERVICES[@]}")
else
  for svc in "${ALL_SERVICES[@]}"; do
    HAS_FILTER=$(echo "$FILTER_JSON" | jq -r --arg s "$svc" 'has($s)')
    if [ "$HAS_FILTER" = "false" ]; then
      echo "::warning::Service '$svc' has a Dockerfile but is not configured in paths-filter! Defaulting to build (fail-safe)."
      SERVICES+=("$svc")
    else
      STATUS=$(echo "$FILTER_JSON" | jq -r --arg s "$svc" '.[$s]')
      if [ "$STATUS" = "true" ]; then
        SERVICES+=("$svc")
      fi
    fi
  done
fi

if [ ${#SERVICES[@]} -gt 0 ]; then
  JSON_SERVICES=$(printf '%s\n' "${SERVICES[@]}" | jq -R . | jq -s -c .)
  HAS_SERVICES="true"
else
  JSON_SERVICES="[]"
  HAS_SERVICES="false"
fi

echo "Computed services matrix: $JSON_SERVICES (has_services: $HAS_SERVICES)"

if [ -n "${GITHUB_OUTPUT:-}" ] && [ -w "$GITHUB_OUTPUT" ]; then
  echo "has-services=$HAS_SERVICES" >> "$GITHUB_OUTPUT"
  echo "services=$JSON_SERVICES" >> "$GITHUB_OUTPUT"
else
  echo "GITHUB_OUTPUT not defined or not writable. Skipping output redirection (local mode)."
fi
