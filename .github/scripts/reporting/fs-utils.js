'use strict';

const fs = require('node:fs');
const path = require('node:path');

const IGNORED_DIRS = new Set(['.git', '.gradle', 'node_modules']);

/**
 * Recursively collects file paths under rootDir matching predicate(fullPath, entryName).
 */
function findFiles(rootDir, predicate) {
  const results = [];
  if (!fs.existsSync(rootDir)) {
    return results;
  }

  function walk(currentDir) {
    let entries;
    try {
      entries = fs.readdirSync(currentDir, { withFileTypes: true });
    } catch {
      return;
    }
    for (const entry of entries) {
      if (entry.isDirectory()) {
        if (!IGNORED_DIRS.has(entry.name)) {
          walk(path.join(currentDir, entry.name));
        }
      } else if (entry.isFile()) {
        const fullPath = path.join(currentDir, entry.name);
        if (predicate(fullPath, entry.name)) {
          results.push(fullPath);
        }
      }
    }
  }

  walk(rootDir);
  return results;
}

function normalizePath(filePath) {
  return filePath.split(path.sep).join('/');
}

function appendStepSummary(filePath, content, logger = console) {
  if (!filePath) {
    return;
  }
  const dir = path.dirname(filePath);
  if (dir && !fs.existsSync(dir)) {
    return;
  }
  try {
    fs.appendFileSync(filePath, `\n${content}\n`, 'utf8');
  } catch (err) {
    logger.warn(`Warning writing to ${filePath}: ${err.message}`);
  }
}

module.exports = { findFiles, normalizePath, appendStepSummary };
