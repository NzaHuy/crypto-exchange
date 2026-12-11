'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { parseXml } = require('./xml-utils');
const { findFiles, normalizePath } = require('./fs-utils');

const FALLBACK_IGNORED_DIRS = new Set(['.gradle', 'buildSrc', '.github', '.agents', '.vscode', '.git']);

function stripKotlinComments(content) {
  return content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/.*$/gm, '');
}

/**
 * Discovers Gradle modules from settings.gradle.kts, falling back to directory scan.
 */
function discoverModules({ rootDir = '.', logger = console } = {}) {
  const modules = [];
  const settingsPath = path.join(rootDir, 'settings.gradle.kts');

  if (fs.existsSync(settingsPath)) {
    try {
      const raw = fs.readFileSync(settingsPath, 'utf8');
      const cleaned = stripKotlinComments(raw);
      const includeRegex = /include\s*\(([^)]+)\)/gs;
      let blockMatch;
      while ((blockMatch = includeRegex.exec(cleaned)) !== null) {
        const stringRegex = /"([^"]+)"/g;
        let modMatch;
        while ((modMatch = stringRegex.exec(blockMatch[1])) !== null) {
          const normalized = modMatch[1].replace(/^:+/, '').replace(/:/g, '/');
          if (normalized) {
            modules.push(normalized);
          }
        }
      }
    } catch (err) {
      logger.warn(`Warning reading settings.gradle.kts: ${err.message}`);
    }
  }

  if (modules.length === 0 && fs.existsSync(rootDir)) {
    const entries = fs.readdirSync(rootDir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name));
    for (const entry of entries) {
      if (entry.isDirectory() && !FALLBACK_IGNORED_DIRS.has(entry.name)) {
        if (fs.existsSync(path.join(rootDir, entry.name, 'build.gradle.kts'))) {
          modules.push(entry.name);
        }
      }
    }
  }

  return modules;
}

function calculateCounter(counterNode) {
  if (!counterNode) {
    return null;
  }
  const covered = parseInt(counterNode.attrs.covered || '0', 10) || 0;
  const missed = parseInt(counterNode.attrs.missed || '0', 10) || 0;
  const total = covered + missed;
  const percentage = total > 0 ? (covered / total) * 100 : 100.0;
  return { covered, missed, total, percentage };
}

/**
 * Parses a JaCoCo XML report string, reading only direct <counter> children of <report>.
 */
function parseJacocoXml(xmlString) {
  const root = parseXml(xmlString);
  const directCounters = root.children.filter((child) => child.tag === 'counter');
  const lineCounter = directCounters.find((c) => c.attrs.type === 'LINE') || null;
  const branchCounter = directCounters.find((c) => c.attrs.type === 'BRANCH') || null;

  return {
    line: calculateCounter(lineCounter),
    branch: calculateCounter(branchCounter),
  };
}

function findJacocoReportForModule(rootDir, allJacocoFiles, moduleName) {
  const directCandidates = [
    path.join(rootDir, moduleName, 'build', 'reports', 'jacoco', 'test', 'jacocoTestReport.xml'),
    path.join(rootDir, 'jacoco-coverage-reports', moduleName, 'build', 'reports', 'jacoco', 'test', 'jacocoTestReport.xml'),
  ];
  for (const candidate of directCandidates) {
    if (fs.existsSync(candidate)) {
      return candidate;
    }
  }

  const suffix = `/${moduleName}/build/reports/jacoco/test/jacocoTestReport.xml`;
  return allJacocoFiles.find((filePath) => normalizePath(filePath).endsWith(suffix)) || null;
}

/**
 * Collects JaCoCo coverage reports for all discovered modules.
 */
function collectCoverageReports({ rootDir = '.', modules = [], logger = console } = {}) {
  const allJacocoFiles = findFiles(rootDir, (_p, name) => name === 'jacocoTestReport.xml');

  return modules.map((moduleName) => {
    const reportPath = findJacocoReportForModule(rootDir, allJacocoFiles, moduleName);
    if (!reportPath) {
      return { module: moduleName, status: 'missing', line: null, branch: null };
    }

    try {
      const xml = fs.readFileSync(reportPath, 'utf8');
      const { line, branch } = parseJacocoXml(xml);
      const status = line ? 'ok' : 'no_classes';
      return { module: moduleName, status, line, branch };
    } catch (err) {
      logger.warn(`Warning parsing JaCoCo report for ${moduleName}: ${err.message}`);
      return { module: moduleName, status: 'error', line: null, branch: null };
    }
  });
}

module.exports = {
  discoverModules,
  parseJacocoXml,
  collectCoverageReports,
};
