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
 * Scans for trivy-report-*.json files and builds a vulnerability advisory section.
 * Reports findings as an advisory warning without failing the build.
 */
function buildTrivySection() {
  let files = [];
  try {
    files = fs.readdirSync('.').filter(f => f.startsWith('trivy-report-') && f.endsWith('.json'));
  } catch (e) {
    return { section: '', count: 0 };
  }

  if (files.length === 0) {
    return { section: '', count: 0 };
  }

  const findings = [];

  for (const file of files) {
    const serviceName = file.replace(/^trivy-report-/, '').replace(/\.json$/, '');
    try {
      const raw = fs.readFileSync(file, 'utf8').trim();
      if (!raw) continue;
      const parsed = JSON.parse(raw);
      const results = parsed.Results || [];
      for (const res of results) {
        if (Array.isArray(res.Vulnerabilities)) {
          for (const v of res.Vulnerabilities) {
            findings.push({
              service: serviceName,
              id: v.VulnerabilityID || 'N/A',
              pkg: v.PkgName || 'unknown',
              installed: v.InstalledVersion || '-',
              fixed: v.FixedVersion || 'None',
              severity: v.Severity || 'HIGH'
            });
          }
        }
      }
    } catch (err) {
      console.warn(`Could not parse ${file}:`, err.message);
    }
  }

  if (findings.length === 0) {
    return { section: '', count: 0 };
  }

  findings.sort((a, b) => {
    if (a.severity === 'CRITICAL' && b.severity !== 'CRITICAL') return -1;
    if (a.severity !== 'CRITICAL' && b.severity === 'CRITICAL') return 1;
    return a.service.localeCompare(b.service);
  });

  const displayFindings = findings.slice(0, 15);
  const rows = displayFindings.map(f => {
    const sevBadge = f.severity === 'CRITICAL' ? '🔴 CRITICAL' : '🟠 HIGH';
    const cveLink = f.id.startsWith('CVE-') || f.id.startsWith('GHSA-')
      ? `[${f.id}](https://nvd.nist.gov/vuln/detail/${f.id})`
      : `\`${f.id}\``;
    return `| \`${f.service}\` | ${cveLink} | \`${f.pkg}\` | \`${f.installed}\` | \`${f.fixed}\` | ${sevBadge} |`;
  });

  const overflowText = findings.length > 15
    ? `\n*... and ${findings.length - 15} more vulnerabilities. Full reports attached in job artifacts.*`
    : '';

  const section = `
> [!WARNING]
> ### 🛡️ Container Vulnerability Advisory (Trivy)
> Trivy detected **${findings.length}** vulnerability(ies) (HIGH/CRITICAL) in built container images.
> *Note: These advisories do not fail the CI build, but should be addressed before production release.*
>
> | Service | Vulnerability | Package | Installed | Fixed In | Severity |
> | :--- | :--- | :--- | :--- | :--- | :---: |
${rows.join('\n')}${overflowText}
`;

  return { section, count: findings.length };
}

/**
 * Main execution handler invoked by actions/github-script
 */
module.exports = async ({ github, context, core }) => {
  const detectStatus = process.env.DETECT_STATUS || 'skipped';
  const secretStatus = process.env.SECRET_STATUS || 'skipped';
  const lintStatus = process.env.LINT_STATUS || 'skipped';
  const unitStatus = process.env.UNIT_STATUS || 'skipped';
  const intStatus = process.env.INT_STATUS || 'skipped';
  const dockerStatus = process.env.DOCKER_STATUS || 'skipped';
  const gateStatus = process.env.GATE_STATUS || 'skipped';

  let coverageSection = '';
  if (fs.existsSync('coverage_summary.md')) {
    try {
      coverageSection = '\n\n' + fs.readFileSync('coverage_summary.md', 'utf8').trim();
    } catch (err) {
      console.warn('Could not read coverage_summary.md:', err.message);
    }
  }

  const gitleaksSection = buildGitleaksSection();
  const trivyResult = buildTrivySection();
  const marker = '<!-- ci-report -->';
  const commitSha = context.payload.pull_request?.head?.sha?.substring(0, 7) || context.sha.substring(0, 7);
  const runUrl = `${context.serverUrl}/${context.repo.owner}/${context.repo.repo}/actions/runs/${context.runId}`;

  const hasError = [detectStatus, secretStatus, lintStatus, unitStatus, intStatus, dockerStatus, gateStatus].some(
    s => s === 'failure' || s === 'cancelled'
  ) || Boolean(gitleaksSection);

  const hasTrivyAdvisory = trivyResult.count > 0;

  let statusHeader = '## 🚀 CI Pipeline Report';
  let statusIntro = 'All pipeline stages passed successfully.';
  if (hasError) {
    statusHeader = '## ❌ CI Pipeline Failed';
    statusIntro = 'One or more verification checks failed. Please review the details below:';
  } else if (hasTrivyAdvisory) {
    statusHeader = '## ⚠️ CI Pipeline Passed (with Security Advisories)';
    statusIntro = 'All pipeline build and test checks passed, but container security scan detected advisory vulnerabilities below:';
  }

  const body = `${marker}
${statusHeader}

${statusIntro}

| Stage | Status | Details |
| :--- | :---: | :--- |
| **Detect Changed Services** | ${badge(detectStatus)} | Path-filter matrix discovery |
| **Secret Detection** | ${badge(secretStatus)} | Gitleaks secret scanner |
| **Code Quality** | ${badge(lintStatus)} | Checkstyle & SpotBugs verification |
| **Unit Tests & Coverage** | ${badge(unitStatus)} | JUnit 5 + JaCoCo analysis |
| **Integration Tests** | ${badge(intStatus)} | Integration test suite |
| **Docker Verification** | ${badge(dockerStatus)} | Buildx GHA Cache + Trivy Scan |
| **CI Status Gate** | ${badge(gateStatus)} | Required Branch Protection Gate |
${gitleaksSection}
${trivyResult.section}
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
