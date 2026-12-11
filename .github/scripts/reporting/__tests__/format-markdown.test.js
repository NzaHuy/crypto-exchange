'use strict';

const { describe, it } = require('node:test');
const assert = require('node:assert/strict');
const {
  COVERAGE_THRESHOLDS,
  formatBadge,
  formatCoverageSummary,
  formatGitleaksSection,
  formatPrSummary,
} = require('../format-markdown');

describe('format-markdown', () => {
  it('maps stage statuses to badges and exposes coverage thresholds', () => {
    assert.equal(COVERAGE_THRESHOLDS.GOOD, 90);
    assert.equal(COVERAGE_THRESHOLDS.ACCEPTABLE, 50);
    assert.equal(formatBadge('success'), 'Pass');
    assert.equal(formatBadge('failure'), 'Fail');
    assert.equal(formatBadge('skipped'), 'Skipped');
    assert.equal(formatBadge('cancelled'), 'Cancelled');
    assert.equal(formatBadge(undefined), 'Unknown');
  });

  it('renders test statistics and JaCoCo coverage thresholds', () => {
    const md = formatCoverageSummary({
      stats: { total: 20, passed: 18, failed: 1, skipped: 1, duration: 4.5 },
      coverageReports: [
        { module: 'wallet-service', status: 'ok', line: { covered: 92, total: 100, percentage: 92 }, branch: { covered: 16, total: 20, percentage: 80 } },
        { module: 'auth-service', status: 'ok', line: { covered: 60, total: 100, percentage: 60 }, branch: null },
        { module: 'trading-service', status: 'ok', line: { covered: 30, total: 100, percentage: 30 }, branch: null },
        { module: 'common', status: 'missing', line: null, branch: null },
      ],
    });

    assert.match(md, /\| \*\*20\*\* \| 18 \| 1 \| 1 \| 4\.50s \|/);
    assert.match(md, /\| `wallet-service` \| \*\*92\.0%\*\* \(92\/100\) \| \*\*80\.0%\*\* \(16\/20\) \| Good \|/);
    assert.match(md, /\| `auth-service` \| \*\*60\.0%\*\* \(60\/100\) \| - \| Acceptable \|/);
    assert.match(md, /\| `trading-service` \| \*\*30\.0%\*\* \(30\/100\) \| - \| Low \|/);
    assert.match(md, /\| `common` \| No tests yet \| - \| Baseline \|/);
  });

  it('prefixes every line in Gitleaks caution table with blockquote > and handles parse errors fail-safe', () => {
    const alert = formatGitleaksSection({
      findings: [{ rule: 'generic-api-key', file: 'config/dev.yml', line: 42 }],
      error: null,
    });
    const nonEmptyLines = alert.trim().split('\n');
    for (const line of nonEmptyLines) {
      assert.ok(line.startsWith('>'), `Expected blockquote prefix on line: ${line}`);
    }
    assert.match(alert, /\| `generic-api-key` \| `config\/dev\.yml` \| `42` \|/);

    const errAlert = formatGitleaksSection({ findings: [], error: 'Unexpected token' });
    assert.match(errAlert, /> \[!CAUTION\]/);
    assert.match(errAlert, /Unexpected token/);
  });

  it('hides Docker Verification row when dockerVerifyEnabled is false and shows it when true', () => {
    const needs = {
      'detect-changes': { result: 'success' },
      'secret-scan': { result: 'success' },
      'code-quality': { result: 'success' },
      'unit-tests': { result: 'success' },
      'integration-tests': { result: 'success' },
      'docker-verify': { result: 'skipped' },
      'ci-gate': { result: 'success' },
    };

    const hidden = formatPrSummary({
      needs,
      stats: { total: 1, passed: 1, failed: 0, skipped: 0, duration: 0.1 },
      coverageReports: [],
      gitleaksReport: { findings: [], error: null },
      commitSha: 'abc1234',
      runUrl: 'https://github.com/org/repo/actions/runs/1',
      dockerVerifyEnabled: false,
    });
    assert.doesNotMatch(hidden, /Docker Verification/);
    assert.match(hidden, /## CI Pipeline Report/);

    const shown = formatPrSummary({
      needs,
      stats: { total: 1, passed: 1, failed: 0, skipped: 0, duration: 0.1 },
      coverageReports: [],
      gitleaksReport: { findings: [], error: null },
      commitSha: 'abc1234',
      runUrl: 'https://github.com/org/repo/actions/runs/1',
      dockerVerifyEnabled: true,
    });
    assert.match(shown, /\| \*\*Docker Verification\*\* \| Skipped \|/);
  });
});
