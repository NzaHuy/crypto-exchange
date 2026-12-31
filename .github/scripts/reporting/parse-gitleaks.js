'use strict';

const fs = require('node:fs');

const INVALID_SARIF_SENTINEL = 'INVALID_GITLEAKS_SARIF';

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
      const startLine = loc?.region?.startLine;
      findings.push({
        rule: item.ruleId || 'secret',
        file: loc?.artifactLocation?.uri || 'unknown',
        line: typeof startLine === 'number' ? startLine : '-',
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
    const safeError = err?.name || 'ParseError';
    logger.error(`Failed to parse ${sarifPath}: ${safeError}`);
    return { findings: [], error: safeError };
  }
}

/**
 * Produces a redacted SARIF JSON object containing only { ruleId, file, startLine } metadata.
 */
function sanitizeGitleaksSarif(sarifContent) {
  const findings = parseGitleaksSarif(sarifContent);
  return {
    runs: [
      {
        results: findings.map((f) => ({
          ruleId: f.rule,
          locations: [
            {
              physicalLocation: {
                artifactLocation: { uri: f.file },
                region: typeof f.line === 'number' ? { startLine: f.line } : {},
              },
            },
          ],
        })),
      },
    ],
  };
}

/**
 * Reads a raw Gitleaks SARIF file and writes a redacted version safe for artifact upload.
 * On parse failure, writes a non-secret sentinel so downstream reporting fails safe.
 */
function sanitizeGitleaksFile(inputPath, outputPath, logger = console) {
  try {
    const raw = fs.readFileSync(inputPath, 'utf8');
    const redacted = sanitizeGitleaksSarif(raw);
    fs.writeFileSync(outputPath, JSON.stringify(redacted, null, 2), 'utf8');
    return true;
  } catch (err) {
    const safeError = err?.name || 'ParseError';
    logger.error(`Failed to sanitize ${inputPath}: ${safeError}`);
    fs.writeFileSync(outputPath, INVALID_SARIF_SENTINEL, 'utf8');
    return false;
  }
}

if (require.main === module) {
  const [inputPath, outputPath] = process.argv.slice(2);
  if (!inputPath || !outputPath) {
    console.error('Usage: node parse-gitleaks.js <input.sarif> <output-redacted.sarif>');
    process.exit(1);
  }
  sanitizeGitleaksFile(inputPath, outputPath);
}

module.exports = {
  parseGitleaksSarif,
  readGitleaksReport,
  sanitizeGitleaksSarif,
  sanitizeGitleaksFile,
};
