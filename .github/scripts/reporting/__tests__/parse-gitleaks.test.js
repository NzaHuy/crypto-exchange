'use strict';

const { describe, it } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {
  readGitleaksReport,
  sanitizeGitleaksSarif,
  sanitizeGitleaksFile,
} = require('../parse-gitleaks');

const FIXTURES_DIR = path.join(__dirname, 'fixtures', 'gitleaks');

describe('parse-gitleaks', () => {
  it('returns empty findings without error when SARIF file does not exist', () => {
    const result = readGitleaksReport({
      sarifPath: path.join(FIXTURES_DIR, 'non-existent.sarif'),
    });
    assert.deepEqual(result, { findings: [], error: null });
  });

  it('extracts rule, file, and line metadata from valid SARIF fixture', () => {
    const result = readGitleaksReport({
      sarifPath: path.join(FIXTURES_DIR, 'results.sarif'),
    });
    assert.equal(result.error, null);
    assert.deepEqual(result.findings, [
      {
        rule: 'generic-api-key',
        file: 'config/dev.yml',
        line: 42,
      },
    ]);
  });

  it('returns an explicit error when SARIF file contains corrupted JSON (fail-safe)', () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'gitleaks-corrupt-'));
    try {
      const corruptPath = path.join(tmpDir, 'results.sarif');
      fs.writeFileSync(corruptPath, '{ "runs": [ broken json', 'utf8');

      const result = readGitleaksReport({
        sarifPath: corruptPath,
        logger: { error: () => {} },
      });
      assert.deepEqual(result.findings, []);
      assert.ok(typeof result.error === 'string' && result.error.length > 0);
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });

  it('sanitizes SARIF content to keep only ruleId, uri, and startLine metadata', () => {
    const raw = JSON.stringify({
      runs: [
        {
          results: [
            {
              ruleId: 'aws-access-token',
              message: { text: 'Detected secret AKIAIOSFODNN7EXAMPLE' },
              fingerprints: { secret: 'AKIAIOSFODNN7EXAMPLE' },
              locations: [
                {
                  physicalLocation: {
                    artifactLocation: { uri: 'auth-service/src/main/resources/application.yml' },
                    region: { startLine: 18, snippet: { text: 'AKIAIOSFODNN7EXAMPLE' } },
                  },
                },
              ],
            },
          ],
        },
      ],
    });

    const sanitized = sanitizeGitleaksSarif(raw);
    const serialized = JSON.stringify(sanitized);
    assert.doesNotMatch(serialized, /AKIAIOSFODNN7EXAMPLE/);
    assert.doesNotMatch(serialized, /message/);
    assert.doesNotMatch(serialized, /snippet/);
    assert.deepEqual(sanitized, {
      runs: [
        {
          results: [
            {
              ruleId: 'aws-access-token',
              locations: [
                {
                  physicalLocation: {
                    artifactLocation: { uri: 'auth-service/src/main/resources/application.yml' },
                    region: { startLine: 18 },
                  },
                },
              ],
            },
          ],
        },
      ],
    });
  });

  it('writes a non-secret sentinel file when sanitizing corrupted SARIF', () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'gitleaks-sanitize-'));
    try {
      const inputPath = path.join(tmpDir, 'results.sarif');
      const outputPath = path.join(tmpDir, 'results-redacted.sarif');
      fs.writeFileSync(inputPath, 'corrupted-secret-AKIAEXAMPLE', 'utf8');

      const logged = [];
      const ok = sanitizeGitleaksFile(inputPath, outputPath, {
        error: (...args) => logged.push(args.join(' ')),
      });
      assert.equal(ok, false);
      assert.doesNotMatch(logged.join('\n'), /AKIAEXAMPLE/);

      const written = fs.readFileSync(outputPath, 'utf8');
      assert.doesNotMatch(written, /AKIAEXAMPLE/);

      const report = readGitleaksReport({ sarifPath: outputPath, logger: { error: () => {} } });
      assert.ok(typeof report.error === 'string' && report.error.length > 0);
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });
});
