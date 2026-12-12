'use strict';

const { describe, it } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { discoverModules, parseJacocoXml, collectCoverageReports } = require('../parse-jacoco');

const FIXTURES_DIR = path.join(__dirname, 'fixtures', 'jacoco');

describe('parse-jacoco', () => {
  it('discovers modules from settings.gradle.kts while ignoring comments and normalizing nested paths', () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'jacoco-mods-'));
    try {
      fs.writeFileSync(
        path.join(tmpDir, 'settings.gradle.kts'),
        `rootProject.name = "crypto-exchange"
// include("commented-out-service")
/*
include("block-commented")
*/
include(
    "common",
    ":wallet-service", // inline comment
    ":services:order-engine",
)
`,
        'utf8'
      );

      assert.deepEqual(discoverModules({ rootDir: tmpDir }), [
        'common',
        'wallet-service',
        'services/order-engine',
      ]);
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });

  it('parses only top-level report counters and ignores nested package/class counters', () => {
    const xml = fs.readFileSync(path.join(FIXTURES_DIR, 'jacocoTestReport.xml'), 'utf8');
    const result = parseJacocoXml(xml);

    assert.deepEqual(result.line, {
      covered: 92,
      missed: 8,
      total: 100,
      percentage: 92.0,
    });
    assert.deepEqual(result.branch, {
      covered: 16,
      missed: 4,
      total: 20,
      percentage: 80.0,
    });
  });

  it('collects coverage across modules including missing and malformed reports', () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'jacoco-collect-'));
    try {
      const walletJacocoDir = path.join(tmpDir, 'wallet-service', 'build', 'reports', 'jacoco', 'test');
      const brokenJacocoDir = path.join(tmpDir, 'auth-service', 'build', 'reports', 'jacoco', 'test');
      fs.mkdirSync(walletJacocoDir, { recursive: true });
      fs.mkdirSync(brokenJacocoDir, { recursive: true });

      fs.copyFileSync(
        path.join(FIXTURES_DIR, 'jacocoTestReport.xml'),
        path.join(walletJacocoDir, 'jacocoTestReport.xml')
      );
      fs.writeFileSync(path.join(brokenJacocoDir, 'jacocoTestReport.xml'), '<report><broken', 'utf8');

      const reports = collectCoverageReports({
        rootDir: tmpDir,
        modules: ['common', 'wallet-service', 'auth-service'],
        logger: { warn: () => {} },
      });

      assert.equal(reports.length, 3);
      assert.deepEqual(reports[0], { module: 'common', status: 'missing', line: null, branch: null });
      assert.equal(reports[1].module, 'wallet-service');
      assert.equal(reports[1].status, 'ok');
      assert.equal(reports[1].line.percentage, 92.0);
      assert.deepEqual(reports[2], { module: 'auth-service', status: 'error', line: null, branch: null });
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });
});
