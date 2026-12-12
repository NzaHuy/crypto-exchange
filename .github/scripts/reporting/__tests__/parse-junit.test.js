'use strict';

const { describe, it } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { parseJunitXml, collectTestStatistics } = require('../parse-junit');

const FIXTURES_DIR = path.join(__dirname, 'fixtures', 'junit');

describe('parse-junit', () => {
  it('parses single testsuite and multi-testsuite XML fixtures', () => {
    const singleXml = fs.readFileSync(path.join(FIXTURES_DIR, 'TEST-single-suite.xml'), 'utf8');
    assert.deepEqual(parseJunitXml(singleXml), {
      tests: 10,
      failures: 1,
      errors: 1,
      skipped: 1,
      duration: 2.345,
    });

    const multiXml = fs.readFileSync(path.join(FIXTURES_DIR, 'TEST-multi-suites.xml'), 'utf8');
    const multiResult = parseJunitXml(multiXml);
    assert.equal(multiResult.tests, 10);
    assert.equal(multiResult.skipped, 1);
    assert.ok(Math.abs(multiResult.duration - 1.655) < 1e-6);
  });

  it('collects and deduplicates test statistics across module and artifact directories', () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'junit-test-'));
    try {
      const modTestDir = path.join(tmpDir, 'wallet-service', 'build', 'test-results', 'test');
      const artifactDir = path.join(tmpDir, 'test-results-unit-xml', 'auth-service', 'build', 'test-results', 'test');
      fs.mkdirSync(modTestDir, { recursive: true });
      fs.mkdirSync(artifactDir, { recursive: true });

      fs.copyFileSync(
        path.join(FIXTURES_DIR, 'TEST-single-suite.xml'),
        path.join(modTestDir, 'TEST-single-suite.xml')
      );
      fs.copyFileSync(
        path.join(FIXTURES_DIR, 'TEST-multi-suites.xml'),
        path.join(artifactDir, 'TEST-multi-suites.xml')
      );

      const stats = collectTestStatistics({
        rootDir: tmpDir,
        modules: ['wallet-service', 'auth-service'],
      });

      assert.equal(stats.total, 20);
      assert.equal(stats.failed, 2);
      assert.equal(stats.skipped, 2);
      assert.equal(stats.passed, 16);
      assert.ok(Math.abs(stats.duration - 4.0) < 1e-6);
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });

  it('returns zero statistics when no test reports exist', () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'junit-empty-'));
    try {
      const stats = collectTestStatistics({ rootDir: tmpDir, modules: ['common'] });
      assert.deepEqual(stats, {
        total: 0,
        passed: 0,
        failed: 0,
        skipped: 0,
        duration: 0,
      });
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });
});
