/**
 * Automatically inspects and unblocks issues when upstream blocker issues are closed.
 * Moves issues from 'blocked' label to 'todo' label.
 * Supports both GitHub native issue dependencies and 'Blocked by: #...' body text fallback.
 *
 * @param {object} param0
 * @param {object} param0.github Octokit instance
 * @param {object} param0.context GitHub Actions context
 * @param {object} param0.core GitHub Actions core library
 */
module.exports = async ({ github, context, core }) => {
  const closedIssue = context.payload?.issue?.number;
  if (closedIssue) {
    console.log(`Triggered by closed issue #${closedIssue}. Checking downstream dependencies...`);
  } else {
    console.log('Triggered manually or via workflow_dispatch. Checking all blocked issues...');
  }

  // Fetch all open issues with label 'blocked'
  let blockedIssues = [];
  try {
    blockedIssues = await github.paginate(github.rest.issues.listForRepo, {
      owner: context.repo.owner,
      repo: context.repo.repo,
      state: 'open',
      labels: 'blocked',
      per_page: 100
    });
  } catch (err) {
    console.error('Failed to list blocked issues:', err.message);
    return;
  }

  console.log(`Found ${blockedIssues.length} open issues with 'blocked' label.`);

  // Cache issue states to avoid redundant GitHub API requests
  const issueStateCache = new Map();
  if (closedIssue) {
    issueStateCache.set(closedIssue, 'closed');
  }

  async function isIssueClosed(issueNumber) {
    if (issueStateCache.has(issueNumber)) {
      return issueStateCache.get(issueNumber) === 'closed';
    }
    try {
      const res = await github.rest.issues.get({
        owner: context.repo.owner,
        repo: context.repo.repo,
        issue_number: issueNumber
      });
      issueStateCache.set(issueNumber, res.data.state);
      return res.data.state === 'closed';
    } catch (err) {
      console.error(`Error checking state for #${issueNumber}:`, err.message);
      return false;
    }
  }

  async function unblockIssue(issueNumber) {
    console.log(`Unblocking issue #${issueNumber}: removing 'blocked', adding 'todo'...`);
    try {
      try {
        await github.rest.issues.removeLabel({
          owner: context.repo.owner,
          repo: context.repo.repo,
          issue_number: issueNumber,
          name: 'blocked'
        });
      } catch (e) {
        // Ignore error if label was already removed
      }

      await github.rest.issues.addLabels({
        owner: context.repo.owner,
        repo: context.repo.repo,
        issue_number: issueNumber,
        labels: ['todo']
      });
      console.log(`Successfully moved #${issueNumber} from 'blocked' to 'todo'.`);
    } catch (err) {
      console.error(`Failed to update labels for #${issueNumber}:`, err.message);
    }
  }

  for (const issue of blockedIssues) {
    try {
      // 1. Check native GitHub issue dependencies if available
      if (issue.issue_dependencies_summary && typeof issue.issue_dependencies_summary.blocked_by === 'number') {
        if (issue.issue_dependencies_summary.blocked_by === 0) {
          console.log(`Native issue dependencies gate resolved for #${issue.number} (blocked_by: 0).`);
          await unblockIssue(issue.number);
          continue;
        } else {
          console.log(`Issue #${issue.number} still has ${issue.issue_dependencies_summary.blocked_by} open native blocker(s).`);
          continue;
        }
      }

      // 2. Fallback: Parse issue body for 'Blocked by:' text
      const body = issue.body || '';
      const match = body.match(/\*\*Blocked by:\*\*\s*([^\n]+)/i) || body.match(/Blocked by:\s*([^\n]+)/i);
      if (!match) continue;

      const blockerText = match[1];

      // If marked as None, unblock immediately
      if (blockerText.toLowerCase().includes('none')) {
        console.log(`Issue #${issue.number} has blocker 'None'.`);
        await unblockIssue(issue.number);
        continue;
      }

      // Extract issue numbers: e.g. #1, #2 -> [1, 2]
      const blockerMatches = blockerText.match(/#(\d+)/g);
      if (!blockerMatches || blockerMatches.length === 0) continue;

      const blockerNumbers = blockerMatches.map(m => parseInt(m.replace('#', ''), 10));

      // If triggered by a specific closed issue, skip if this issue is not dependent on it
      if (closedIssue && !blockerNumbers.includes(closedIssue)) {
        continue;
      }

      // Check if ALL blockers are closed
      let allClosed = true;
      for (const bNum of blockerNumbers) {
        const closed = await isIssueClosed(bNum);
        if (!closed) {
          allClosed = false;
          console.log(`Issue #${issue.number} is still blocked by #${bNum} (open).`);
          break;
        }
      }

      if (allClosed) {
        console.log(`All text-referenced blockers resolved for #${issue.number}!`);
        await unblockIssue(issue.number);
      }
    } catch (err) {
      console.error(`Error processing issue #${issue.number}:`, err.message);
    }
  }
};
