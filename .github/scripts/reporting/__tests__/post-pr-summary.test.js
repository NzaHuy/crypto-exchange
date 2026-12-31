'use strict';

const { describe, it } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const postPrSummary = require('../post-pr-summary');

describe('post-pr-summary', () => {
  it('omits test statistics and coverage summary on docs-only PRs (hasCode=false)', async () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pr-summary-docs-'));
    try {
      fs.writeFileSync(
        path.join(tmpDir, 'settings.gradle.kts'),
        'include("common", "api-gateway")\n',
        'utf8'
      );

      const body = await postPrSummary({
        github: null,
        context: {
          sha: '1234567890abcdef',
          serverUrl: 'https://github.com',
          repo: { owner: 'org', repo: 'repo' },
          runId: 42,
          payload: {},
        },
        core: null,
        needs: {
          'detect-changes': { result: 'success' },
          'secret-scan': { result: 'success' },
          'code-quality': { result: 'skipped' },
          'unit-tests': { result: 'skipped' },
          'integration-tests': { result: 'skipped' },
          'ci-gate': { result: 'success' },
        },
        hasCode: false,
        rootDir: tmpDir,
        dockerVerifyEnabled: false,
        logger: { log: () => {}, warn: () => {}, error: () => {} },
      });

      assert.doesNotMatch(body, /Test Execution Statistics/);
      assert.doesNotMatch(body, /Code Coverage Summary/);
      assert.doesNotMatch(body, /No tests yet/);
      assert.match(body, /## CI Pipeline Report/);
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });
});
