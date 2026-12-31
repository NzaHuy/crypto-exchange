'use strict';

const { discoverModules, collectCoverageReports } = require('./parse-jacoco');
const { collectTestStatistics } = require('./parse-junit');
const { readGitleaksReport } = require('./parse-gitleaks');
const { CI_REPORT_MARKER, formatPrSummary } = require('./format-markdown');
const { appendStepSummary } = require('./fs-utils');

/**
 * Orchestrates test, coverage, and security reporting in-memory and posts/updates the sticky PR comment.
 */
async function postPrSummary({
  github,
  context,
  core,
  needs = {},
  hasCode = true,
  rootDir = '.',
  sarifPath = null,
  stepSummaryPath = null,
  dockerVerifyEnabled = true,
  logger = console,
}) {
  const modules = hasCode ? discoverModules({ rootDir, logger }) : [];
  const stats = hasCode ? collectTestStatistics({ rootDir, modules, logger }) : null;
  const coverageReports = hasCode ? collectCoverageReports({ rootDir, modules, logger }) : [];
  const gitleaksReport = readGitleaksReport({ sarifPath, logger });

  const fullSha = context.payload?.pull_request?.head?.sha || context.sha || '';
  const commitSha = fullSha.substring(0, 7);
  const runUrl = `${context.serverUrl}/${context.repo.owner}/${context.repo.repo}/actions/runs/${context.runId}`;

  const body = formatPrSummary({
    needs,
    stats,
    coverageReports,
    gitleaksReport,
    commitSha,
    runUrl,
    dockerVerifyEnabled,
  });

  appendStepSummary(stepSummaryPath, body, logger);

  const prNumber = context.payload?.pull_request?.number;
  if (!prNumber) {
    logger.log('No pull request context found. Skipped PR comment handling.');
    return body;
  }

  try {
    const comments = await github.paginate(github.rest.issues.listComments, {
      owner: context.repo.owner,
      repo: context.repo.repo,
      issue_number: prNumber,
      per_page: 100,
    });

    const botComment = comments.find(
      (comment) => comment.body && comment.body.includes(CI_REPORT_MARKER)
    );

    if (botComment) {
      await github.rest.issues.updateComment({
        owner: context.repo.owner,
        repo: context.repo.repo,
        comment_id: botComment.id,
        body,
      });
      logger.log(`Successfully updated existing sticky PR comment #${botComment.id}`);
    } else {
      await github.rest.issues.createComment({
        owner: context.repo.owner,
        repo: context.repo.repo,
        issue_number: prNumber,
        body,
      });
      logger.log(`Successfully created new sticky PR comment on PR #${prNumber}`);
    }
  } catch (err) {
    // Graceful fallback: handles Fork PRs where GITHUB_TOKEN is read-only (403)
    const msg = `Unable to manage comment on PR #${prNumber}: ${err.message}. Summary is available in Actions step summary.`;
    if (core && typeof core.warning === 'function') {
      core.warning(msg);
    } else {
      logger.warn(msg);
    }
  }

  return body;
}

module.exports = postPrSummary;
