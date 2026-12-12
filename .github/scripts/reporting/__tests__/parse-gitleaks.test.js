'use strict';

const { describe, it } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { readGitleaksReport } = require('../parse-gitleaks');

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
});
