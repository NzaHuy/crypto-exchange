'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { parseXml } = require('./xml-utils');
const { findFiles, normalizePath } = require('./fs-utils');

/**
 * Parses a JUnit XML string (<testsuite> or <testsuites>) into aggregate counts.
 */
function parseJunitXml(xmlString) {
  const root = parseXml(xmlString);
  const suites =
    root.tag === 'testsuite'
      ? [root]
      : root.children.filter((child) => child.tag === 'testsuite');

  let tests = 0;
  let failures = 0;
  let errors = 0;
  let skipped = 0;
  let duration = 0;

  for (const suite of suites) {
    tests += parseInt(suite.attrs.tests || '0', 10) || 0;
    failures += parseInt(suite.attrs.failures || '0', 10) || 0;
    errors += parseInt(suite.attrs.errors || '0', 10) || 0;
    skipped += parseInt(suite.attrs.skipped || '0', 10) || 0;
    const timeVal = parseFloat(suite.attrs.time || '0');
    if (Number.isFinite(timeVal)) {
      duration += timeVal;
    }
  }

  return { tests, failures, errors, skipped, duration };
}

function isJunitReportForModule(filePath, fileName, moduleName) {
  if (!/^TEST-.*\.xml$/.test(fileName)) {
    return false;
  }
  const normalized = normalizePath(filePath);
  return normalized.includes(`/${moduleName}/build/test-results/`) ||
    normalized.startsWith(`${moduleName}/build/test-results/`);
}

function isCiTestArtifactReport(filePath, fileName) {
  if (!/^TEST-.*\.xml$/.test(fileName)) {
    return false;
  }
  const normalized = normalizePath(filePath);
  return /(^|\/)test-results-[^/]+\//.test(normalized);
}

/**
 * Collects and deduplicates JUnit test statistics across modules and downloaded CI test artifacts.
 */
function collectTestStatistics({ rootDir = '.', modules = [], logger = console } = {}) {
  let totalTests = 0;
  let totalFailures = 0;
  let totalErrors = 0;
  let totalSkipped = 0;
  let totalDuration = 0;
  const processedFiles = new Set();

  function processFile(xmlFile) {
    const absPath = path.resolve(xmlFile);
    if (processedFiles.has(absPath)) {
      return;
    }
    processedFiles.add(absPath);

    try {
      const content = fs.readFileSync(absPath, 'utf8');
      const parsed = parseJunitXml(content);
      totalTests += parsed.tests;
      totalFailures += parsed.failures;
      totalErrors += parsed.errors;
      totalSkipped += parsed.skipped;
      totalDuration += parsed.duration;
    } catch (err) {
      logger.warn(`Warning reading test report ${xmlFile}: ${err.message}`);
    }
  }

  const allXmlFiles = findFiles(rootDir, (_p, name) => /^TEST-.*\.xml$/.test(name));

  for (const moduleName of modules) {
    for (const filePath of allXmlFiles) {
      if (isJunitReportForModule(filePath, path.basename(filePath), moduleName)) {
        processFile(filePath);
      }
    }
  }

  for (const filePath of allXmlFiles) {
    if (isCiTestArtifactReport(filePath, path.basename(filePath))) {
      processFile(filePath);
    }
  }

  const failed = totalFailures + totalErrors;
  const passed = Math.max(0, totalTests - failed - totalSkipped);

  return {
    total: totalTests,
    passed,
    failed,
    skipped: totalSkipped,
    duration: totalDuration,
  };
}

module.exports = { parseJunitXml, collectTestStatistics };
