'use strict';

const fs = require('node:fs');

/**
 * Parses a Gitleaks SARIF JSON string into safe { rule, file, line } findings.
 */
function parseGitleaksSarif(sarifContent) {
  const trimmed = typeof sarifContent === 'string' ? sarifContent.trim() : '';
  if (!trimmed) {
    return [];
  }

  const parsed = JSON.parse(trimmed);
  const runs = Array.isArray(parsed.runs) ? parsed.runs : [];
  const findings = [];

  for (const run of runs) {
    const results = Array.isArray(run.results) ? run.results : [];
    for (const item of results) {
      const loc = item.locations?.[0]?.physicalLocation;
      findings.push({
        rule: item.ruleId || 'secret',
        file: loc?.artifactLocation?.uri || 'unknown',
        line: loc?.region?.startLine || '-',
      });
    }
  }

  return findings;
}

/**
 * Reads and parses a Gitleaks SARIF file from disk.
 * Missing or empty files return empty findings; corrupted JSON returns an explicit error (fail-safe).
 */
function readGitleaksReport({ sarifPath, logger = console } = {}) {
  if (!sarifPath || !fs.existsSync(sarifPath)) {
    return { findings: [], error: null };
  }

  try {
    const raw = fs.readFileSync(sarifPath, 'utf8');
    return { findings: parseGitleaksSarif(raw), error: null };
  } catch (err) {
    logger.error(`Failed to parse ${sarifPath}:`, err.message);
    return { findings: [], error: err.message };
  }
}

module.exports = { parseGitleaksSarif, readGitleaksReport };
