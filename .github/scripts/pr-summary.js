const fs = require('fs');

/**
 * Masks secret values so they never appear in full in PR comments or public logs.
 * Example: "sk_live_123456789" -> "sk_****...****89"
 */
function maskSecret(secret) {
  if (!secret || typeof secret !== 'string') return '***[REDACTED]***';
  if (secret.length <= 6) return '******';
  const prefix = secret.slice(0, 3);
  const suffix = secret.slice(-2);
  return `${prefix}****...****${suffix}`;
}

/**
 * Formats stage status into an intuitive Markdown badge
 */
function badge(status) {
  if (status === 'success') return '✅ Pass';
  if (status === 'failure') return '❌ Fail';
  if (status === 'skipped') return '⚪ Skipped';
  if (status === 'cancelled') return '⛔ Cancelled';
  return '⚠️ ' + (status || 'Unknown');
}

/**
 * Parses Gitleaks report (supports both JSON and SARIF format)
 * and returns a formatted security alert Markdown section.
 */
function buildGitleaksSection() {
  const jsonReportPath = 'gitleaks-report.json';
  const sarifReportPath = 'results.sarif';
  let findings = [];

  if (fs.existsSync(jsonReportPath)) {
    try {
      const raw = fs.readFileSync(jsonReportPath, 'utf8').trim();
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) {
          findings = parsed.map(f => ({
            rule: f.RuleID || f.Description || 'secret',
            file: f.File || 'unknown',
            line: f.StartLine || '-',
            pattern: maskSecret(f.Secret || f.Match || '')
          }));
        }
      }
    } catch (err) {
      console.error(`Failed to parse ${jsonReportPath}:`, err.message);
    }
  } else if (fs.existsSync(sarifReportPath)) {
    try {
      const raw = fs.readFileSync(sarifReportPath, 'utf8').trim();
      if (raw) {
        const parsed = JSON.parse(raw);
        const runs = parsed.runs || [];
        for (const run of runs) {
          const results = run.results || [];
          for (const r of results) {
            const rule = r.ruleId || 'secret';
            const loc = r.locations?.[0]?.physicalLocation;
            const file = loc?.artifactLocation?.uri || 'unknown';
            const line = loc?.region?.startLine || '-';
            findings.push({
              rule: rule,
              file: file,
              line: line,
              pattern: maskSecret(r.message?.text || '')
            });
          }
        }
      }
    } catch (err) {
      console.error(`Failed to parse ${sarifReportPath}:`, err.message);
    }
  }

  if (findings.length === 0) {
    return '';
  }

  const rows = findings.map(f =>
    `| \`${f.rule}\` | \`${f.file}\` | \`${f.line}\` | \`${f.pattern}\` |`
  );

  return `
> [!CAUTION]
> ### 🚨 Security Alert: Potential Secret(s) Detected!
> Gitleaks detected potential secret credential(s) in this pull request.
> **Please revoke/rotate these credentials immediately** and rewrite your commit history (\`git commit --amend\` or \`git rebase -i\`) before pushing again.
>
> | Rule | File | Line | Masked Pattern |
> | :--- | :--- | :---: | :--- |
${rows.join('\n')}
`;
}

/**
 * Main execution handler invoked by actions/github-script
 */
module.exports = async ({ github, context, core }) => {
  let needs = {};
  if (process.env.NEEDS_CONTEXT) {
    try {
      needs = JSON.parse(process.env.NEEDS_CONTEXT);
    } catch (err) {
      console.warn('Could not parse NEEDS_CONTEXT:', err.message);
    }
  }

  const detectStatus = needs['detect-changes']?.result || process.env.DETECT_STATUS || 'skipped';
  const secretStatus = needs['secret-scan']?.result || process.env.SECRET_STATUS || 'skipped';
  const lintStatus = needs['code-quality']?.result || process.env.LINT_STATUS || 'skipped';
  const unitStatus = needs['unit-tests']?.result || process.env.UNIT_STATUS || 'skipped';
  const intStatus = needs['integration-tests']?.result || process.env.INT_STATUS || 'skipped';
  const dockerStatus = needs['docker-verify']?.result || process.env.DOCKER_STATUS || 'skipped';
  const gateStatus = needs['ci-gate']?.result || process.env.GATE_STATUS || 'skipped';

  let coverageSection = '';
  if (fs.existsSync('coverage_summary.md')) {
    try {
      coverageSection = '\n\n' + fs.readFileSync('coverage_summary.md', 'utf8').trim();
    } catch (err) {
      console.warn('Could not read coverage_summary.md:', err.message);
    }
  }

  const gitleaksSection = buildGitleaksSection();
  const marker = '<!-- ci-report -->';
  const commitSha = context.payload.pull_request?.head?.sha?.substring(0, 7) || context.sha.substring(0, 7);
  const runUrl = `${context.serverUrl}/${context.repo.owner}/${context.repo.repo}/actions/runs/${context.runId}`;

  const hasError = [detectStatus, secretStatus, lintStatus, unitStatus, intStatus, dockerStatus, gateStatus].some(
    s => s === 'failure' || s === 'cancelled'
  ) || Boolean(gitleaksSection);

  let statusHeader = '## 🚀 CI Pipeline Report';
  let statusIntro = 'All pipeline stages passed successfully.';
  if (hasError) {
    statusHeader = '## ❌ CI Pipeline Failed';
    statusIntro = 'One or more verification checks failed. Please review the details below:';
  }

  const body = `${marker}
${statusHeader}

${statusIntro}

| Stage | Status | Details |
| :--- | :---: | :--- |
| **Detect Changed Services** | ${badge(detectStatus)} | Path-filter matrix discovery |
| **Secret Detection** | ${badge(secretStatus)} | Gitleaks secret scanner |
| **Code Quality** | ${badge(lintStatus)} | Spotless, Checkstyle & SpotBugs verification |
| **Unit Tests & Coverage** | ${badge(unitStatus)} | JUnit 5 + JaCoCo analysis |
| **Integration Tests** | ${badge(intStatus)} | Integration test suite |
| **Docker Verification** | ${badge(dockerStatus)} | Buildx image build verification |
| **CI Status Gate** | ${badge(gateStatus)} | Required Branch Protection Gate |
${gitleaksSection}
${coverageSection}

---
*Updated for commit [\`${commitSha}\`](${runUrl})*`;

  // Always write summary to GITHUB_STEP_SUMMARY so it appears in Actions tab UI
  const stepSummary = process.env.GITHUB_STEP_SUMMARY;
  if (stepSummary) {
    try {
      fs.appendFileSync(stepSummary, '\n' + body + '\n');
    } catch (err) {
      console.warn('Could not write to GITHUB_STEP_SUMMARY:', err.message);
    }
  }

  const prNumber = context.payload.pull_request?.number;
  if (!prNumber) {
    console.log('No pull request context found. Skipped PR comment handling.');
    return;
  }

  try {
    const comments = await github.paginate(github.rest.issues.listComments, {
      owner: context.repo.owner,
      repo: context.repo.repo,
      issue_number: prNumber,
      per_page: 100,
    });

    const botComment = comments.find(comment =>
      comment.body && comment.body.includes(marker)
    );

    if (botComment) {
      await github.rest.issues.updateComment({
        owner: context.repo.owner,
        repo: context.repo.repo,
        comment_id: botComment.id,
        body: body
      });
      console.log(`Successfully updated existing sticky PR comment #${botComment.id}`);
    } else {
      await github.rest.issues.createComment({
        owner: context.repo.owner,
        repo: context.repo.repo,
        issue_number: prNumber,
        body: body
      });
      console.log(`Successfully created new sticky PR comment on PR #${prNumber}`);
    }
  } catch (err) {
    // Graceful fallback: handles Fork PRs (where GITHUB_TOKEN is read-only 403)
    const msg = `Unable to manage comment on PR #${prNumber}: ${err.message}. Summary is available in Actions step summary.`;
    if (core && typeof core.warning === 'function') {
      core.warning(msg);
    } else {
      console.warn(msg);
    }
  }
};
