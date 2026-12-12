'use strict';

const COVERAGE_THRESHOLDS = Object.freeze({
  GOOD: 90,
  ACCEPTABLE: 50,
});

const STATUS_BADGES = Object.freeze({
  success: 'Pass',
  failure: 'Fail',
  skipped: 'Skipped',
  cancelled: 'Cancelled',
});

const CI_REPORT_MARKER = '<!-- ci-report -->';

const PIPELINE_STAGES = Object.freeze([
  { key: 'detect-changes', label: 'Detect Changed Services', details: 'Path-filter matrix discovery' },
  { key: 'secret-scan', label: 'Secret Detection', details: 'Gitleaks secret scanner' },
  { key: 'code-quality', label: 'Code Quality', details: 'Spotless, Checkstyle & SpotBugs verification' },
  { key: 'unit-tests', label: 'Unit Tests & Coverage', details: 'JUnit 5 + JaCoCo analysis' },
  { key: 'integration-tests', label: 'Integration Tests', details: 'Integration test suite' },
  { key: 'docker-verify', label: 'Docker Verification', details: 'Buildx image build verification', optionalDocker: true },
  { key: 'ci-gate', label: 'CI Status Gate', details: 'Required Branch Protection Gate' },
]);

function formatBadge(status) {
  if (!status) {
    return 'Unknown';
  }
  return STATUS_BADGES[status] || status;
}

function classifyCoverageStatus(percentage) {
  if (percentage >= COVERAGE_THRESHOLDS.GOOD) {
    return 'Good';
  }
  if (percentage >= COVERAGE_THRESHOLDS.ACCEPTABLE) {
    return 'Acceptable';
  }
  return 'Low';
}

function formatCoverageRow(entry) {
  if (entry.status === 'missing') {
    return `| \`${entry.module}\` | No tests yet | - | Baseline |`;
  }
  if (entry.status === 'error') {
    return `| \`${entry.module}\` | Error parsing | - | Error |`;
  }

  let lineStr = 'N/A (No classes)';
  let status = 'Baseline';
  if (entry.line) {
    lineStr = `**${entry.line.percentage.toFixed(1)}%** (${entry.line.covered}/${entry.line.total})`;
    status = classifyCoverageStatus(entry.line.percentage);
  }

  const branchStr = entry.branch
    ? `**${entry.branch.percentage.toFixed(1)}%** (${entry.branch.covered}/${entry.branch.total})`
    : '-';

  return `| \`${entry.module}\` | ${lineStr} | ${branchStr} | ${status} |`;
}

/**
 * Renders test execution statistics and JaCoCo coverage summary tables.
 */
function formatCoverageSummary({ stats, coverageReports }) {
  const testStatsLines = [
    '### Test Execution Statistics',
    '',
    '| Total Tests | Passed | Failed | Skipped | Duration |',
    '| :---: | :---: | :---: | :---: | :---: |',
    `| **${stats.total}** | ${stats.passed} | ${stats.failed} | ${stats.skipped} | ${stats.duration.toFixed(2)}s |`,
    '',
  ];

  const coverageTableLines = [
    '### Code Coverage Summary (JaCoCo)',
    '',
    '| Module | Line Coverage | Branch Coverage | Status |',
    '| :--- | :---: | :---: | :---: |',
    ...coverageReports.map(formatCoverageRow),
  ];

  return [...testStatsLines, ...coverageTableLines].join('\n');
}

/**
 * Renders Gitleaks security alert blockquotes (or fail-safe parse error alert).
 */
function formatGitleaksSection({ findings = [], error = null } = {}) {
  if (error) {
    return [
      '',
      '> [!CAUTION]',
      '> ### Security Alert: Failed to Parse Gitleaks Report',
      `> Gitleaks SARIF report could not be parsed (\`${error}\`). Please inspect the security scan job logs directly.`,
      '',
    ].join('\n');
  }

  if (findings.length === 0) {
    return '';
  }

  const rows = findings.map(
    (f) => `> | \`${f.rule}\` | \`${f.file}\` | \`${f.line}\` |`
  );

  return [
    '',
    '> [!CAUTION]',
    '> ### Security Alert: Potential Secret(s) Detected',
    '> Gitleaks detected potential secret credential(s) in this pull request.',
    '> **Please revoke/rotate these credentials immediately** and rewrite your commit history (`git commit --amend` or `git rebase -i`) before pushing again.',
    '>',
    '> | Rule | File | Line |',
    '> | :--- | :--- | :---: |',
    ...rows,
    '',
  ].join('\n');
}

/**
 * Renders the full Markdown body for the sticky PR comment and step summary.
 */
function formatPrSummary({
  needs = {},
  stats,
  coverageReports,
  gitleaksReport = { findings: [], error: null },
  commitSha,
  runUrl,
  dockerVerifyEnabled = true,
}) {
  const gateStatus = needs['ci-gate']?.result || 'skipped';
  const gitleaksSection = formatGitleaksSection(gitleaksReport);
  const hasError =
    gateStatus === 'failure' ||
    gateStatus === 'cancelled' ||
    Boolean(gitleaksSection);

  const statusHeader = hasError ? '## CI Pipeline Failed' : '## CI Pipeline Report';
  const statusIntro = hasError
    ? 'One or more verification checks failed. Please review the details below:'
    : 'All pipeline stages passed successfully.';

  const stageRows = PIPELINE_STAGES
    .filter((stage) => dockerVerifyEnabled || !stage.optionalDocker)
    .map((stage) => {
      const result = needs[stage.key]?.result || 'skipped';
      return `| **${stage.label}** | ${formatBadge(result)} | ${stage.details} |`;
    });

  const coverageSection = stats
    ? `\n\n${formatCoverageSummary({ stats, coverageReports: coverageReports || [] })}`
    : '';

  return [
    CI_REPORT_MARKER,
    statusHeader,
    '',
    statusIntro,
    '',
    '| Stage | Status | Details |',
    '| :--- | :---: | :--- |',
    ...stageRows,
    gitleaksSection,
    coverageSection,
    '',
    '---',
    `*Updated for commit [\`${commitSha}\`](${runUrl})*`,
  ].join('\n').replace(/\n{3,}/g, '\n\n');
}

module.exports = {
  COVERAGE_THRESHOLDS,
  STATUS_BADGES,
  CI_REPORT_MARKER,
  formatBadge,
  formatCoverageSummary,
  formatGitleaksSection,
  formatPrSummary,
};
