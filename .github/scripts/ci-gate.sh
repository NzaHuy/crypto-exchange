#!/usr/bin/env bash
# Evaluate upstream CI job results for the required branch protection gate.
# Inputs via environment variables:
#   RESULT_DETECT_CHANGES
#   RESULT_SECRET_SCAN
#   RESULT_CODE_QUALITY
#   RESULT_UNIT_TESTS
#   RESULT_INTEGRATION_TESTS
#   RESULT_DOCKER_VERIFY
#   DOCKER_VERIFY_ENABLED ("true" or "false", default "true")

set -euo pipefail

DETECT_CHANGES="${RESULT_DETECT_CHANGES:-skipped}"
SECRET_SCAN="${RESULT_SECRET_SCAN:-skipped}"
CODE_QUALITY="${RESULT_CODE_QUALITY:-skipped}"
UNIT_TESTS="${RESULT_UNIT_TESTS:-skipped}"
INTEGRATION_TESTS="${RESULT_INTEGRATION_TESTS:-skipped}"
DOCKER_VERIFY="${RESULT_DOCKER_VERIFY:-skipped}"
DOCKER_ENABLED="${DOCKER_VERIFY_ENABLED:-true}"

echo "Evaluating CI pipeline status..."
echo "Detect Changes: $DETECT_CHANGES"
echo "Secret Scan: $SECRET_SCAN"
echo "Code Quality: $CODE_QUALITY"
echo "Unit Tests: $UNIT_TESTS"
echo "Integration Tests: $INTEGRATION_TESTS"
if [ "$DOCKER_ENABLED" = "true" ]; then
  echo "Docker Verify: $DOCKER_VERIFY"
else
  echo "Docker Verify: disabled (DOCKER_VERIFY_ENABLED=$DOCKER_ENABLED)"
fi

FAILED=0
for status in "$DETECT_CHANGES" "$SECRET_SCAN" "$CODE_QUALITY" "$UNIT_TESTS" "$INTEGRATION_TESTS"; do
  if [ "$status" = "failure" ] || [ "$status" = "cancelled" ]; then
    FAILED=1
  fi
done

if [ "$DOCKER_ENABLED" = "true" ]; then
  if [ "$DOCKER_VERIFY" = "failure" ] || [ "$DOCKER_VERIFY" = "cancelled" ]; then
    FAILED=1
  fi
fi

if [ "$FAILED" -ne 0 ]; then
  echo "CI Status Gate: Upstream check(s) failed or cancelled."
  exit 1
fi

echo "CI Status Gate: All verification checks passed!"
