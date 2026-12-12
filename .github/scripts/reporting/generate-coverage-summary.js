'use strict';

const fs = require('node:fs');
const { discoverModules, collectCoverageReports } = require('./parse-jacoco');
const { collectTestStatistics } = require('./parse-junit');
const { formatCoverageSummary } = require('./format-markdown');
const { appendStepSummary } = require('./fs-utils');

function parseArgs(argv) {
  const options = {
    rootDir: '.',
    stepSummaryPath: null,
    outputPath: null,
  };

  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === '--root' && argv[i + 1]) {
      options.rootDir = argv[++i];
    } else if (arg === '--step-summary' && argv[i + 1]) {
      options.stepSummaryPath = argv[++i];
    } else if (arg === '--out' && argv[i + 1]) {
      options.outputPath = argv[++i];
    }
  }

  return options;
}

function runCli(argv = process.argv.slice(2), logger = console) {
  const { rootDir, stepSummaryPath, outputPath } = parseArgs(argv);
  const modules = discoverModules({ rootDir, logger });
  const stats = collectTestStatistics({ rootDir, modules, logger });
  const coverageReports = collectCoverageReports({ rootDir, modules, logger });
  const markdown = formatCoverageSummary({ stats, coverageReports });

  logger.log(markdown);
  appendStepSummary(stepSummaryPath, markdown, logger);

  if (outputPath) {
    fs.writeFileSync(outputPath, markdown, 'utf8');
  }
}

if (require.main === module) {
  runCli();
}

module.exports = { parseArgs, runCli };
